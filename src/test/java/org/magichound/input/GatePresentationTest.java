package org.magichound.input;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.magichound.gate.*;
import org.magichound.session.*;

import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

class GatePresentationTest {
    @TempDir Path temp;

    static TrafficContext context(boolean key) {
        return new TrafficContext(
                "gate",
                "TCP",
                "192.0.2.1:50000",
                "192.0.2.2:7000",
                123,
                "game.exe",
                "Gate",
                1234L,
                key ? HexFormat.of().formatHex(GateTransportTest.KEY) : null);
    }

    @BeforeAll
    static void fixture() throws Exception {
        GateTransportTest.fixtures();
    }

    static RawTraffic packet(TrafficContext c, Direction d, long seq, int flags, byte[] bytes) {
        return new RawTraffic(c, d, Instant.EPOCH, bytes, seq, 0, flags, "test-interface");
    }

    static List<RawTraffic> packets(boolean compressed, boolean key) {
        var c = context(key);
        var result = new ArrayList<RawTraffic>();
        result.add(packet(c, Direction.C2S, 100, 2, new byte[0]));
        result.add(packet(c, Direction.S2C, 200, 18, new byte[0]));
        var wire = GateTransportTest.protectedWire(compressed);
        for (var d : Direction.values()) {
            var bytes = wire.get(d);
            for (int pos = 0; pos < bytes.length; pos += 17) {
                var p =
                        packet(
                                c,
                                d,
                                (d == Direction.C2S ? 101 : 201) + pos,
                                24,
                                Arrays.copyOfRange(bytes, pos, Math.min(pos + 17, bytes.length)));
                result.add(p);
                result.add(p); // Exact retransmission is evidence, not a second message.
            }
        }
        result.add(packet(c, Direction.S2C, 201 + wire.get(Direction.S2C).length, 16, new byte[0]));
        return result;
    }

    static void expected(GateEvidence evidence) throws Exception {
        for (var d : Direction.values())
            new GateFrameReader()
                    .accept(
                            GateTransportTest.readableByDirection().get(d),
                            frame -> evidence.message("gate", d, frame));
    }

    @Test
    void completeStreamsFoldOnlyAfterMatchingMessages() throws Exception {
        for (boolean compressed : List.of(false, true))
            try (var evidence = new GateEvidence()) {
                var packets = packets(compressed, true);
                for (int i = 0; i < packets.size(); i++) evidence.accept(packets.get(i), i + 1);
                assertTrue(
                        evidence.drainFoldedPackets().isEmpty(),
                        "No actual assembled messages yet");
                expected(evidence);
                assertEquals(packets.size(), evidence.drainFoldedPackets().size());
            }
    }

    @Test
    void missingKeyAndIncompleteCiphertextStayVisibleUntilResolved() throws Exception {
        try (var evidence = new GateEvidence()) {
            expected(evidence);
            var packets = packets(true, false);
            for (int i = 0; i < packets.size(); i++) evidence.accept(packets.get(i), i + 1);
            int early = evidence.drainFoldedPackets().size();
            assertTrue(early < packets.size());
            evidence.update(context(true));
            assertEquals(packets.size(), early + evidence.drainFoldedPackets().size());
        }
        try (var evidence = new GateEvidence()) {
            expected(evidence);
            var wire = GateTransportTest.protectedWire(true);
            evidence.accept(packet(context(true), Direction.C2S, 100, 2, new byte[0]), 1);
            evidence.accept(packet(context(true), Direction.S2C, 200, 18, new byte[0]), 2);
            evidence.accept(
                    packet(context(true), Direction.C2S, 101, 24, wire.get(Direction.C2S)), 3);
            byte[] inbound = wire.get(Direction.S2C);
            evidence.accept(
                    packet(
                            context(true),
                            Direction.S2C,
                            201,
                            24,
                            Arrays.copyOf(inbound, inbound.length - 1)),
                    4);
            assertTrue(evidence.drainFoldedPackets().isEmpty());
            evidence.accept(
                    packet(
                            context(true),
                            Direction.S2C,
                            200 + inbound.length,
                            24,
                            new byte[] {inbound[inbound.length - 1]}),
                    5);
            assertEquals(5, evidence.drainFoldedPackets().size());
        }
    }

    @Test
    void gapsMidstreamAndMismatchedFramesRemainVisible() throws Exception {
        try (var evidence = new GateEvidence()) {
            expected(evidence);
            var wire = GateTransportTest.protectedWire(false);
            evidence.accept(
                    packet(context(true), Direction.C2S, 101, 24, wire.get(Direction.C2S)), 1);
            evidence.accept(
                    packet(context(true), Direction.S2C, 201, 24, wire.get(Direction.S2C)), 2);
            assertTrue(evidence.drainFoldedPackets().isEmpty());
        }
        try (var evidence = new GateEvidence()) {
            expected(evidence);
            var packets = packets(false, true);
            for (int i = 0; i < packets.size(); i++) {
                var p = packets.get(i);
                if (p.direction() == Direction.C2S && p.sequence() == 101) continue;
                evidence.accept(p, i + 1);
            }
            assertTrue(evidence.drainFoldedPackets().isEmpty());
        }
        try (var evidence = new GateEvidence()) {
            evidence.message("gate", Direction.C2S, new byte[] {2, 0, 0, 0, 99, 0});
            expected(evidence);
            var packets = packets(false, true);
            for (int i = 0; i < packets.size(); i++) evidence.accept(packets.get(i), i + 1);
            assertTrue(evidence.drainFoldedPackets().isEmpty());
        }
    }

