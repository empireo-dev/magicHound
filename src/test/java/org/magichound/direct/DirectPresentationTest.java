package org.magichound.direct;

import static org.junit.jupiter.api.Assertions.*;
import static org.magichound.direct.DirectLinksTest.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.magichound.catalog.MessageCatalog;
import org.magichound.gate.Direction;
import org.magichound.input.*;
import org.magichound.session.*;

import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.zip.Deflater;

class DirectPresentationTest {
    @TempDir Path temp;

    static RawTraffic raw(TrafficContext c, Direction d, byte[] bytes) {
        return new RawTraffic(c, d, Instant.EPOCH, bytes, 0, 0, 0, "test-interface");
    }

    static List<byte[]> fiveFragments() throws Exception {
        byte[] bytes = frame(request("request_seed", a(s("instance")), 1));
        var packets = new ArrayList<byte[]>();
        for (int i = 0; i < 5; i++)
            packets.add(
                    DirectWireTest.segment(
                            0x51,
                            4 - i,
                            i,
                            Arrays.copyOfRange(
                                    bytes, bytes.length * i / 5, bytes.length * (i + 1) / 5)));
        return packets;
    }

    static void update(
            Map<Long, MessageRow> log, CaptureSession run, CaptureSession.Update update) {
        update.removed().forEach(log::remove);
        for (var row : update.added()) if (run.logVisible(row)) log.put(row.sequence(), row);
    }

    @Test
    void fiveDatagramsBecomeOneRowAndRemainInspectableAfterSave() throws Exception {
        var catalog = new MessageCatalog();
        var packets = fiveFragments();
        var archive = temp.resolve("assembled.mhs");
        try (var store = new SessionStore(temp.resolve("live.sqlite"));
                var run = new CaptureSession(catalog, store, new DashboardPreset())) {
            run.recording(true);
            var log = new LinkedHashMap<Long, MessageRow>();
            for (int i = 0; i < 5; i++) {
                update(
                        log,
                        run,
                        run.accept(raw(context(List.of()), Direction.C2S, packets.get(i))));
                assertEquals(i == 4 ? 1 : i + 1, log.size());
            }
            var message = log.values().iterator().next();
            assertEquals("request_seed", run.inspect(message).decoded().method());
            assertEquals(6, store.recordCount());
            assertEquals(1, run.recordedRows().size());
            var inspected = run.inspect(message);
            assertEquals(5, inspected.sourcePackets().size());
            for (int i = 0; i < 5; i++)
                assertArrayEquals(packets.get(i), inspected.sourcePackets().get(i).bytes());
            assertTrue(
                    InspectorText.stages(inspected)
                            .get("Source datagrams")
                            .contains("test-interface"));
            update(
                    log,
                    run,
                    run.accept(raw(context(List.of()), Direction.C2S, new byte[] {9, 8, 7})));
            assertEquals(2, log.size()); // undecodable traffic is not hidden with its connection
            var preset = new DashboardPreset();
            preset.select("Direct", false);
            run.applyPreset(preset);
            assertEquals(
                    2, run.recordedRows().size()); // Track does not resurrect constituent packets
            assertEquals(1, run.recordedRows().stream().filter(preset::tracked).count());
            run.save(archive);
        }
        var opened = SessionStore.open(archive, temp.resolve("reopened.sqlite"));
        try (var run = new CaptureSession(catalog, opened.store(), opened.preset())) {
            assertEquals(7, run.recordedCount());
            assertEquals(2, run.recordedRows().size());
            var inspected = run.inspect(run.recordedRows().getFirst());
            assertEquals(5, inspected.sourcePackets().size());
            for (int i = 0; i < 5; i++)
                assertArrayEquals(packets.get(i), inspected.sourcePackets().get(i).bytes());
        }
    }

