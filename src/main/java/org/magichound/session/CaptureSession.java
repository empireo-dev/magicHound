package org.magichound.session;

import org.magichound.catalog.MessageCatalog;
import org.magichound.gate.*;
import org.magichound.input.*;

import java.io.*;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.*;

/** Owns one ordered research run. The caller serializes input chunks and operator actions. */
public final class CaptureSession implements AutoCloseable {
    private record Stream(String connection, Direction direction) {}

    public record Inspection(
            byte[] frame,
            DecodedMessage decoded,
            TrafficContext transport,
            SessionStore.PacketMetadata packet,
            TrafficContext latestTransport) {
        public Inspection(byte[] frame, DecodedMessage decoded) {
            this(frame, decoded, null, null, null);
        }
    }

    public record Update(List<MessageRow> added, List<Long> removed) {}

    private final SessionStore store;
    private final GateDecoder decoder;
    private final Set<String> tags = new TreeSet<>();
    private final Map<Stream, GateFrameReader> readers = new HashMap<>();
    private final Map<String, GateConnectionContext> contexts = new HashMap<>();
    private final Map<String, TrafficContext> trafficContexts = new HashMap<>();
    private final LiveHistory live =
            new LiveHistory(Math.min(2L << 30, Runtime.getRuntime().maxMemory() / 8));
    private long sequence;
    private boolean tracking = true;
    private boolean recording;
    public String notice = "";
    public DashboardPreset preset;

    public CaptureSession(MessageCatalog catalog, SessionStore store, DashboardPreset preset)
            throws SQLException {
        this.store = store;
        this.preset = preset;
        decoder = new GateDecoder(catalog);
        sequence = store.lastSequence();
        catalog.types().forEach(t -> tags.add(t.tag()));
        tags.addAll(List.of("TCP::Unknowns", "UDP::Unknowns", "Gate::Transport"));
        for (var d : Direction.values()) {
            tags.add(d.catalogName + "::Gate::Unknowns");
            tags.add(d.catalogName + "::Gate::Failed");
        }
    }

    public Set<String> tags() {
        return Collections.unmodifiableSet(tags);
    }

    public String recordingId() {
        return store.recordingId;
    }

    public GateConnectionContext context(String connection) {
        return contexts.getOrDefault(connection, GateConnectionContext.empty());
    }

    public List<MessageRow> recordedRows() throws SQLException {
        return store.rows();
    }

    public boolean tracking() {
        return tracking;
    }

    public boolean recording() {
        return recording;
    }

    public long size() throws IOException {
        return store.size();
    }

    public void recording(boolean on) throws SQLException {
        if (on == recording) return;
        store.event(sequence, on ? "record" : "pause", null);
        recording = on;
        if (on) tracking = true;
    }

    public void tracking(boolean on) throws SQLException {
        if (!on) recording(false);
        tracking = on;
    }

    public void applyPreset(DashboardPreset next) throws SQLException {
        var previous = preset;
        var changes = new LinkedHashMap<String, Boolean>();
        for (var tag : tags) {
            if (previous.recorded(tag) != next.recorded(tag)) changes.put(tag, next.recorded(tag));
        }
        store.selectionEvents(sequence, changes);
        preset = next;
    }

    public void save(Path file) throws IOException {
        store.save(file, preset);
    }

    public Update accept(InputChunk chunk) throws IOException, SQLException {
        var stream = new Stream(chunk.connection(), chunk.direction());
        var reader = readers.computeIfAbsent(stream, unused -> new GateFrameReader());
        var added = new ArrayList<MessageRow>();
        var removed = new ArrayList<Long>();
        reader.accept(
                chunk.bytes(),
                frame -> {
                    var context =
                            contexts.getOrDefault(
                                    chunk.connection(), GateConnectionContext.empty());
                    var detail =
                            decoder.decode(
                                    chunk.direction(),
                                    frame,
                                    context,
                                    tag -> tracking && preset.tracked(tag));
                    contexts.put(chunk.connection(), detail.nextContext());
                    String tag = detail.tag(chunk.direction());
                    sequence++;
                    if (!tracking || !preset.tracked(tag)) return;
                    boolean write = recording && preset.recorded(tag);
                    var row =
                            new MessageRow(
                                    sequence,
                                    chunk.time(),
                                    chunk.connection(),
                                    chunk.direction(),
                                    detail.type() == null ? null : detail.type().id(),
                                    tag,
                                    detail.label(),
                                    detail.summary(),
                                    write,
                                    false);
                    if (write) {
                        try {
                            store.append(
                                    row,
                                    new SessionStore.SavedFrame(
                                            frame,
                                            context,
                                            trafficContexts.get(chunk.connection()),
                                            null));
                        } catch (SQLException ex) {
                            if (ex.getErrorCode() != 13) throw ex;
                            recording = false;
                            notice = "Recording stopped at the database size limit";
                            write = false;
                            row =
                                    new MessageRow(
                                            sequence,
                                            chunk.time(),
                                            chunk.connection(),
                                            chunk.direction(),
                                            detail.type() == null ? null : detail.type().id(),
                                            tag,
                                            detail.label(),
                                            detail.summary(),
                                            false,
                                            false);
                        }
                    }
                    if (!write) {
                        removed.addAll(
                                live.add(
                                        sequence,
                                        new SessionStore.SavedFrame(
                                                frame,
                                                context,
                                                trafficContexts.get(chunk.connection()),
                                                null),
                                        detail));
                    }
                    added.add(row);
                });
        return new Update(added, removed);
    }

