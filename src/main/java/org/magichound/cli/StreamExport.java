package org.magichound.cli;

import com.google.gson.*;

import org.magichound.gate.Direction;
import org.magichound.session.SessionStore;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Offline transport reconstruction. Never fabricates bytes across gaps or message boundaries. */
final class StreamExport {
    private record Segment(SessionStore.RecordInfo info, long start, long declaredEnd) {}

    private StreamExport() {}

    static JsonObject write(
            SessionStore store,
            String connection,
            Direction direction,
            Path output,
            String recordingId)
            throws Exception {
        var rows = new ArrayList<SessionStore.RecordInfo>();
        store.scan(
                i -> {
                    if (i.packet() != null
                            && i.row().connection().equals(connection)
                            && i.row().direction() == direction) rows.add(i);
                });
        if (rows.isEmpty())
            throw new IllegalArgumentException(
                    "No recorded transport data for connection/direction; readable Gate frames"
                            + " cannot reconstruct wire bytes");
        String protocol = AgentCli.kind(rows.getFirst(), store);
        for (var r : rows)
            if (!protocol.equals(AgentCli.kind(r, store)))
                throw new IOException("Mixed transport protocols in connection");
        Path directory = output.toAbsolutePath();
        Files.createDirectory(directory);
        try {
            var manifest =
                    AgentCli.obj(
                            "schema_version",
                            1,
                            "recording_id",
                            recordingId,
                            "connection",
                            connection,
                            "direction",
                            direction,
                            "transport",
                            protocol,
                            "record_count",
                            rows.size(),
                            "note",
                            "Retained transport payloads only. No application message boundaries"
                                    + " inferred.");
            if (protocol.equals("udp")) {
                var datagrams = new JsonArray();
                for (var r : rows) {
                    String name = "datagram-" + r.row().sequence() + ".bin";
                    byte[] data = store.frame(r.row().sequence()).bytes();
                    Files.write(directory.resolve(name), data, StandardOpenOption.CREATE_NEW);
                    datagrams.add(
                            AgentCli.obj(
                                    "sequence",
                                    r.row().sequence(),
                                    "time",
                                    r.row().time(),
                                    "file",
                                    name,
                                    "bytes",
                                    data.length,
                                    "expected_bytes",
                                    r.packet().expectedLength(),
                                    "transport_context_id",
                                    r.transportContextId(),
                                    "interface",
                                    r.packet().networkInterface()));
                }
                manifest.add("datagrams", datagrams);
            } else if (protocol.equals("tcp")) tcp(store, rows, directory, manifest);
            else throw new IllegalArgumentException("Unsupported transport " + protocol);
            Files.writeString(
                    directory.resolve("manifest.json"),
                    new GsonBuilder()
                            .serializeNulls()
                            .setPrettyPrinting()
                            .create()
                            .toJson(manifest),
                    StandardOpenOption.CREATE_NEW);
            return AgentCli.obj(
                    "directory",
                    directory.toString(),
                    "manifest",
                    directory.resolve("manifest.json").toString(),
                    "transport",
                    protocol,
                    "records",
                    rows.size(),
                    "complete",
                    manifest.get("complete"),
                    "chunks",
                    manifest.get("chunk_count"));
        } catch (Exception ex) {
            // Only this new directory and files created by this export are touched.
            try (var files = Files.list(directory)) {
                for (var path : files.toList()) Files.delete(path);
            }
            Files.delete(directory);
            throw ex;
        }
    }

