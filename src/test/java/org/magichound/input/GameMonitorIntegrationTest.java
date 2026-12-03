package org.magichound.input;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.*;
import org.magichound.gate.Direction;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/** Opt-in Windows/Npcap check: real process ownership, arbitrary TCP port and UDP key delivery. */
class GameMonitorIntegrationTest {
    @Test
    void discoversProtectedLoopbackWithoutServerPortConfiguration() throws Exception {
        Assumptions.assumeTrue(Boolean.getBoolean("magichound.integration"));
        GateTransportTest.fixtures();
        assertFalse(
                WiresharkCapture.automaticInterfaces().isEmpty(), "Automatic interface selection");
        var output = new LinkedBlockingQueue<InputChunk>();
        var statuses = new CopyOnWriteArrayList<String>();
        var gates = new CopyOnWriteArrayList<GateDiscovery.Status>();
        var exe = Path.of(ProcessHandle.current().info().command().orElseThrow());
        try (var monitor =
                        new GameMonitor(
                                exe,
                                "Automatic",
                                output::add,
                                snapshot -> {},
                                statuses::add,
                                gates::add);
                var server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            // Npcap initialization precedes the TCP open, as it must for the real game.
            Thread.sleep(5000);
            assertTrue(
                    statuses.stream().anyMatch(s -> s.contains("capture running")),
                    statuses.toString());
            try (var client = new Socket("127.0.0.1", server.getLocalPort());
                    var peer = server.accept()) {
                var wire = GateTransportTest.protectedWire(true);
                client.getOutputStream().write(wire.get(Direction.C2S));
                peer.getInputStream().readNBytes(wire.get(Direction.C2S).length);
                peer.getOutputStream().write(wire.get(Direction.S2C));
                client.getInputStream().readNBytes(wire.get(Direction.S2C).length);
                Thread.sleep(1000);
                var json =
                        ("{\"v\":1,\"protocol\":\"hpma-gate\",\"seed\":1234,\"key\":\""
                                        + HexFormat.of().formatHex(GateTransportTest.KEY)
                                        + "\"}")
                                .getBytes(StandardCharsets.UTF_8);
                try (var udp = new DatagramSocket()) {
                    udp.send(
                            new DatagramPacket(
                                    json, json.length, InetAddress.getByName("127.0.0.1"), 52000));
                }
                var received = new EnumMap<Direction, ByteArrayOutputStream>(Direction.class);
                for (var d : Direction.values()) received.put(d, new ByteArrayOutputStream());
                var expected = GateTransportTest.readableByDirection();
                long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
                while (System.nanoTime() < deadline) {
                    var chunk = output.poll(100, TimeUnit.MILLISECONDS);
                    if (chunk != null) received.get(chunk.direction()).writeBytes(chunk.bytes());
                    if (Arrays.stream(Direction.values())
                            .allMatch(d -> received.get(d).size() == expected.get(d).length)) break;
                }
                for (var d : Direction.values())
                    assertArrayEquals(
                            expected.get(d), received.get(d).toByteArray(), statuses + " " + gates);
                assertTrue(
                        gates.stream()
                                .anyMatch(
                                        g ->
                                                g.remote()
                                                                .equals(
                                                                        "127.0.0.1:"
                                                                                + server
                                                                                        .getLocalPort())
                                                        && g.key()));
            }
        }
    }