    public void connection(TrafficContext context) throws SQLException {
        var previous = trafficContexts.put(context.connection(), context);
        if (!context.equals(previous)) {
            try {
                store.updateConnection(context);
            } catch (SQLException ex) {
                if (ex.getErrorCode() != 13) throw ex;
                recording = false;
                notice = "Recording stopped at the database size limit";
            }
        }
    }

    public Update accept(RawTraffic traffic) throws SQLException {
        connection(traffic.context());
        sequence++;
        String tag = traffic.tag();
        if (!tracking || !preset.tracked(tag)) return new Update(List.of(), List.of());
        boolean write = recording && preset.recorded(tag);
        var saved =
                new SessionStore.SavedFrame(
                        traffic.bytes(),
                        context(traffic.context().connection()),
                        traffic.context(),
                        new SessionStore.PacketMetadata(
                                traffic.sequence(),
                                traffic.acknowledgement(),
                                traffic.flags(),
                                traffic.networkInterface(),
                                traffic.expectedLength()));
        var row = rawRow(traffic, tag, write);
        if (write) {
            try {
                store.append(row, saved);
            } catch (SQLException ex) {
                if (ex.getErrorCode() != 13) throw ex;
                recording = false;
                notice = "Recording stopped at the database size limit";
                write = false;
                row = rawRow(traffic, tag, false);
            }
        }
        return new Update(List.of(row), write ? List.of() : live.add(sequence, saved, null));
    }

    private MessageRow rawRow(RawTraffic traffic, String tag, boolean write) {
        return new MessageRow(
                sequence,
                traffic.time(),
                traffic.context().connection(),
                traffic.direction(),
                null,
                tag,
                traffic.label(),
                traffic.summary(),
                write,
                false);
    }

    public void finishInput() throws EOFException {
        try {
            for (var reader : readers.values()) reader.finish();
        } finally {
            readers.clear();
            contexts.clear();
        }
    }

    /** Live protocol state belongs to the monitored connections, not the opened recording. */
    public void inheritInput(CaptureSession previous) {
        readers.putAll(previous.readers);
        contexts.putAll(previous.contexts);
        trafficContexts.putAll(previous.trafficContexts);
    }

    public Inspection inspect(MessageRow row) throws SQLException {
        var cached = row.recorded() ? null : live.get(row.sequence());
        var frame =
                row.recorded()
                        ? store.frame(row.sequence())
                        : cached == null ? null : cached.frame();
        if (frame == null) throw new SQLException("Live frame has expired");
        var latest =
                row.recorded()
                        ? store.latestConnection(row.connection())
                        : trafficContexts.get(row.connection());
        if (frame.packet() != null)
            return new Inspection(frame.bytes(), null, frame.transport(), frame.packet(), latest);
        var result =
                cached != null && cached.detail() != null
                        ? cached.detail()
                        : decoder.decode(row.direction(), frame.bytes(), frame.context());
        var refreshed = row.interpreted(result);
        if (row.recorded() && !refreshed.equals(row)) store.refresh(refreshed);
        return new Inspection(frame.bytes(), result, frame.transport(), null, latest);
    }

    public void pin(long sequence) {
        live.pin(sequence);
    }

    public List<Long> release(long sequence) {
        return live.release(sequence);
    }

    public List<Long> pauses() throws SQLException {
        return store.pauses();
    }

    public void close() throws SQLException {
        store.close();
    }
}
