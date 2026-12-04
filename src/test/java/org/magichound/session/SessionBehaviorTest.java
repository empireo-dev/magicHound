package org.magichound.session;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.magichound.catalog.MessageCatalog;
import org.magichound.gate.*;
import org.magichound.input.*;

import java.nio.file.*;
import java.time.Instant;
import java.util.*;

class SessionBehaviorTest {
    @TempDir Path dir;

    @Test
    void recordingEverythingIgnoresAllFiltersAndPausedDisplayAndSurvivesReopen() throws Exception {
        var catalog = new MessageCatalog();
        var preset =
                DashboardPreset.parse(
                        "{\"untracked\":[\"Gate\",\"MMO\",\"Direct\",\"TCP\",\"UDP\"],\"unrecorded\":[\"\"]}");
        assertTrue(
                DashboardPreset.parse("{\"untracked\":[\"\"]}").untracked.isEmpty(),
                "Removed All Traffic switch cannot leave every eye disabled");
        var file = dir.resolve("everything.mhs");
        var originals = new HashMap<Long, byte[]>();
        try (var store = new SessionStore(dir.resolve("everything.sqlite"));
                var session = new CaptureSession(catalog, store, preset)) {
            session.tracking(false);
            session.recording(true);
            assertFalse(session.tracking());
            for (var chunk : SyntheticRun.create(catalog, "gate", Instant.EPOCH))
                assertTrue(session.accept(chunk).added().isEmpty());
            var operation =
                    org.magichound.catalog.GateOperations.ALL.stream()
                            .filter(
                                    o ->
                                            o.direction().equals("s2c")
                                                    && o.name().equals("entity_message"))
                            .findFirst()
                            .orElseThrow();
            byte[] failed =
                    java.nio.ByteBuffer.allocate(7)
                            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                            .putInt(3)
                            .putShort((short) operation.ordinal())
                            .put((byte) 0xff)
                            .array();
            assertTrue(
                    session.accept(new InputChunk("gate", Direction.S2C, Instant.EPOCH, failed))
                            .added()
                            .isEmpty());
            for (String transport : List.of("TCP", "UDP", "UDP")) {
                byte[] bytes = session.recordedCount() == 22 ? new byte[0] : new byte[] {0, -1, 42};
                assertTrue(
                        session.accept(
                                        new RawTraffic(
                                                new TrafficContext(
                                                        transport,
                                                        "" + transport,
                                                        "127.0.0.1:1",
                                                        "127.0.0.1:2",
                                                        42,
                                                        "game.exe",
                                                        "Unknown",
                                                        null,
                                                        null),
                                                Direction.C2S,
                                                Instant.EPOCH,
                                                bytes,
                                                123,
                                                456,
                                                0x18,
                                                "fixture"))
                                .added()
                                .isEmpty());
            }
            assertEquals(23, session.recordedCount());
            assertEquals(23, session.recordedRows().size());
            assertTrue(session.recordedRows().stream().noneMatch(preset::tracked));
            assertTrue(session.recordedRows().stream().anyMatch(r -> r.tag().endsWith("::Failed")));
            for (var row : session.recordedRows())
                originals.put(row.sequence(), session.inspect(row).frame());
            var all = DashboardPreset.parse(preset.json());
            for (String group : List.of("Gate", "MMO", "Direct", "TCP", "UDP"))
                all.select(group, true);
            session.applyPreset(all);
            assertTrue(session.recordedRows().stream().allMatch(all::tracked));
            session.recording(false);
            session.tracking(true);
            for (var chunk : SyntheticRun.create(catalog, "later", Instant.EPOCH))
                session.accept(chunk);
            assertEquals(23, session.recordedCount());
            assertEquals(
                    List.of("record", "pause"),
                    store.events().stream().map(SessionStore.Event::action).toList());
            session.save(file);
        }
        var opened = SessionStore.open(file, dir.resolve("reopened-all.sqlite"));
        try (var session = new CaptureSession(catalog, opened.store(), opened.preset())) {
            assertFalse(session.recording());
            assertEquals(23, session.recordedCount());
            for (var row : session.recordedRows())
                assertArrayEquals(originals.get(row.sequence()), session.inspect(row).frame());
            var item =
                    session.recordedRows().stream()
                            .filter(r -> r.label().equals("update_item"))
                            .findFirst()
                            .orElseThrow();
            assertEquals("42", session.inspect(item).decoded().arguments().get("item_id"));
        }
    }

    @Test
    void filtersDoNotWriteRecordingSelectionEvents() throws Exception {
        var catalog = new MessageCatalog();
        try (var store = new SessionStore(dir.resolve("session.sqlite"));
                var session = new CaptureSession(catalog, store, new DashboardPreset())) {
            var preset = DashboardPreset.parse(session.preset.json());
            preset.select("Gate", false);
            session.applyPreset(preset);
            assertTrue(store.events().isEmpty());
            session.recording(true);
            session.tracking(false);
            assertTrue(session.recording());
            assertTrue(session.pauses().isEmpty());
            session.recording(false);
            assertEquals(List.of(0L), session.pauses());
        }
    }

    @Test
    void presetsKeepViewFiltersAndDiscardLegacyRecordingSelections() {
        var preset =
                DashboardPreset.parse(
                        "{\"unrecorded\":[\"\",\"Gate\"],\"untracked\":[\"Gate::entity_rpc\"]}");
        preset.select("Gate", false);
        preset.select("Gate", true);
        assertFalse(preset.tracked("Gate::entity_rpc::sample"));
        assertTrue(preset.tracked("Gate::other"));
        assertFalse(preset.json().contains("unrecorded"));
    }

    @Test
    void inspectorsPinUnrecordedFramesAcrossEviction() throws Exception {
        var history = new LiveHistory(600);
        var frame = new SessionStore.SavedFrame(new byte[200], GateConnectionContext.empty());
        var detail =
                new DecodedMessage(
                        0,
                        "sample",
                        null,
                        null,
                        null,
                        null,
                        null,
                        "example",
                        Map.of(),
                        null,
                        frame.context());
        history.add(1, frame, detail);
        history.pin(1);
        history.pin(1);
        for (int i = 2; i <= 5; i++) history.add(i, frame, detail);
        assertNotNull(history.get(1));
        history.release(1);
        assertNotNull(history.get(1));
        history.release(1);
        history.add(6, frame, detail);
        history.add(7, frame, detail);
        assertNull(history.get(1));
    }

    @Test
    void interruptedInputRetainsTheCompleteFrames() throws Exception {
        var catalog = new MessageCatalog();
        var db = dir.resolve("work.sqlite");
        try (var session =
                new CaptureSession(catalog, new SessionStore(db), new DashboardPreset())) {
            session.recording(true);
            var chunk =
                    new InputChunk(
                            "a",
                            Direction.C2S,
                            Instant.EPOCH,
                            new byte[] {2, 0, 0, 0, 0, 0, -1, -1, -1, -1});
            assertThrows(java.io.IOException.class, () -> session.accept(chunk));
            assertEquals(1, session.recordedRows().size());
        }
    }
}