    private static void tcp(
            SessionStore store,
            List<SessionStore.RecordInfo> rows,
            Path directory,
            JsonObject manifest)
            throws Exception {
        var segments = new ArrayList<Segment>();
        long reference = 0;
        boolean started = false, syn = false, fin = false;
        Long synStart = null, finEnd = null;
        long tail = Long.MIN_VALUE;
        int partial = 0;
        for (var r : rows) {
            var p = r.packet();
            long wire = p.sequence() & 0xffffffffL;
            long seq = started ? reference + (int) (wire - reference) : wire;
            started = true;
            long start = seq + ((p.flags() & 2) != 0 ? 1 : 0);
            long length =
                    p.expectedLength() == null
                            ? r.byteLength()
                            : Math.max(r.byteLength(), p.expectedLength());
            long end = start + length;
            if ((p.flags() & 2) != 0) {
                syn = true;
                if (synStart == null) synStart = start;
                else if (synStart != start)
                    throw new IOException(
                            "Multiple TCP sequence epochs in connection; cannot safely merge");
            }
            if ((p.flags() & 1) != 0) {
                fin = true;
                finEnd = end;
            }
            if (p.expectedLength() != null && p.expectedLength() != r.byteLength()) partial++;
            if (r.byteLength() > 0 || length > 0) {
                segments.add(new Segment(r, start, end));
                tail = Math.max(tail, end);
            }
            reference = Math.max(reference, end);
        }
        segments.sort(
                Comparator.comparingLong(Segment::start)
                        .thenComparingLong(s -> s.info().row().sequence()));
        long base =
                synStart != null
                        ? synStart
                        : segments.isEmpty() ? reference : segments.getFirst().start();
        if (!segments.isEmpty() && segments.getFirst().start() < base)
            throw new IOException(
                    "Payload precedes captured SYN; cannot safely merge sequence epochs");
        if (finEnd != null) tail = Math.max(tail, finEnd);
        var chunks = new JsonArray();
        var gaps = new JsonArray();
        var conflicts = new JsonArray();
        var sources = new JsonArray();
        var controls = new JsonArray();
        for (var r : rows)
            if (r.byteLength() == 0)
                controls.add(
                        AgentCli.obj(
                                "sequence",
                                r.row().sequence(),
                                "time",
                                r.row().time(),
                                "packet",
                                r.packet(),
                                "transport_context_id",
                                r.transportContextId()));
        RandomAccessFile file = null;
        long chunkStart = base, cursor = base, emitted = 0, repeated = 0;
        int chunkNumber = 0;
        JsonObject chunk = null;
        try {
            for (var s : segments) {
                byte[] bytes = store.frame(s.info().row().sequence()).bytes();
                var source =
                        AgentCli.obj(
                                "sequence",
                                s.info().row().sequence(),
                                "time",
                                s.info().row().time(),
                                "offset",
                                s.start() - base,
                                "captured_bytes",
                                bytes.length,
                                "expected_bytes",
                                s.info().packet().expectedLength(),
                                "transport_context_id",
                                s.info().transportContextId(),
                                "interface",
                                s.info().packet().networkInterface(),
                                "packet",
                                s.info().packet());
                sources.add(source);
                if (bytes.length == 0) continue;
                if (s.start() > cursor) {
                    if (file != null) {
                        file.close();
                        file = null;
                    }
                    gaps.add(AgentCli.obj("offset", cursor - base, "length", s.start() - cursor));
                    cursor = s.start();
                }
                if (file == null) {
                    chunkStart = cursor;
                    String name = String.format(Locale.ROOT, "chunk-%04d.bin", ++chunkNumber);
                    file = new RandomAccessFile(directory.resolve(name).toFile(), "rw");
                    chunk = AgentCli.obj("file", name, "offset", chunkStart - base, "length", 0);
                    chunks.add(chunk);
                }
                int overlap = (int) Math.min(bytes.length, Math.max(0, cursor - s.start()));
                if (overlap > 0) {
                    byte[] existing = new byte[overlap];
                    file.seek(s.start() - chunkStart);
                    file.readFully(existing);
                    repeated += overlap;
                    int first = -1, last = -1;
                    for (int i = 0; i < overlap; i++)
                        if (existing[i] != bytes[i]) {
                            if (first < 0) first = i;
                            last = i;
                        }
                    if (first >= 0)
                        conflicts.add(
                                AgentCli.obj(
                                        "sequence",
                                        s.info().row().sequence(),
                                        "offset",
                                        s.start() - base + first,
                                        "length",
                                        last - first + 1,
                                        "policy",
                                        "first segment in sequence order retained; equal starts use"
                                                + " earliest recording sequence"));
                }
                source.addProperty("file", chunk.get("file").getAsString());
                source.addProperty("file_offset", s.start() - chunkStart);
                source.addProperty("overlap_bytes", overlap);
                if (overlap < bytes.length) {
                    file.seek(cursor - chunkStart);
                    file.write(bytes, overlap, bytes.length - overlap);
                    cursor += bytes.length - overlap;
                    emitted += bytes.length - overlap;
                    chunk.addProperty("length", cursor - chunkStart);
                }
            }
        } finally {
            if (file != null) file.close();
        }
        if (tail > cursor) gaps.add(AgentCli.obj("offset", cursor - base, "length", tail - cursor));
        manifest.addProperty("sequence_origin", base & 0xffffffffL);
        manifest.addProperty("captured_syn", syn);
        manifest.addProperty("captured_fin", fin);
        manifest.addProperty(
                "complete", syn && fin && gaps.isEmpty() && conflicts.isEmpty() && partial == 0);
        manifest.addProperty("unique_bytes", emitted);
        manifest.addProperty("overlap_bytes", repeated);
        manifest.addProperty("partial_records", partial);
        manifest.addProperty("chunk_count", chunks.size());
        manifest.add("chunks", chunks);
        manifest.add("gaps", gaps);
        manifest.add("conflicts", conflicts);
        manifest.add("source_records", sources);
        manifest.add("control_records", controls);
        manifest.addProperty(
                "completeness_note",
                "Complete means a captured SYN/FIN-delimited direction with no detectable gaps,"
                    + " conflicting overlaps or partial payloads; TCP application framing is still"
                    + " unknown.");
    }
}
