package org.magichound;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.magichound.catalog.MessageCatalog;
import org.magichound.gate.*;
import org.magichound.input.*;
import org.magichound.session.*;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.sql.*;
import java.time.Instant;
import java.util.*;

class GateWorkflowTest {
    static MessageCatalog catalog;
    static List<InputChunk> sample;
    @TempDir Path dir;

    @BeforeAll
    static void fixtures() throws Exception {
        catalog = new MessageCatalog();
        sample = SyntheticRun.create(catalog, "fixture", Instant.EPOCH);
    }

    @Test
    void allFramesSurviveViewFilteringAndRandomAccess() throws Exception {
        var preset = new DashboardPreset();
        preset.select("server_to_client::Gate::entity_lifecycle", false);
        var bundle = dir.resolve("selective.mhs");
        var rows = new ArrayList<MessageRow>();
        var originals = new HashMap<Long, byte[]>();
        try (var session =
                new CaptureSession(catalog, new SessionStore(dir.resolve("live.sqlite")), preset)) {
            session.recording(true);
            for (var chunk : sample) rows.addAll(session.accept(chunk).added());
            session.finishInput();
            assertTrue(rows.stream().anyMatch(r -> r.direction() == Direction.C2S));
            assertFalse(rows.stream().anyMatch(r -> r.label().equals("create_entity")));
            for (var row : session.recordedRows())
                originals.put(row.sequence(), session.inspect(row).frame());
            session.save(bundle);
        }
        var opened = SessionStore.open(bundle, dir.resolve("reopened.sqlite"));
        try (var session = new CaptureSession(catalog, opened.store(), opened.preset())) {
            var saved = session.recordedRows();
            assertEquals(
                    rows.stream().map(MessageRow::sequence).toList(),
                    saved.stream()
                            .filter(session.preset::tracked)
                            .map(MessageRow::sequence)
                            .toList());
            for (var row : saved) {
                assertTrue(row.archived());
                assertArrayEquals(originals.get(row.sequence()), session.inspect(row).frame());
            }
            var row =
                    saved.stream()
                            .filter(r -> r.label().equals("update_item"))
                            .findFirst()
                            .orElseThrow();
            var d = session.inspect(row).decoded();
            assertEquals("Known", d.classification());
            assertEquals(Map.of("item_id", "42", "count", "8"), d.arguments());
            assertTrue(d.target().startsWith("ClientAvatar"));
            assertTrue(d.selector().startsWith("#"));
            assertTrue(saved.stream().anyMatch(r -> r.label().contains("unmapped_walk_sample")));
            assertEquals(false, opened.preset().tracked("Gate::entity_lifecycle"));
        }
    }

    @Test
    void pausingTrackingKeepsRecordingAndRouting() throws Exception {
        try (var s =
                new CaptureSession(
                        catalog,
                        new SessionStore(dir.resolve("pause.sqlite")),
                        new DashboardPreset())) {
            s.recording(true);
            s.tracking(false);
            int cut = sample.size() - 8;
            for (var chunk : sample.subList(0, cut)) assertTrue(s.accept(chunk).added().isEmpty());
            s.tracking(true);
            assertTrue(s.recording());
            var live = new ArrayList<MessageRow>();
            for (var chunk : sample.subList(cut, sample.size()))
                live.addAll(s.accept(chunk).added());
            assertEquals(19, s.recordedRows().size());
            assertTrue(live.stream().anyMatch(r -> r.label().equals("update_item")));
        }
    }

    @Test
    void corruptBundlesPreserveTheOriginalAndCleanUpPartialWorkingFiles() throws Exception {
        var bad = dir.resolve("bad.mhs");
        Files.writeString(bad, "incomplete");
        var working = dir.resolve("new.sqlite");
        assertThrows(IOException.class, () -> SessionStore.open(bad, working));
        assertFalse(Files.exists(working));
        assertEquals("incomplete", Files.readString(bad));
    }

    @Test
    void partialAndCoalescedFramesAreDeliveredOnce() throws Exception {
        var bytes =
                ByteBuffer.allocate(13)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .putInt(2)
                        .putShort((short) 0)
                        .putInt(3)
                        .putShort((short) 101)
                        .put((byte) 1)
                        .array();
        for (int split = 0; split <= bytes.length; split++) {
            var reader = new GateFrameReader();
            var frames = new ArrayList<byte[]>();
            reader.accept(Arrays.copyOfRange(bytes, 0, split), frames::add);
            reader.accept(Arrays.copyOfRange(bytes, split, bytes.length), frames::add);
            reader.finish();
            assertArrayEquals(Arrays.copyOfRange(bytes, 0, 6), frames.get(0));
            assertArrayEquals(Arrays.copyOfRange(bytes, 6, 13), frames.get(1));
            assertEquals(2, frames.size());
        }
        var reader = new GateFrameReader();
        reader.accept(new byte[] {8, 0}, x -> fail());
        assertThrows(EOFException.class, reader::finish);
        assertThrows(
                IOException.class,
                () -> new GateFrameReader().accept(new byte[] {-1, -1, -1, -1}, x -> fail()));
    }

    @Test
    void streamedInputRetainsDirectionAndRejectsTruncation() throws Exception {
        String line = ReadableStream.line(sample.getFirst());
        var parsed = new ArrayList<InputChunk>();
        ReadableStream.read(new ByteArrayInputStream(line.getBytes()), parsed::add);
        assertEquals(sample.getFirst().direction(), parsed.getFirst().direction());
        assertArrayEquals(sample.getFirst().bytes(), parsed.getFirst().bytes());
        assertThrows(
                IOException.class,
                () -> ReadableStream.read(new ByteArrayInputStream("{".getBytes()), parsed::add));
    }

    @Test
    void malformedKnownFrameKeepsEarlierStages() {
        byte[] malformed = {3, 0, 0, 0, 5, 0, -1};
        var d =
                new GateDecoder(catalog)
                        .decode(Direction.S2C, malformed, GateConnectionContext.empty());
        assertEquals("Failed", d.classification());
        assertEquals("entity_message", d.operation());
        assertNotNull(d.failure());
    }

    @Test
    void fullCatalogAndKnownSetupAndBothRpcDirectionsAreAvailable() throws Exception {
        assertTrue(catalog.types().size() >= 5017);
        assertNotEquals(
                catalog.operation(Direction.C2S, 3).body(),
                catalog.operation(Direction.S2C, 3).body());
        try (var s =
                new CaptureSession(
                        catalog,
                        new SessionStore(dir.resolve("full.sqlite")),
                        new DashboardPreset())) {
            s.recording(true);
            for (var chunk : sample) s.accept(chunk);
            var rows = s.recordedRows();
            assertEquals(sample.size() / 2, rows.size());
            assertTrue(
                    rows.stream()
                            .anyMatch(
                                    r ->
                                            r.label().equals("connect_reply")
                                                    && r.summary().contains("CONNECTED")));
            assertTrue(
                    rows.stream().anyMatch(r -> r.tag().endsWith("::CardMember::send_all_card")));
            assertTrue(rows.stream().anyMatch(r -> r.tag().endsWith("::CardMember::get_all_card")));
            for (var row : rows) assertNull(s.inspect(row).decoded().failure(), row.label());
        }
    }
}