    @Test
    void existingCaptureCollapsesOnlyLinkedInputsAndKeepsUnknownTraffic() throws Exception {
        Path source = Path.of("../../mhsessions/Gate 2026-12-04T14-58-41.mhs");
        org.junit.jupiter.api.Assumptions.assumeTrue(
                java.nio.file.Files.exists(source), "Private capture optional");
        var opened = SessionStore.open(source, temp.resolve("existing.sqlite"));
        var store = opened.store();
        store.reprocess(new MessageCatalog());
        try (var run = new CaptureSession(new MessageCatalog(), store, opened.preset())) {
            var all = store.rows();
            var presented = run.recordedRows();
            assertEquals(5535, all.size());
            assertTrue(presented.size() < all.size());
            assertEquals(all.size() - store.assembledSources().size(), presented.size());
            assertEquals(
                    425,
                    presented.stream().filter(row -> row.tag().equals("UDP::Unknowns")).count());
            int messages = 0;
            for (var row : presented)
                if (store.isDirect(row.sequence())) {
                    messages++;
                    var inspection = run.inspect(row);
                    assertFalse(inspection.sourcePackets().isEmpty());
                    assertTrue(
                            inspection.sourcePackets().stream()
                                    .allMatch(packet -> packet.unavailable() == null));
                    for (var packet : inspection.sourcePackets())
                        assertArrayEquals(store.frame(packet.sequence()).bytes(), packet.bytes());
                }
            assertEquals(
                    0,
                    presented.stream().filter(row -> row.tag().equals("MMO::Transport")).count());
            assertEquals(651 + 1664, store.assembledSources().size());
            var gateRows =
                    presented.stream()
                            .filter(row -> row.connection().equals("tcp-b12e8628-168"))
                            .toList();
            assertEquals(855, gateRows.size());
            assertTrue(gateRows.stream().noneMatch(row -> row.label().equals("TCP segment")));
            assertEquals(
                    1769,
                    presented.stream().filter(row -> row.label().equals("TCP segment")).count());
            var gatePackets = run.inspect(gateRows.getFirst()).transportPackets();
            assertEquals(1664, gatePackets.size());
            for (var packet : gatePackets)
                assertArrayEquals(
                        store.frame(packet.source().sequence()).bytes(), packet.source().bytes());
            int retained = 0;
            for (var connection :
                    List.of(
                            "udp-b12e8628-118",
                            "udp-b12e8628-167",
                            "udp-b12e8628-203",
                            "udp-b12e8628-212"))
                retained += store.transportPackets(connection).size();
            assertEquals(651, retained);
            assertEquals(171, messages);
            assertEquals(5535, store.recordCount());
        }
    }

    @Test
    void retransmissionsAcksAndControlsAreInspectableWithoutSeparateLogRows() throws Exception {
        var packets = fiveFragments();
        var log = new LinkedHashMap<Long, MessageRow>();
        var c = context(List.of());
        try (var store = new SessionStore(temp.resolve("transport.sqlite"));
                var run = new CaptureSession(new MessageCatalog(), store, new DashboardPreset())) {
            run.recording(true);
            for (var packet : packets) update(log, run, run.accept(raw(c, Direction.C2S, packet)));
            var message = log.values().iterator().next();
            update(log, run, run.accept(raw(c, Direction.C2S, packets.getFirst())));
            update(
                    log,
                    run,
                    run.accept(
                            raw(
                                    c,
                                    Direction.S2C,
                                    DirectWireTest.segment(0x56, 0, 4, new byte[0]))));
            byte[] control = new byte[30];
            control[0] = 0x5d;
            control[5] = 4;
            update(log, run, run.accept(raw(c, Direction.S2C, control)));
            assertEquals(1, log.size());
            assertEquals(9, store.recordCount());
            var inspection = run.inspect(message);
            assertEquals(5, inspection.sourcePackets().size());
            assertEquals(8, inspection.transportPackets().size());
            assertTrue(
                    inspection.transportPackets().stream()
                            .anyMatch(p -> p.role().contains("Acknowledgement")));
            assertTrue(
                    inspection.transportPackets().stream()
                            .anyMatch(p -> p.role().equals("Connection control")));
            update(log, run, run.accept(raw(c, Direction.C2S, new byte[] {1, 2, 3, 4})));
            assertEquals(2, log.size());
            assertEquals(2, run.recordedRows().size());
        }
    }

