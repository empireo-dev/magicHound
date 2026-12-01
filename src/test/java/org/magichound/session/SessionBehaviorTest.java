package org.magichound.session;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.magichound.catalog.MessageCatalog;
import org.magichound.gate.*;
import org.magichound.input.*;

import java.nio.file.*;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.*;

class SessionBehaviorTest {
    @TempDir Path dir;

    @Test
    void groupSelectionWritesOnlyEffectiveTypeChanges() throws Exception {
        var catalog = new MessageCatalog();
        var db = dir.resolve("session.sqlite");
        try (var session =
                new CaptureSession(catalog, new SessionStore(db), new DashboardPreset())) {
            String group = "server_to_client::Gate::entity_rpc::entity_message::CardMember";
            var preset = DashboardPreset.parse(session.preset.json());
            preset.select(group, true, false);
            session.applyPreset(preset);
            int affected =
                    (int)
                            session.tags().stream()
                                    .filter(t -> DashboardPreset.includes(group, t))
                                    .count();
            assertTrue(affected > 1);
            session.applyPreset(preset);
            try (var query = DriverManager.getConnection("jdbc:sqlite:" + db);
                    var s = query.createStatement();
                    var r =
                            s.executeQuery(
                                    "SELECT count(*),count(distinct tag) FROM event WHERE"
                                            + " action='disable'")) {
                assertTrue(r.next());
                assertEquals(affected, r.getInt(1));
                assertEquals(affected, r.getInt(2));
            }
            session.recording(true);
            session.recording(false);
            assertEquals(List.of(0L), session.pauses());
        }
    }

    @Test
    void presetsKeepChildSwitchesWhenGroupsAreDisabled() {
        var preset = new DashboardPreset();
        String parent = "server_to_client::Gate";
        String child = parent + "::entity_rpc";
        preset.select(child, true, false);
        preset.select(parent, false, false);
        preset.select(parent, false, true);
        preset.select(parent, true, true);
        assertTrue(preset.tracked(child));
        assertFalse(preset.recorded(child));
        assertTrue(preset.recorded(parent + "::other"));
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
