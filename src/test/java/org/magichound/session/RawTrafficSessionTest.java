package org.magichound.session;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.magichound.catalog.MessageCatalog;
import org.magichound.gate.Direction;
import org.magichound.input.*;

import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

class RawTrafficSessionTest {
    @TempDir Path dir;

    private TrafficContext context(String transport) {
        return new TrafficContext(
                transport + "-connection",
                transport,
                "192.0.2.1:50001",
                "192.0.2.2:43210",
                42,
                "game.exe",
                "Unknown",
                null,
                null);
    }

    private RawTraffic raw(String transport, byte[] bytes) {
        return new RawTraffic(
                context(transport),
                Direction.S2C,
                Instant.parse("2026-12-03T00:00:00.123456789Z"),
                bytes,
                4294967295L,
                1234,
                24,
                "nic-2");
    }

    @Test
    void rawTcpUdpAndLateContextSurviveSaveReopenAndReprocess() throws Exception {
        var catalog = new MessageCatalog();
        var bundle = dir.resolve("mixed.mhs");
        byte[] tcp = {22, 3, 1, 0, -1, 0, 6};
        byte[] udp = {1, 2, 3, 4, 0, 6, -128};
        var tcpInput = raw("TCP", tcp);
        var udpInput = raw("UDP", udp);
        try (var run =
                new CaptureSession(
                        catalog,
                        new SessionStore(dir.resolve("source.sqlite")),
                        new DashboardPreset())) {
            run.recording(true);
            run.accept(tcpInput);
            run.accept(udpInput);
            run.accept(raw("UDP", new byte[0]));
            run.accept(
                    new InputChunk(
                            tcpInput.context().connection(),
                            Direction.C2S,
                            tcpInput.time(),
                            new byte[] {2, 0, 0, 0, 0, 0}));
            run.tracking(false);
            // Late key/context must survive even with no new displayed or recorded messages.
            run.connection(tcpInput.context().gate(1234L, "0123456789abcdef"));
            run.save(bundle);
        }
        var opened = SessionStore.open(bundle, dir.resolve("opened.sqlite"));
        try (var store = opened.store();
                var run = new CaptureSession(catalog, store, opened.preset())) {
            var rows = run.recordedRows();
            assertEquals(4, rows.size());
            assertEquals(tcpInput.time(), rows.getFirst().time());
            assertEquals(Direction.S2C, rows.getFirst().direction());
            assertEquals("TCP::Unknowns", rows.getFirst().tag());
            assertArrayEquals(tcp, run.inspect(rows.getFirst()).frame());
            assertArrayEquals(udp, run.inspect(rows.get(1)).frame());
            assertArrayEquals(new byte[0], run.inspect(rows.get(2)).frame());
            var inspection = run.inspect(rows.getFirst());
            assertNull(inspection.decoded());
            assertEquals(4294967295L, inspection.packet().sequence());
            assertEquals(1234, inspection.packet().acknowledgement());
            assertEquals("Unknown", inspection.transport().protocol());
            assertNull(inspection.transport().gateKey());
            assertEquals("0123456789abcdef", inspection.latestTransport().gateKey());
            assertTrue(InspectorText.format(inspection).contains("16 03 01 00 ff 00 06"));
            assertEquals(Map.of("Transport", 3, "Known", 1), store.reprocess(catalog));
            assertArrayEquals(tcp, store.frame(rows.getFirst().sequence()).bytes());
        }
    }

    @Test
    void unknownSelectionsFilterUiAndRecordingWithoutLosingContext() throws Exception {
        var catalog = new MessageCatalog();
        try (var run =
                new CaptureSession(
                        catalog,
                        new SessionStore(dir.resolve("live.sqlite")),
                        new DashboardPreset())) {
            run.preset.select("UDP", false, false);
            run.recording(true);
            assertTrue(run.accept(raw("UDP", new byte[] {1})).added().isEmpty());
            assertEquals(1, run.accept(raw("TCP", new byte[] {2})).added().size());
            run.tracking(false);
            assertTrue(run.accept(raw("TCP", new byte[] {3})).added().isEmpty());
            run.connection(context("TCP").gate(77L, "aabb"));
            run.tracking(true);
            var update = run.accept(raw("TCP", new byte[] {4}));
            assertFalse(update.added().getFirst().recorded());
            assertEquals(1, run.recordedRows().size());
            assertArrayEquals(new byte[] {4}, run.inspect(update.added().getFirst()).frame());
        }
    }

    @Test
    void oneGateSelectionAppliesToBothCatalogDirectionsAndMigratesOldLayouts() {
        var preset =
                DashboardPreset.parse(
                        "{\"panels\":[\"server_to_client::Gate\",\"client_to_server::Gate\"],"
                            + "\"untracked\":[\"server_to_client::Gate::entity_rpc\"],\"unrecorded\":[]}");
        assertEquals(List.of("Gate"), preset.panels);
        assertFalse(preset.tracked("client_to_server::Gate::entity_rpc::example"));
        assertFalse(preset.tracked("server_to_client::Gate::entity_rpc::example"));
        preset.select("Gate::entity_rpc", false, true);
        assertTrue(preset.tracked("client_to_server::Gate::entity_rpc::example"));
        assertTrue(preset.tracked("server_to_client::Gate::entity_rpc::example"));
        assertTrue(DashboardPreset.includes("Gate", "client_to_server::Gate::handshake"));
        assertTrue(DashboardPreset.includes("Gate", "server_to_client::Gate::handshake"));
        assertFalse(DashboardPreset.includes("Gate", "UDP::Unknowns"));
    }
}
