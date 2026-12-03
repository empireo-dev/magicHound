package org.magichound.session;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.magichound.catalog.MessageCatalog;
import org.magichound.gate.*;
import org.magichound.input.SyntheticRun;

import java.nio.file.*;
import java.time.Instant;
import java.util.*;

class ReprocessTest {
    @TempDir Path dir;

    @Test
    void unknownAndDecodeFailedFramesAreSavedVerbatim() throws Exception {
        var catalog = new MessageCatalog();
        byte[] failed = {3, 0, 0, 0, 5, 0, -1};
        byte[] unknown = {3, 0, 0, 0, -2, -1, 42};
        var bundle = dir.resolve("failures.mhs");
        try (var run =
                new CaptureSession(
                        catalog,
                        new SessionStore(dir.resolve("failures.sqlite")),
                        new DashboardPreset())) {
            run.recording(true);
            run.accept(
                    new org.magichound.input.InputChunk(
                            "wire", Direction.S2C, Instant.EPOCH, failed));
            run.accept(
                    new org.magichound.input.InputChunk(
                            "wire", Direction.S2C, Instant.EPOCH, unknown));
            run.save(bundle);
        }
        var opened = SessionStore.open(bundle, dir.resolve("failures-reopened.sqlite"));
        try (var store = opened.store()) {
            assertArrayEquals(failed, store.frame(1).bytes());
            assertArrayEquals(unknown, store.frame(2).bytes());
            assertTrue(store.rows().getFirst().tag().endsWith("::Failed"));
            assertTrue(store.rows().getLast().tag().endsWith("::Unknowns"));
            assertEquals(Map.of("Failed", 1, "Unknown", 1), store.reprocess(catalog));
            assertArrayEquals(failed, store.frame(1).bytes());
            assertArrayEquals(unknown, store.frame(2).bytes());
        }
    }

    @Test
    void rebuildsMissingSaltsAndLabelsWithoutChangingFramesIdentityEventsOrLayout()
            throws Exception {
        var catalog = new MessageCatalog();
        var originalBytes = new HashMap<Long, byte[]>();
        String identity;
        var layout = new DashboardPreset();
        layout.panels.clear();
        layout.panels.add("server_to_client::Gate");
        var bundle = dir.resolve("repaired.mhs");
        var sourceLog = new SessionStore(dir.resolve("source.sqlite"));
        try (var source = new CaptureSession(catalog, sourceLog, new DashboardPreset());
                var broken = new SessionStore(dir.resolve("broken.sqlite"))) {
            source.recording(true);
            for (var c : SyntheticRun.create(catalog, "fixture", Instant.EPOCH)) source.accept(c);
            for (var row : source.recordedRows()) {
                var saved = source.inspect(row);
                originalBytes.put(row.sequence(), saved.frame());
                // Reproduce a legacy recording that saved entity/alias context but failed to learn
                // salts.
                var before = sourceLog.frame(row.sequence()).context();
                broken.append(
                        new MessageRow(
                                row.sequence(),
                                row.time(),
                                row.connection(),
                                row.direction(),
                                null,
                                row.direction().catalogName + "::Gate::Unknowns",
                                "Unknown",
                                "",
                                true,
                                false),
                        saved.frame(),
                        new GateConnectionContext(before.entities(), before.aliases(), Map.of()));
            }
            broken.event(19, "pause", null);
            identity = broken.recordingId;
            var counts = broken.reprocess(catalog);
            assertEquals(16, counts.get("Known"));
            assertEquals(counts, broken.reprocess(catalog));
            broken.save(bundle, layout);
        }
        var opened = SessionStore.open(bundle, dir.resolve("reopened.sqlite"));
        try (var store = opened.store()) {
            assertEquals(identity, store.recordingId);
            assertEquals(List.of(19L), store.pauses());
            assertEquals(List.of("Gate"), opened.preset().panels);
            for (var row : store.rows())
                assertArrayEquals(
                        originalBytes.get(row.sequence()), store.frame(row.sequence()).bytes());
            var rpc =
                    store.rows().stream()
                            .filter(r -> r.label().equals("update_item"))
                            .findFirst()
                            .orElseThrow();
            var saved = store.frame(rpc.sequence());
            assertEquals("7", saved.context().salts().get(Direction.S2C));
            assertEquals(
                    "8",
                    new GateDecoder(catalog)
                            .decode(rpc.direction(), saved.bytes(), saved.context())
                            .arguments()
                            .get("count"));
        }
    }
}
