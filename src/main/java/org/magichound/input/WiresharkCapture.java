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
    public record Packet(
            String stream,
            java.time.Instant time,
            String source,
            String destination,
            long sequence,
            int flags,
            byte[] bytes,
            String protocol,
            long acknowledgement,
            String networkInterface,
            int expectedLength) {
        public Packet(
                String stream,
                Instant time,
                String source,
                String destination,
                long sequence,
                int flags,
                byte[] bytes,
                String protocol,
                long acknowledgement,
                String networkInterface) {
            this(
                    stream,
                    time,
                    source,
                    destination,
                    sequence,
                    flags,
                    bytes,
                    protocol,
                    acknowledgement,
                    networkInterface,
                    bytes.length);
        }

        public Packet(
                String stream,
                Instant time,
                String source,
                String destination,
                long sequence,
                int flags,
                byte[] bytes) {
            this(stream, time, source, destination, sequence, flags, bytes, "TCP", 0, "");
        }
    }

    @FunctionalInterface
    public interface Packets {
        void accept(Packet packet) throws Exception;
    }

    private final Process process;
    private final int serverPort;
    private final String source = UUID.randomUUID().toString().substring(0, 8);
    private final StringBuilder errors = new StringBuilder();
    private final Thread diagnostics;
    private volatile boolean stopped;
    private final java.util.concurrent.CountDownLatch ready =
            new java.util.concurrent.CountDownLatch(1);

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

    /** Listen before process discovery; ownership and Gate detection happen after capture. */
    public static WiresharkCapture automatic(String adapter) throws Exception {
        // Capture options before the first -i apply to every selected interface.
        var options = new ArrayList<>(List.of("-p", "-f", "tcp or udp"));
        if (adapter.equals("Automatic")) {
            for (String device : automaticInterfaces()) options.addAll(List.of("-i", device));
        } else options.addAll(List.of("-i", adapter));
        return new WiresharkCapture(options, 0, true);
    }

    static List<String> automaticInterfaces() throws Exception {
        var names = new HashMap<String, String>();
        for (String family : List.of("ipv4", "ipv6")) {
            for (String line :
                    nativeLines("netsh.exe", "interface", family, "show", "interfaces")) {
                var fields = line.strip().split("\\s+", 5);
                if (fields.length == 5 && fields[0].matches("[0-9]+")) {
                    var network = java.net.NetworkInterface.getByIndex(Integer.parseInt(fields[0]));
                    if (network != null && network.isUp()) names.put(fields[0], fields[4]);
                }
            }
        }
        var devices = new LinkedHashSet<String>();
        for (String line : interfaces()) {
            if (line.contains("NPF_Loopback")
                    || names.values().stream().anyMatch(name -> line.endsWith(" (" + name + ")")))
                devices.add(line.substring(line.indexOf(' ') + 1).split(" ", 2)[0]);
        }
        if (devices.isEmpty())
            throw new IOException(
                    "Cannot find the active capture interface. Choose Interface… in Connection.");
        return List.copyOf(devices);
    }

    private static List<String> nativeLines(String... command) throws Exception {
        var p = new ProcessBuilder(command).redirectErrorStream(true).start();
        List<String> lines;
        try (var reader =
                p.inputReader(
                        java.nio.charset.Charset.forName(
                                System.getProperty("native.encoding", "UTF-8")))) {
            lines = reader.lines().toList();
        }
        if (p.waitFor() != 0)
            throw new IOException("Network interface discovery failed: " + String.join(" ", lines));
        return lines;
    }

    private WiresharkCapture(List<String> options, int port) throws IOException {
        this(options, port, false);
    }

    private WiresharkCapture(List<String> options, int port, boolean automatic) throws IOException {
        if ((!automatic && port < 1) || port > 65535)
            throw new IllegalArgumentException("Expected a TCP port from 1 to 65535");
        serverPort = port;
        var command = new ArrayList<>(List.of(executable(), "-l", "-n"));
        // Main's startup notification follows adapter initialization. Do not enable Capchild
        // INFO logging: multi-interface dumpcap workers interleave log frames on their shared
        // control pipe in Wireshark 4.6, corrupting it and stalling live delivery.
        if (automatic) command.addAll(List.of("--log-level", "info", "--log-domains", "Main"));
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
        if (automatic)
            for (String field :
                    List.of(
                            "ip.src",
                            "ip.dst",
                            "ipv6.src",
                            "ipv6.dst",
                            "udp.stream",
                            "udp.srcport",
                            "udp.dstport",
                            "udp.payload",
                            "tcp.ack_raw",
                            "frame.interface_id",
                            "udp.length")) {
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
                                        // "Capturing on" is too early; Main confirms the opened
                                        // capture file after the adapters have initialized.
                                        if (line.contains("Capture started.")) ready.countDown();
                                        if (errors.length() > 4096) errors.setLength(0);
                                        errors.append(line).append('\n');
                                    }
                            } catch (IOException ignored) {
                            }
                        });
    }

    public void awaitReady() throws Exception {
        long deadline = System.nanoTime() + 10_000_000_000L;
        while (!ready.await(100, java.util.concurrent.TimeUnit.MILLISECONDS)) {
            if (!process.isAlive() || stopped || System.nanoTime() > deadline) {
                synchronized (errors) {
                    throw new IOException("Capture did not start: " + errors.toString().trim());
                }
            }
        }
    }

    public void packets(Packets sink) throws Exception {
        try (var reader = process.inputReader(StandardCharsets.UTF_8)) {
            for (String line; !stopped && (line = reader.readLine()) != null; ) {
                var packet = parsePacket(line, source);
                if (packet != null) {
                    ready.countDown();
                    sink.accept(packet);
                }
            }
            if (!stopped) {
                int code = process.waitFor();
                diagnostics.join();
                throw new IOException(
                        "Capture stopped (" + code + "): " + errors.toString().trim());
            }
        } finally {
            close();
        }
    }

    static Packet parsePacket(String line, String capture) throws IOException {
        var f = line.split("\t", -1);
        if (f.length != 19 || (f[1].isEmpty() && f[12].isEmpty())) return null;
        boolean tcp = !f[1].isEmpty();
        var data = HexFormat.of().parseHex(f[tcp ? 7 : 15].replace(":", ""));
        int expected =
                tcp
                        ? Integer.parseInt(f[6])
                        : f[18].isEmpty() || f[18].equals("0")
                                ? data.length
                                : Integer.parseInt(f[18]) - 8;
        String src = f[8].isEmpty() ? "[" + f[10] + "]" : f[8];
        String dst = f[9].isEmpty() ? "[" + f[11] + "]" : f[9];
        return new Packet(
                (tcp ? "tcp-" : "udp-") + capture + "-" + f[tcp ? 1 : 12],
                Instant.ofEpochSecond(0, new BigDecimal(f[0]).movePointRight(9).longValueExact()),
                src + ":" + f[tcp ? 2 : 13],
                dst + ":" + f[tcp ? 3 : 14],
                tcp ? Long.parseLong(f[4]) : 0,
                tcp ? Integer.decode(f[5]) : 0,
                data,
                tcp ? "TCP" : "UDP",
                tcp ? Long.parseLong(f[16]) : 0,
                f[17],
                expected);
    }

    public void read(ReadableStream.Sink sink) throws Exception {
        read(sink, null);
    }

    /**
     * Read the capture. When {@code keys} is non-null the TCP payload is treated as protected
     * gateway traffic: each connection is decrypted and inflated with {@link GateTransport} before
     * frames reach the sink. When null the payload is assumed to already be readable Gate bytes
     * (the prior behavior).
     */
    public void read(ReadableStream.Sink sink, GateKeyLog keys) throws Exception {
        var flows = new HashMap<Flow, TcpReassembler>();
        var transports = keys == null ? null : new HashMap<String, GateTransport>();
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
                TcpReassembler.Deliver deliver;
                if (transports == null) {
                    deliver = data -> sink.accept(new InputChunk(id, dir, stamp, data));
                } else {
                    var transport =
                            transports.computeIfAbsent(id, k -> new GateTransport(keys, null));
                    deliver =
                            data ->
                                    transport.accept(
                                            dir,
                                            data,
                                            (d, readable) ->
                                                    sink.accept(
                                                            new InputChunk(
                                                                    id, d, stamp, readable)));
                }
                flow.segment(Long.parseLong(f[4]), syn, bytes, deliver);
            }
            if (!stopped && process.waitFor() != 0) {
                diagnostics.join();
                throw new IOException("TShark capture failed: " + errors.toString().trim());
            }
            for (var flow : flows.values()) flow.finish();
            if (transports != null) for (var t : transports.values()) t.finish();
        } finally {
            if (transports != null) for (var t : transports.values()) t.close();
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
