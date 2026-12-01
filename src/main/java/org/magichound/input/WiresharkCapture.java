package org.magichound.input;

import org.magichound.gate.Direction;

import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

/** Passive TShark input for TCP connections carrying readable Gate frames. */
public final class WiresharkCapture implements Closeable {
    private final Process process;
    private final int serverPort;
    private final String source = UUID.randomUUID().toString().substring(0, 8);
    private final StringBuilder errors = new StringBuilder();
    private final Thread diagnostics;
    private volatile boolean stopped;

    private record Flow(String id, Direction direction) {}

    private static String executable() {
        String installed = System.getenv("ProgramFiles");
        if (installed != null) {
            var path = Path.of(installed, "Wireshark", "tshark.exe");
            if (Files.isRegularFile(path)) return path.toString();
        }
        return "tshark";
    }

    public static List<String> interfaces() throws Exception {
        var process = new ProcessBuilder(executable(), "-D").redirectErrorStream(true).start();
        try (var text = process.inputReader(StandardCharsets.UTF_8)) {
            var lines = text.lines().toList();
            if (process.waitFor() != 0) throw new IOException(String.join("\n", lines));
            return lines;
        }
    }

    public static WiresharkCapture live(String adapter, int port, int duration) throws IOException {
        if (adapter.isBlank() || duration < 0)
            throw new IllegalArgumentException("Invalid capture settings");
        var options = new ArrayList<>(List.of("-i", adapter, "-p", "-f", "tcp port " + port));
        if (duration > 0) options.addAll(List.of("-a", "duration:" + duration));
        return new WiresharkCapture(options, port);
    }

    public static WiresharkCapture file(Path file, int port) throws IOException {
        return new WiresharkCapture(
                List.of("-r", file.toString(), "-Y", "tcp.port == " + port), port);
    }

    private WiresharkCapture(List<String> options, int port) throws IOException {
        if (port < 1 || port > 65535)
            throw new IllegalArgumentException("Expected a TCP port from 1 to 65535");
        serverPort = port;
        var command = new ArrayList<>(List.of(executable(), "-l", "-n"));
        command.addAll(options);
        command.addAll(List.of("-T", "fields", "-E", "occurrence=f"));
        for (String field :
                List.of(
                        "frame.time_epoch",
                        "tcp.stream",
                        "tcp.srcport",
                        "tcp.dstport",
                        "tcp.seq_raw",
                        "tcp.flags",
                        "tcp.len",
                        "tcp.payload")) {
            command.add("-e");
            command.add(field);
        }
        process = new ProcessBuilder(command).start();
        diagnostics =
                Thread.startVirtualThread(
                        () -> {
                            try (var reader = process.errorReader(StandardCharsets.UTF_8)) {
                                for (String line; (line = reader.readLine()) != null; )
                                    synchronized (errors) {
                                        if (errors.length() > 4096) errors.setLength(0);
                                        errors.append(line).append('\n');
                                    }
                            } catch (IOException ignored) {
                            }
                        });
    }

    public void read(ReadableStream.Sink sink) throws Exception {
        var flows = new HashMap<Flow, TcpReassembler>();
        try (var reader = process.inputReader(StandardCharsets.UTF_8)) {
            for (String line; !stopped && (line = reader.readLine()) != null; ) {
                String[] f = line.split("\t", -1);
                if (f.length != 8 || f[1].isEmpty()) continue;
                int src = Integer.parseInt(f[2]), dst = Integer.parseInt(f[3]);
                if ((src == serverPort) == (dst == serverPort)) continue;
                var dir = src == serverPort ? Direction.S2C : Direction.C2S;
                String id = "tcp-" + source + "-" + f[1];
                var flow = flows.computeIfAbsent(new Flow(id, dir), k -> new TcpReassembler());
                var bytes = HexFormat.of().parseHex(f[7].replace(":", ""));
                if (bytes.length != Integer.parseInt(f[6]))
                    throw new EOFException("Truncated TCP payload in " + id);
                var stamp =
                        Instant.ofEpochSecond(
                                0, new BigDecimal(f[0]).movePointRight(9).longValueExact());
                boolean syn = (Integer.decode(f[5]) & 0x02) != 0;
                flow.segment(
                        Long.parseLong(f[4]),
                        syn,
                        bytes,
                        data -> sink.accept(new InputChunk(id, dir, stamp, data)));
            }
            if (!stopped && process.waitFor() != 0) {
                diagnostics.join();
                throw new IOException("TShark capture failed: " + errors.toString().trim());
            }
            for (var flow : flows.values()) flow.finish();
        } finally {
            close();
        }
    }

    @Override
    public void close() {
        stopped = true;
        // dumpcap may be a child of TShark on Windows.
        process.descendants().forEach(ProcessHandle::destroy);
        process.destroy();
    }
}
