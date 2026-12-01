"""Check the installed Windows CLI against a real capture of its synthetic frames on loopback."""
import argparse
import base64
import json
from pathlib import Path
import shutil
import socket
import sqlite3
import subprocess
import tempfile
import time
import zipfile

CLI = Path(__file__).resolve().parents[1] / "build/install/magic-hound/bin/magic-hound.bat"


def run(*args):
    return subprocess.check_output([str(CLI), *args], text=True, encoding="utf-8", errors="replace")


def receive(sock, count):
    while count:
        data = sock.recv(count)
        if not data:
            raise EOFError("Loopback connection closed")
        count -= len(data)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, help="Keep a copy of the verified recording")
    output = parser.parse_args().output
    interface = next(line.split(".", 1)[0].strip() for line in run("interfaces").splitlines()
                     if "NPF_Loopback" in line)
    chunks = [json.loads(line) for line in run("sample").splitlines()]
    with tempfile.TemporaryDirectory() as directory, socket.socket() as server:
        server.bind(("127.0.0.1", 0))
        server.listen(1)
        port = server.getsockname()[1]
        target = Path(directory) / "loopback.mhs"
        observer = subprocess.Popen([str(CLI), "sniff", str(target), interface, str(port), "14"],
                                    stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        try:
            # TShark opens Npcap and installs the port filter before the trial connection.
            time.sleep(5)
            if observer.poll() is not None:
                raise RuntimeError(observer.stderr.read().decode(errors="replace"))
            expected = []
            with socket.create_connection(("127.0.0.1", port), timeout=3) as client:
                peer, _ = server.accept()
                with peer:
                    peer.settimeout(3)
                    for sock in (client, peer):
                        sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
                    for header, body in zip(chunks[::2], chunks[1::2], strict=True):
                        direction = header["direction"]
                        writer, reader = (client, peer) if direction == "C2S" else (peer, client)
                        frame = bytearray()
                        for chunk in (header, body):
                            data = base64.b64decode(chunk["bytes"])
                            writer.sendall(data)
                            receive(reader, len(data))
                            frame.extend(data)
                        expected.append((direction, bytes(frame)))
            _, err = observer.communicate(timeout=30)
            if observer.returncode:
                raise RuntimeError(err.decode(errors="replace"))
            with zipfile.ZipFile(target) as bundle:
                db = sqlite3.connect(":memory:")
                try:
                    db.deserialize(bundle.read("messages.sqlite"))
                    actual = db.execute("SELECT direction,frame FROM message ORDER BY seq").fetchall()
                    assert actual == expected, f"Captured {len(actual)} of {len(expected)} ordered frames"
                    assert db.execute("SELECT count(*) FROM message WHERE catalog_id=2821").fetchone() == (1,)
                finally:
                    db.close()
            if output:
                shutil.copyfile(target, output)
            print(f"Verified {len(expected)} frames byte for byte over Windows loopback on port {port}.")
        finally:
            if observer.poll() is None:
                observer.communicate(timeout=30)


if __name__ == "__main__":
    main()
