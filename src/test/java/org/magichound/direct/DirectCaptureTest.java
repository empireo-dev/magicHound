package org.magichound.direct;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.magichound.catalog.MessageCatalog;
import org.magichound.gate.*;
import org.magichound.session.*;

import java.nio.file.*;
import java.util.*;

class DirectCaptureTest {
    @TempDir Path temp;

    @Test
    void hiddenPausedLiveRecordingKeepsPacketsAndLateKeyFrames() throws Exception {
        Path source = Path.of("../../mhsessions/Gate 2026-12-03T22-10-12.mhs");
        Assumptions.assumeTrue(Files.exists(source), "Private capture optional");
        var catalog = new MessageCatalog();
        var opened = SessionStore.open(source, temp.resolve("source.sqlite"));
        var preset = new DashboardPreset();
        preset.select("", false);
        try (var original = opened.store();
                var session =
                        new CaptureSession(
                                catalog, new SessionStore(temp.resolve("live.sqlite")), preset)) {
            session.tracking(false);
            session.recording(true);
            int packets = 0;
            var keys = new LinkedHashMap<String, org.magichound.input.TrafficContext>();
            for (var row : original.rows())
                if (row.connection().equals("udp-c0da3941-77")
                        || row.connection().equals("udp-c0da3941-105")) {
                    var saved = original.frame(row.sequence());
                    if (saved.packet() == null) continue;
                    keys.put(row.connection(), original.latestConnection(row.connection()));
                    var p = saved.packet();
                    var raw =
                            new org.magichound.input.RawTraffic(
                                    saved.transport().direct(List.of()),
                                    row.direction(),
                                    row.time(),
                                    saved.bytes(),
                                    p.sequence(),
                                    p.acknowledgement(),
                                    p.flags(),
                                    p.networkInterface());
                    assertTrue(session.accept(raw).added().isEmpty());
                    packets++;
                }
            assertEquals(521, packets);
            assertEquals(527, session.recordedCount());
            for (var key : keys.values()) assertTrue(session.connection(key).added().isEmpty());
            assertEquals(655, session.recordedCount());
            for (var row : session.recordedRows()) {
                var inspected = session.inspect(row);
                if (inspected.direct() != null) assertNull(inspected.decoded().failure());
            }
        }
    }

    @Test
    void savedCaptureMatchesIndependentReferenceAndReplayIsIdempotent() throws Exception {
        Path source = Path.of("../../mhsessions/Gate 2026-12-03T22-10-12.mhs");
        Assumptions.assumeTrue(Files.exists(source), "Private capture optional");
        var catalog = new MessageCatalog();
        var opened = SessionStore.open(source, temp.resolve("capture.sqlite"));
        try (var store = opened.store()) {
            long original = store.recordCount();
            store.reprocess(catalog);
            var direct = new ArrayList<MessageRow>();
            for (var r : store.rows()) if (store.isDirect(r.sequence())) direct.add(r);
            assertEquals(134, direct.size(), () -> status(store));
            assertEquals(original + 134, store.recordCount());
            int encrypted = 0;
            var names = new HashMap<String, Integer>();
            var decoder = new DirectRpc(catalog);
            for (var r : direct) {
                var f = store.frame(r.sequence());
                if (f.direct().encrypted()) encrypted++;
                var result = decoder.decode(r.direction(), f.bytes(), f.context(), f.direct());
                assertNull(result.failure());
                names.merge(result.method(), 1, Integer::sum);
                var reference =
                        Path.of(
                                "../network-research/native-direct/keyed-decoded-"
                                        + (r.connection().endsWith("105") ? "105" : "77")
                                        + "-01",
                                r.direction()
                                        + "-"
                                        + String.format("%04d", f.direct().index())
                                        + ".msgpack");
                if (Files.exists(reference))
                    assertArrayEquals(
                            Files.readAllBytes(reference),
                            Arrays.copyOfRange(f.bytes(), 4, f.bytes().length));
                assertFalse(f.direct().evidence().records().isEmpty());
            }
            assertEquals(128, encrypted);
            assertEquals(84, names.get("send_to_space_directly"));
            assertEquals(37, names.get("send_to_space_scene_directly"));
            store.reprocess(catalog);
            assertEquals(original + 134, store.recordCount());
        }
    }

    private String status(SessionStore store) {
        try {
            return store.directStatus("udp-c0da3941-77")
                    + " / "
                    + store.directStatus("udp-c0da3941-105");
        } catch (Exception ex) {
            return ex.toString();
        }
    }
}
