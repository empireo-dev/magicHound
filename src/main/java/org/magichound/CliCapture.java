package org.magichound;

import org.magichound.catalog.MessageCatalog;
import org.magichound.input.*;
import org.magichound.session.*;

import java.io.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.function.Consumer;

/** Owns a command-line recording through EOF, a bad input line, or a console interrupt. */
final class CliCapture {
    private final CaptureSession session;
    private final Path working;
    private final Path output;
    private boolean finished;
    private volatile WiresharkCapture packets;

    CliCapture(MessageCatalog catalog, Path output) throws Exception {
        this.output = output.toAbsolutePath();
        working = Files.createTempFile(this.output.getParent(), ".magic-hound-", ".sqlite");
        session = new CaptureSession(catalog, new SessionStore(working), new DashboardPreset());
        session.recording(true);
    }

    synchronized void accept(InputChunk chunk, Consumer<MessageRow> display) throws Exception {
        if (finished) throw new IOException("Recording has stopped");
        session.accept(chunk).added().forEach(display);
    }

    /** Build a gate keylog from an explicit file and/or the HPMA_GATE_KEYLOG* env, or null. */
    private static GateKeyLog gateKeys(Path file) throws IOException {
        if (file == null) {
            String env = System.getenv("HPMA_GATE_KEYLOG");
            if (env != null && !env.isBlank()) file = Path.of(env);
        }
        Integer udpPort = null;
        String addr = System.getenv("HPMA_GATE_KEYLOG_ADDR");
        if (addr != null && !addr.isBlank()) {
            String portText = addr.contains(":") ? addr.substring(addr.lastIndexOf(':') + 1) : addr;
            udpPort = Integer.parseInt(portText.trim());
        }
        return file != null || udpPort != null ? GateKeyLog.open(file, udpPort) : null;
    }

    private synchronized void finish(boolean partial) throws Exception {
        if (finished) return;
        finished = true;
        if (packets != null) packets.close();
        boolean saved = false;
        try {
            if (partial && session.recordedRows().isEmpty()) {
                saved = true;
                return;
            }
            Path target = output;
            if (partial && Files.exists(output))
                target = Files.createTempFile(output.getParent(), "partial-", ".mhs");
            session.recording(false);
            session.save(target);
            saved = true;
            if (partial) System.err.println("Saved complete frames to " + target);
        } finally {
            session.close();
            if (saved) Files.deleteIfExists(working);
            else System.err.println("Working database retained at " + working);
        }
    }

    static void record(MessageCatalog catalog, String[] args, Consumer<MessageRow> display)
            throws Exception {
        var capture = new CliCapture(catalog, Path.of(args[1]));
        var hook =
                new Thread(
                        () -> {
                            try {
                                capture.finish(true);
                            } catch (Exception ex) {
                                System.err.println(
                                        "Could not finalize recording: " + ex.getMessage());
                            }
                        },
                        "save-working-recording");
        Runtime.getRuntime().addShutdownHook(hook);
        try {
            ReadableStream.Sink sink = chunk -> capture.accept(chunk, display);
            if (args[0].equals("demo")) {
                for (var chunk : SyntheticRun.create(catalog, "synthetic-gate", Instant.now()))
                    sink.accept(chunk);
            } else if (args[0].equals("pcap") || args[0].equals("sniff")) {
                int port = Integer.parseInt(args[3]);
                capture.packets =
                        args[0].equals("pcap")
                                ? WiresharkCapture.file(Path.of(args[2]), port)
                                : WiresharkCapture.live(
                                        args[2],
                                        port,
                                        args.length == 5 ? Integer.parseInt(args[4]) : 0);
                Path keylogFile = null;
                if (args[0].equals("pcap") && args.length == 5) keylogFile = Path.of(args[4]);
                try (var keys = gateKeys(keylogFile)) {
                    capture.packets.read(sink, keys);
                }
            } else if (args.length == 3) {
                try (var input = Files.newInputStream(Path.of(args[2]))) {
                    ReadableStream.read(input, sink);
                }
            } else ReadableStream.read(System.in, sink);
            capture.session.finishInput();
            capture.finish(false);
        } catch (Exception ex) {
            try {
                capture.finish(true);
            } catch (Exception saveFailure) {
                ex.addSuppressed(saveFailure);
            }
            throw ex;
        } finally {
            try {
                Runtime.getRuntime().removeShutdownHook(hook);
            } catch (IllegalStateException alreadyShuttingDown) {
                /* The hook finalizes the same session. */
            }
        }
    }
}