    @Test
    void redundantFecRepairAlsoFoldsAfterValidatedAssembly() throws Exception {
        var c = context(List.of());
        var log = new LinkedHashMap<Long, MessageRow>();
        try (var store = new SessionStore(temp.resolve("fec.sqlite"));
                var run = new CaptureSession(new MessageCatalog(), store, new DashboardPreset())) {
            run.recording(true);
            byte[] setup = new byte[30];
            setup[0] = 0x5d;
            setup[5] = 2;
            java.nio.ByteBuffer.wrap(setup)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    .putInt(6, 0x06c22803);
            update(log, run, run.accept(raw(c, Direction.S2C, setup)));
            assertEquals(1, log.size());
            byte[] bundle =
                    DirectWireTest.segment(0x51, 0, 0, frame(request("request_seed", a(), 1)));
            byte[] first = Arrays.copyOf(bundle, 248), second = new byte[248];
            update(
                    log,
                    run,
                    run.accept(
                            raw(
                                    c,
                                    Direction.C2S,
                                    DirectWireTest.shard(1, 0, bundle.length, first))));
            assertEquals(2, log.size());
            update(
                    log,
                    run,
                    run.accept(
                            raw(
                                    c,
                                    Direction.C2S,
                                    DirectWireTest.shard(1, 1, bundle.length, second))));
            assertEquals(1, log.size());
            update(
                    log,
                    run,
                    run.accept(
                            raw(
                                    c,
                                    Direction.C2S,
                                    DirectWireTest.shard(1, 2, bundle.length, first))));
            assertEquals(1, log.size());
            assertEquals(4, run.inspect(log.values().iterator().next()).transportPackets().size());
            assertEquals(5, store.recordCount());
        }
    }

    @Test
    void hiddenUnrecordedInputsStillReachMessageInspector() throws Exception {
        var preset = new DashboardPreset();
        preset.select("UDP", false);
        try (var run =
                new CaptureSession(
                        new MessageCatalog(),
                        new SessionStore(temp.resolve("live.sqlite")),
                        preset)) {
            var log = new LinkedHashMap<Long, MessageRow>();
            for (var packet : fiveFragments())
                update(log, run, run.accept(raw(context(List.of()), Direction.C2S, packet)));
            assertEquals(1, log.size());
            assertEquals(0, run.recordedCount());
            var sources = run.inspect(log.values().iterator().next()).sourcePackets();
            assertEquals(5, sources.size());
            assertTrue(sources.stream().allMatch(p -> p.unavailable() == null));
        }
    }

    @Test
    void packetWithUnfinishedFrameStaysVisibleUntilItCompletes() throws Exception {
        byte[] keyBytes = new byte[20];
        Arrays.fill(keyBytes, (byte) 7);
        var c = context(List.of(key("SpaceDirect", HexFormat.of().formatHex(keyBytes))));
        var deflater = new Deflater();
        var cipher = new DirectWire.Rc4(keyBytes);
        try (var store = new SessionStore(temp.resolve("partial.sqlite"));
                var run = new CaptureSession(new MessageCatalog(), store, new DashboardPreset())) {
            run.recording(true);
            run.accept(
                    raw(
                            c,
                            Direction.C2S,
                            DirectWireTest.segment(
                                    0x51, 0, 0, frame(request("request_seed", a(), 1)))));
            run.accept(
                    raw(
                            c,
                            Direction.S2C,
                            DirectWireTest.segment(0x51, 0, 0, frame(reply(1, n(123))))));
            run.accept(
                    raw(
                            c,
                            Direction.C2S,
                            DirectWireTest.segment(
                                    0x51,
                                    0,
                                    1,
                                    zip(
                                            deflater,
                                            frame(
                                                    request(
                                                            "check_seed",
                                                            a(
                                                                    s("wrapped"),
                                                                    s("instance"),
                                                                    s("avatar")),
                                                            2))))));
            byte[] first = frame(request("future_service", a(n(1)), 3)),
                    second = frame(request("another_service", a(n(2)), 4));
            byte[] mixed = DirectWireTest.concat(first, Arrays.copyOf(second, 5));
            var update =
                    run.accept(
                            raw(
                                    c,
                                    Direction.C2S,
                                    DirectWireTest.segment(
                                            0x51, 0, 2, cipher.apply(zip(deflater, mixed)))));
            var packet =
                    update.added().stream()
                            .filter(r -> r.label().equals("UDP datagram"))
                            .findFirst()
                            .orElseThrow();
            assertTrue(run.logVisible(packet));
            assertTrue(
                    store.assembledSources().isEmpty()
                            || !store.assembledSources().contains(packet.sequence()));
            run.accept(
                    raw(
                            c,
                            Direction.C2S,
                            DirectWireTest.segment(
                                    0x51,
                                    0,
                                    3,
                                    cipher.apply(
                                            zip(
                                                    deflater,
                                                    Arrays.copyOfRange(
                                                            second, 5, second.length))))));
            assertFalse(run.logVisible(packet));
            assertTrue(store.assembledSources().contains(packet.sequence()));
            assertNotNull(store.frame(packet.sequence()).packet());
        } finally {
            deflater.end();
        }
    }
}