    @Test
    void capturesUnknownTcpAlreadyOpenAndUdpDatagramsFromSelectedExecutable() throws Exception {
        Assumptions.assumeTrue(Boolean.getBoolean("magichound.integration"));
        var raw = new CopyOnWriteArrayList<RawTraffic>();
        var statuses = new CopyOnWriteArrayList<String>();
        var decoded = new CopyOnWriteArrayList<InputChunk>();
        var exe = Path.of(ProcessHandle.current().info().command().orElseThrow());
        var address = InetAddress.getByName("127.0.0.1");
        byte[] tcp = {22, 3, 1, 0, 8, -1, 0, 42};
        byte[] udp = {0, 0, 0, 1, -1, 2, -2};
        try (var server = new ServerSocket(0, 1, address);
                var client = new Socket(address, server.getLocalPort());
                var peer = server.accept();
                var sender = new DatagramSocket(0, address);
                var receiver = new DatagramSocket(0, address);
                var monitor =
                        new GameMonitor(
                                exe,
                                "Automatic",
                                decoded::add,
                                raw::add,
                                snapshot -> {},
                                statuses::add,
                                gate -> {})) {
            long ready = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            while (System.nanoTime() < ready
                    && statuses.stream().noneMatch(s -> s.contains("capture running")))
                Thread.sleep(100);
            assertTrue(
                    statuses.stream().anyMatch(s -> s.contains("capture running")),
                    statuses.toString());
            client.getOutputStream().write(tcp);
            assertArrayEquals(tcp, peer.getInputStream().readNBytes(tcp.length));
            sender.send(new DatagramPacket(udp, udp.length, address, receiver.getLocalPort()));
            receiver.setSoTimeout(5000);
            var received = new DatagramPacket(new byte[65535], 65535);
            receiver.receive(received);
            receiver.send(new DatagramPacket(new byte[0], 0, address, sender.getLocalPort()));
            long end = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (System.nanoTime() < end
                    && (raw.stream().noneMatch(t -> Arrays.equals(t.bytes(), tcp))
                            || raw.stream().noneMatch(t -> Arrays.equals(t.bytes(), udp))
                            || raw.stream()
                                    .noneMatch(
                                            t ->
                                                    t.context().transport().equals("UDP")
                                                            && t.bytes().length == 0)))
                Thread.sleep(100);
            assertTrue(
                    raw.stream()
                            .anyMatch(
                                    t ->
                                            t.context().transport().equals("TCP")
                                                    && Arrays.equals(t.bytes(), tcp)),
                    statuses
                            + " observed="
                            + raw.stream().map(t -> t.label() + ":" + t.bytes().length).toList());
            assertTrue(
                    raw.stream()
                            .anyMatch(
                                    t ->
                                            t.context().transport().equals("UDP")
                                                    && Arrays.equals(t.bytes(), udp)),
                    statuses.toString());
            assertTrue(
                    raw.stream()
                            .anyMatch(
                                    t ->
                                            t.context().transport().equals("UDP")
                                                    && t.bytes().length == 0),
                    statuses.toString());
            assertTrue(
                    raw.stream().allMatch(t -> t.context().pid() == ProcessHandle.current().pid()));
            assertTrue(decoded.isEmpty());
        }
    }

    @Test
    void automaticMultiInterfaceCaptureKeepsDeliveringAfterStartup() throws Exception {
        Assumptions.assumeTrue(Boolean.getBoolean("magichound.integration"));
        Assumptions.assumeTrue(
                WiresharkCapture.automaticInterfaces().size() > 1,
                "Regression requires multiple capture interfaces");
        var packets = new LinkedBlockingQueue<WiresharkCapture.Packet>();
        var failures = new LinkedBlockingQueue<Exception>();
        var address = InetAddress.getByName("127.0.0.1");
        try (var receiver = new DatagramSocket(0, address);
                var sender = new DatagramSocket(0, address);
                var capture = WiresharkCapture.automatic("Automatic")) {
            var reader =
                    Thread.startVirtualThread(
                            () -> {
                                try {
                                    capture.packets(packets::add);
                                } catch (Exception ex) {
                                    failures.add(ex);
                                }
                            });
            try {
                capture.awaitReady();
                var expected = new LinkedHashSet<String>();
                for (int i = 0; i < 12; i++) {
                    String text = "magic-hound-multiple-adapters-" + i;
                    expected.add(text);
                    byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
                    sender.send(
                            new DatagramPacket(
                                    bytes, bytes.length, address, receiver.getLocalPort()));
                    Thread.sleep(80);
                }
                var observed = new HashSet<String>();
                long end = System.nanoTime() + Duration.ofSeconds(8).toNanos();
                while (System.nanoTime() < end && !observed.equals(expected)) {
                    assertTrue(failures.isEmpty(), () -> "Capture failed: " + failures.peek());
                    var p = packets.poll(100, TimeUnit.MILLISECONDS);
                    if (p != null
                            && p.protocol().equals("UDP")
                            && p.destination().equals("127.0.0.1:" + receiver.getLocalPort()))
                        observed.add(new String(p.bytes(), StandardCharsets.UTF_8));
                }
                assertEquals(
                        expected,
                        observed,
                        "Automatic capture must deliver the entire burst, not just its first"
                            + " packet");
            } finally {
                capture.close();
                reader.interrupt();
                reader.join(3000);
            }
        }
    }
}
