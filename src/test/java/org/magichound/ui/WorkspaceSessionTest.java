package org.magichound.ui;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.magichound.catalog.MessageCatalog;
import org.magichound.gate.*;
import org.magichound.input.*;
import org.magichound.session.*;

import java.nio.file.*;
import java.time.Instant;
import java.util.*;

class WorkspaceSessionTest {
    @TempDir Path dir;
    static MessageCatalog catalog;

    @BeforeAll
    static void setup() throws Exception {
        catalog = new MessageCatalog();
    }

    static RawTraffic packet(int value) {
        return new RawTraffic(
                new TrafficContext(
                        "udp",
                        "UDP",
                        "192.0.2.1:1",
                        "192.0.2.2:2",
                        7,
                        "game.exe",
                        "Unknown",
                        null,
                        null),
                Direction.S2C,
                Instant.EPOCH.plusMillis(value),
                new byte[] {(byte) value},
                0,
                0,
                0,
                "test");
    }

    static long count(Path file) throws Exception {
        try (var store = SessionStore.openWritable(file).store()) {
            return store.recordCount();
        }
    }

    @Test
    void noImplicitSessionAndBufferBecomesContinuouslySavedFile() throws Exception {
        Path preferences = dir.resolve("prefs"), file = dir.resolve("capture.mhs");
        try (var w = new Workspace(preferences, catalog)) {
            assertNull(w.destination);
            assertFalse(w.run.hasSessionFile());
            assertThrows(IllegalStateException.class, () -> w.run.recording(true));
            w.run.preset.select("UDP", false);
            w.run.tracking(false);
            assertTrue(w.run.accept(packet(1)).added().isEmpty());
            assertEquals(1, w.run.bufferedCount());
            assertEquals(0, w.run.recordedCount());
            try (var files = Files.list(preferences)) {
                assertTrue(files.noneMatch(p -> p.toString().endsWith(".sqlite")));
            }
            w.create(file, true);
            assertTrue(SessionStore.nativeFile(file));
            assertEquals(1, count(file));
            assertFalse(w.run.recording());
            assertArrayEquals(
                    new byte[] {1}, w.run.inspect(w.run.recordedRows().getFirst()).frame());
            w.run.recording(true);
            w.run.accept(packet(2));
            assertEquals(2, count(file), "Visible in an independent reader without Save or Close");
            w.closeSession();
            assertNull(w.destination);
            assertFalse(w.run.recording());
            w.run.accept(packet(3));
            assertEquals(1, w.run.bufferedCount());
            assertEquals(2, count(file));
        }
        try (var w = new Workspace(preferences, catalog)) {
            assertNull(w.destination);
            assertEquals(0, w.run.bufferedCount());
            assertEquals(List.of(file.toAbsolutePath().normalize()), w.recents);
        }
    }

    @Test
    void discardBufferNewSessionAndSaveAsBranchAreIndependent() throws Exception {
        try (var w = new Workspace(dir.resolve("prefs"), catalog)) {
            w.run.accept(packet(1));
            Path original = dir.resolve("original.mhs"), branch = dir.resolve("branch.mhs");
            w.create(original, false);
            assertEquals(0, count(original));
            w.run.recording(true);
            w.run.accept(packet(2));
            w.save(branch);
            assertTrue(w.run.recording());
            w.run.accept(packet(3));
            assertEquals(1, count(original));
            assertEquals(2, count(branch));
            assertEquals(branch.toAbsolutePath().normalize(), w.destination);
            w.run.preset.panelHeights.put("UDP", 231.5);
            w.persist();
            assertEquals(231.5, SessionStore.preset(branch).panelHeights.get("UDP"));
            w.replace(original);
            assertFalse(w.run.recording());
            assertFalse(w.run.tracking());
            assertEquals(1, w.run.recordedCount());
            w.replace(branch);
            assertEquals(2, w.run.recordedCount());
            assertEquals(231.5, w.run.preset.panelHeights.get("UDP"));
        }
    }

    @Test
    void recentFilesAreUniqueBoundedAndFailedOpenKeepsCurrentSession() throws Exception {
        Path preferences = dir.resolve("prefs");
        Path last = null;
        try (var w = new Workspace(preferences, catalog)) {
            for (int i = 0; i < 12; i++) {
                last = dir.resolve("run" + i + ".mhs");
                w.create(last, false);
            }
            assertEquals(10, w.recents.size());
            assertEquals(last.toAbsolutePath().normalize(), w.recents.getFirst());
            Path prior = dir.resolve("run5.mhs");
            w.replace(prior);
            w.replace(last);
            w.replace(prior);
            assertEquals(10, w.recents.size());
            assertEquals(prior.toAbsolutePath().normalize(), w.recents.getFirst());
            var snapshot = List.copyOf(w.recents);
            var current = w.run;
            var invalid = dir.resolve("broken.mhs");
            Files.writeString(invalid, "broken");
            assertThrows(Exception.class, () -> w.replace(invalid));
            assertSame(current, w.run);
            assertEquals(snapshot, w.recents);
            assertThrows(Exception.class, () -> w.create(prior, false));
            assertSame(current, w.run);
        }
        try (var w = new Workspace(preferences, catalog)) {
            assertEquals(10, w.recents.size());
            assertNull(w.destination);
        }
    }

    @Test
    void memoryBufferEvictsOldTrafficWithoutCreatingFiles() throws Exception {
        try (var store = SessionStore.memory(128 * 1024);
                var run = new CaptureSession(catalog, store, new DashboardPreset())) {
            for (int i = 0; i < 80; i++) {
                var raw = packet(i);
                run.accept(
                        new RawTraffic(
                                raw.context(),
                                raw.direction(),
                                raw.time(),
                                new byte[16384],
                                0,
                                0,
                                0,
                                "test"));
            }
            assertTrue(run.bufferedCount() < 80);
            assertTrue(run.bufferedCount() > 0);
            assertTrue(run.notice.contains("oldest"));
            Path file = dir.resolve("bounded.mhs");
            run.save(file);
            assertEquals(run.bufferedCount(), count(file));
            assertTrue(run.recordedRows().getFirst().sequence() > 1);
        }
    }
}