    @Test
    void liveAndReopenedLogRetainRawBytesInGateInspector() throws Exception {
        var catalog = GateTransportTest.catalog;
        var archive = temp.resolve("gate.mhs");
        var packets = packets(true, true);
        int messages;
        try (var store = new SessionStore(temp.resolve("live.sqlite"));
                var run = new CaptureSession(catalog, store, new DashboardPreset())) {
            run.recording(true);
            for (var packet : packets) run.accept(packet);
            for (var d : Direction.values())
                run.accept(
                        new InputChunk(
                                "gate",
                                d,
                                Instant.EPOCH,
                                GateTransportTest.readableByDirection().get(d)));
            messages = run.recordedRows().size();
            assertEquals(19, messages);
            assertEquals(messages + packets.size(), store.recordCount());
            var inspected = run.inspect(run.recordedRows().getFirst());
            assertEquals(packets.size(), inspected.transportPackets().size());
            for (int i = 0; i < packets.size(); i++)
                assertArrayEquals(
                        packets.get(i).bytes(),
                        inspected.transportPackets().get(i).source().bytes());
            // A future unassembled TCP tail remains visible even on the known Gate connection.
            var last = packets.getLast();
            run.accept(packet(context(true), Direction.S2C, last.sequence(), 24, new byte[] {1}));
            assertEquals(messages + 1, run.recordedRows().size());
            run.save(archive);
        }
        var opened = SessionStore.open(archive, temp.resolve("replay.sqlite"));
        try (var store = opened.store()) {
            store.reprocess(catalog);
            try (var run = new CaptureSession(catalog, store, opened.preset())) {
                assertEquals(messages + 1, run.recordedRows().size());
                assertEquals(
                        packets.size(),
                        run.inspect(run.recordedRows().getFirst()).transportPackets().size());
            }
        }
    }

    @Test
    void unrecordedHiddenRawEvidenceRemainsInspectable() throws Exception {
        var preset = new DashboardPreset();
        preset.select("Gate::Transport", false);
        try (var store = new SessionStore(temp.resolve("unrecorded.sqlite"));
                var run = new CaptureSession(GateTransportTest.catalog, store, preset)) {
            var packets = packets(false, true);
            for (var packet : packets) run.accept(packet);
            var rows = new ArrayList<MessageRow>();
            for (var d : Direction.values())
                rows.addAll(
                        run.accept(
                                        new InputChunk(
                                                "gate",
                                                d,
                                                Instant.EPOCH,
                                                GateTransportTest.readableByDirection().get(d)))
                                .added());
            assertEquals(0, store.recordCount());
            assertEquals(19, rows.size());
            assertEquals(packets.size(), run.inspect(rows.getFirst()).transportPackets().size());
        }
    }

    @Test
    void continuousZlibWaitsForSplitSyncFlushMarker() throws Exception {
        var protectedWire = new EnumMap<Direction, byte[]>(Direction.class);
        for (var d : Direction.values()) {
            var frames = new ArrayList<byte[]>();
            new GateFrameReader()
                    .accept(GateTransportTest.readableByDirection().get(d), frames::add);
            int clearCount = d == Direction.C2S ? 2 : 1;
            var wire = new java.io.ByteArrayOutputStream();
            for (int i = 0; i < clearCount; i++) wire.writeBytes(frames.get(i));
            var plain = new java.io.ByteArrayOutputStream();
            plain.writeBytes(frames.get(clearCount));
            var compressor = new java.util.zip.Deflater();
            byte[] buffer = new byte[8192];
            for (int i = clearCount + 1; i < frames.size(); i++) {
                compressor.setInput(frames.get(i));
                int n;
                do {
                    n =
                            compressor.deflate(
                                    buffer, 0, buffer.length, java.util.zip.Deflater.SYNC_FLUSH);
                    plain.write(buffer, 0, n);
                } while (n == buffer.length);
            }
            compressor.end();
            wire.writeBytes(new Rc4(GateTransportTest.KEY).process(plain.toByteArray()));
            protectedWire.put(d, wire.toByteArray());
        }
        try (var evidence = new GateEvidence()) {
            expected(evidence);
            evidence.accept(packet(context(true), Direction.C2S, 100, 2, new byte[0]), 1);
            evidence.accept(packet(context(true), Direction.S2C, 200, 18, new byte[0]), 2);
            evidence.accept(
                    packet(context(true), Direction.C2S, 101, 24, protectedWire.get(Direction.C2S)),
                    3);
            byte[] inbound = protectedWire.get(Direction.S2C);
            evidence.accept(
                    packet(
                            context(true),
                            Direction.S2C,
                            201,
                            24,
                            Arrays.copyOf(inbound, inbound.length - 1)),
                    4);
            assertTrue(
                    evidence.drainFoldedPackets().isEmpty(),
                    "Partial zlib flush still has unaccounted bytes");
            evidence.accept(
                    packet(
                            context(true),
                            Direction.S2C,
                            200 + inbound.length,
                            24,
                            new byte[] {inbound[inbound.length - 1]}),
                    5);
            assertEquals(5, evidence.drainFoldedPackets().size());
        }
    }
}
