package org.magichound.session;

import org.magichound.catalog.MessageCatalog;
import org.magichound.direct.*;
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
            TrafficContext latestTransport,
            MmoContext mmo,
            DirectMetadata direct,
            String directStatus,
            List<SessionStore.SourcePacket> sourcePackets,
            List<SessionStore.TransportPacket> transportPackets) {
        public Inspection(
                byte[] frame,
                DecodedMessage decoded,
                TrafficContext transport,
                SessionStore.PacketMetadata packet,
                TrafficContext latestTransport,
                MmoContext mmo,
                DirectMetadata direct,
                String directStatus,
                List<SessionStore.SourcePacket> sourcePackets) {
            this(
                    frame,
                    decoded,
                    transport,
                    packet,
                    latestTransport,
                    mmo,
                    direct,
                    directStatus,
                    sourcePackets,
                    List.of());
        }

        public Inspection(
                byte[] frame,
                DecodedMessage decoded,
                TrafficContext transport,
                SessionStore.PacketMetadata packet,
                TrafficContext latestTransport,
                MmoContext mmo,
                DirectMetadata direct,
                String directStatus) {
            this(
                    frame,
                    decoded,
                    transport,
                    packet,
                    latestTransport,
                    mmo,
                    direct,
                    directStatus,
                    List.of());
        }

        public Inspection(
                byte[] frame,
                DecodedMessage decoded,
                TrafficContext transport,
                SessionStore.PacketMetadata packet,
                TrafficContext latestTransport,
                MmoContext mmo) {
            this(frame, decoded, transport, packet, latestTransport, mmo, null, null);
        }

        public Inspection(
                byte[] frame,
                DecodedMessage decoded,
                TrafficContext transport,
                SessionStore.PacketMetadata packet,
                TrafficContext latestTransport) {
            this(
                    frame,
                    decoded,
                    transport,
                    packet,
                    latestTransport,
                    decoded == null ? null : decoded.nextContext().mmo());
        }

        public Inspection(byte[] frame, DecodedMessage decoded) {
            this(frame, decoded, null, null, null);
        }
    }

    public record Update(List<MessageRow> added, List<Long> removed) {}

    private SessionStore store;
    private final GateDecoder decoder;
    private final DirectRpc directDecoder;
    private DirectLinks directLinks = new DirectLinks();
    private GateEvidence gateEvidence = new GateEvidence();
    private final Set<String> tags = new TreeSet<>();
    private final Map<Stream, GateFrameReader> readers = new HashMap<>();
    private final Map<String, GateConnectionContext> contexts = new HashMap<>();
    private final Map<String, TrafficContext> trafficContexts = new HashMap<>();
    private final Set<Long> assembledSources = new HashSet<>();

    private record RawIdentity(java.time.Instant time, String connection, Direction direction) {}

    private final Map<Long, RawIdentity> livePackets = new HashMap<>();
    private final Map<Long, TransportEvidence> liveTransport = new HashMap<>();
    private MmoContext mmo;
    private final LiveHistory live =
            new LiveHistory(Math.min(2L << 30, Runtime.getRuntime().maxMemory() / 8));
    private long sequence;
    private long recordedCount;
    private boolean tracking = true;
    private boolean recording;
    public String notice = "";
    public DashboardPreset preset;

    public CaptureSession(MessageCatalog catalog, SessionStore store, DashboardPreset preset)
            throws SQLException {
        this.store = store;
        this.preset = preset;
        decoder = new GateDecoder(catalog);
        directDecoder = new DirectRpc(catalog);
        sequence = store.lastSequence();
        recordedCount = store.recordCount();
        assembledSources.addAll(store.assembledSources());
        catalog.types().forEach(t -> tags.add(t.tag()));
        tags.addAll(List.of("TCP::Unknowns", "UDP::Unknowns", "Gate::Transport", "MMO::Transport"));
        tags.addAll(List.of("Direct::Transport", "Direct::Unknowns", "Direct::Failed"));
        tags.addAll(List.of("MMO::Unknown", "MMO::Ambiguous", "MMO::Failed"));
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
        var context = contexts.getOrDefault(connection, GateConnectionContext.empty());
        return mmo == null ? context : context.mmo(mmo);
    }

    public MmoContext mmoContext() {
        return mmo;
    }

    public List<MessageRow> recordedRows() throws SQLException {
        return store.rows().stream().filter(this::logVisible).toList();
    }

    public boolean logVisible(MessageRow row) {
        return !assembledSources.contains(row.sequence());
    }

    public boolean tracking() {
        return tracking;
    }

    public boolean recording() {
        return recording;
    }

    public long recordedCount() {
        return store.inMemory() ? 0 : recordedCount;
    }

    public long bufferedCount() {
        return store.inMemory() ? recordedCount : 0;
    }

    public boolean hasSessionFile() {
        return !store.inMemory();
    }

    private boolean retaining() {
        return recording || store.inMemory();
    }

    public void persistPreset() throws SQLException {
        store.updatePreset(preset);
    }

    /** Switch a consistent copy to its named file without resetting live decoder state. */
    public void attach(SessionStore next) throws SQLException {
        long count;
        try {
            count = next.recordCount();
            store.close();
        } catch (SQLException ex) {
            try {
                next.close();
            } catch (SQLException close) {
                ex.addSuppressed(close);
            }
            throw ex;
        }
        store = next;
        recordedCount = count;
    }

    private Update buffered(Update update) {
        var expired = store.drainEvictions();
        if (expired.isEmpty()) return update;
        recordedCount -= expired.size();
        assembledSources.removeAll(expired);
        notice = "Memory buffer full: oldest traffic was discarded";
        var ids = new HashSet<>(expired);
        return combine(
                new Update(
                        update.added().stream()
                                .filter(row -> !ids.contains(row.sequence()))
                                .toList(),
                        update.removed()),
                new Update(List.of(), expired));
    }

    public long size() throws IOException {
        return store.size();
    }

    public void recording(boolean on) throws SQLException {
        if (on && store.inMemory())
            throw new IllegalStateException("Create or open a session file before recording");
        if (on == recording) return;
        store.event(sequence, on ? "record" : "pause", null);
        recording = on;
    }

    public void tracking(boolean on) throws SQLException {
        tracking = on;
    }

    public void applyPreset(DashboardPreset next) throws SQLException {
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
                    gateEvidence.message(chunk.connection(), chunk.direction(), frame);
                    var context = context(chunk.connection());
                    if (context.mmo() != null
                            && context.mmo().gateConnection() != null
                            && !context.mmo().gateConnection().equals(chunk.connection()))
                        context = context.mmo(null);
                    var detail =
                            decoder.decode(
                                    chunk.direction(),
                                    frame,
                                    context,
                                    tag -> retaining() || tracking && preset.tracked(tag));
                    contexts.put(chunk.connection(), detail.nextContext());
                    if (detail.nextContext().mmo() != null)
                        mmo = detail.nextContext().mmo().gate(chunk.connection());
                    String tag = detail.tag(chunk.direction());
                    var children = MessageRow.children(detail);
                    sequence++;
                    boolean display =
                            tracking
                                    && (preset.tracked(tag)
                                            || children.stream()
                                                    .anyMatch(c -> preset.tracked(c.tag())));
                    boolean write = retaining();
                    if (!write && !display) return;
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
                                    false,
                                    children);
                    if (write) {
                        try {
                            store.append(
                                    row,
                                    new SessionStore.SavedFrame(
                                            frame,
                                            context,
                                            trafficContexts.get(chunk.connection()),
                                            null));
                            recordedCount++;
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
                                            false,
                                            children);
                        }
                    }
                    if (!display) return;
                    if (!write) {
                        removed.addAll(
                                rememberLive(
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
        return buffered(combine(new Update(added, removed), foldTransport()));
    }

    public Update connection(TrafficContext context) throws SQLException {
        gateEvidence.update(context);
        if (mmo != null) mmo = mmo.observe(context);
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
        var update = combine(acceptDirect(directLinks.update(context)), foldTransport());
        String status = directLinks.status(context.connection());
        if (status != null && retaining()) store.directStatus(context.connection(), status);
        return buffered(update);
    }

    private Update acceptRaw(RawTraffic traffic) throws SQLException {
        sequence++;
        String tag =
                mmo != null && mmo.observedConnections().containsKey(traffic.context().connection())
                        ? "MMO::Transport"
                        : traffic.tag();
        boolean display = tracking && preset.tracked(tag);
        boolean write = retaining();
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
                recordedCount++;
            } catch (SQLException ex) {
                if (ex.getErrorCode() != 13) throw ex;
                recording = false;
                notice = "Recording stopped at the database size limit";
                write = false;
                row = rawRow(traffic, tag, false);
            }
        }
        // Raw evidence can be hidden by Track while its assembled message remains selected.
        // Retain it within the existing bounded live cache for that message's inspector.
        if (!write)
            livePackets.put(
                    sequence,
                    new RawIdentity(
                            traffic.time(), traffic.context().connection(), traffic.direction()));
        var expired = write ? List.<Long>of() : rememberLive(sequence, saved, null);
        return new Update(display ? List.of(row) : List.of(), expired);
    }

    private static Update combine(Update a, Update b) {
        var added = new ArrayList<>(a.added());
        added.addAll(b.added());
        var removed = new ArrayList<>(a.removed());
        removed.addAll(b.removed());
        return new Update(added, removed);
    }

    public Update accept(RawTraffic traffic) throws SQLException {
        var update = connection(traffic.context());
        update = combine(update, acceptRaw(traffic));
        gateEvidence.accept(traffic, sequence);
        var outputs =
                directLinks.accept(
                        traffic.context(),
                        traffic.direction(),
                        traffic.time(),
                        traffic.bytes(),
                        sequence,
                        traffic.expectedLength());
        update = combine(update, acceptDirect(outputs));
        update = combine(update, foldTransport());
        String status = directLinks.status(traffic.context().connection());
        if (status != null && retaining())
            store.directStatus(traffic.context().connection(), status);
        return buffered(update);
    }

    private Update acceptDirect(List<DirectLinks.Output> messages) throws SQLException {
        var added = new ArrayList<MessageRow>();
        var removed = new ArrayList<Long>();
        for (var message : messages) {
            var context = context(message.connection());
            var sources = message.metadata().evidence().records();
            for (long source : message.metadata().displaySources()) {
                var packet = sourcePacket(source, message.connection(), message.direction());
                if (packet.unavailable() == null && assembledSources.add(source) && tracking)
                    removed.add(source);
            }
            if (!sources.isEmpty()) {
                var original = store.recordedContext(sources.getLast());
                if (original != null) context = original;
            }
            if (context.mmo() != null)
                context = context.mmo(context.mmo().retainDirectEvidence(mmo));
            var decoded =
                    directDecoder.decode(
                            message.direction(), message.frame(), context, message.metadata());
            if (decoded.nextContext().mmo() != null)
                mmo =
                        mmo == null
                                ? decoded.nextContext().mmo()
                                : mmo.retainDirectEvidence(decoded.nextContext().mmo());
            var row =
                    new MessageRow(
                                    ++sequence,
                                    message.time(),
                                    message.connection(),
                                    message.direction(),
                                    null,
                                    "",
                                    "",
                                    "",
                                    retaining(),
                                    false)
                            .interpreted(decoded);
            boolean display = tracking && preset.tracked(row);
            var saved =
                    new SessionStore.SavedFrame(
                            message.frame(),
                            context,
                            trafficContexts.get(message.connection()),
                            null,
                            message.metadata());
            if (retaining()) {
                try {
                    store.append(row, saved);
                    recordedCount++;
                } catch (SQLException ex) {
                    if (ex.getErrorCode() != 13) throw ex;
                    recording = false;
                    notice = "Recording stopped at the database size limit";
                    row =
                            new MessageRow(
                                    row.sequence(),
                                    row.time(),
                                    row.connection(),
                                    row.direction(),
                                    row.catalogId(),
                                    row.tag(),
                                    row.label(),
                                    row.summary(),
                                    false,
                                    false,
                                    row.children());
                }
            }
            if (display) {
                if (!row.recorded()) removed.addAll(rememberLive(row.sequence(), saved, decoded));
                added.add(row);
            }
        }
        return new Update(added, removed);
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
            directLinks.close();
            gateEvidence.close();
            readers.clear();
            contexts.clear();
            mmo = null;
        }
    }

    /** Live protocol state belongs to the monitored connections, not the opened recording. */
    public void inheritInput(CaptureSession previous) {
        // Pending transport provenance from a previous file must never collide with new row IDs.
        sequence = Math.max(sequence, previous.sequence);
        directLinks.close();
        directLinks = previous.directLinks;
        previous.directLinks = new DirectLinks();
        gateEvidence.close();
        gateEvidence = previous.gateEvidence;
        gateEvidence.detachRecords();
        previous.gateEvidence = new GateEvidence();
        readers.putAll(previous.readers);
        contexts.putAll(previous.contexts);
        trafficContexts.putAll(previous.trafficContexts);
        mmo = previous.mmo;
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
            return new Inspection(
                    frame.bytes(),
                    null,
                    frame.transport(),
                    frame.packet(),
                    latest,
                    frame.context().mmo(),
                    null,
                    row.recorded()
                            ? store.directStatus(row.connection())
                            : directLinks.status(row.connection()));
        var result =
                cached != null && cached.detail() != null
                        ? cached.detail()
                        : frame.direct() != null
                                ? directDecoder.decode(
                                        row.direction(),
                                        frame.bytes(),
                                        frame.context(),
                                        frame.direct())
                                : decoder.decode(row.direction(), frame.bytes(), frame.context());
        var refreshed = row.interpreted(result);
        if (row.recorded() && !refreshed.equals(row)) store.refresh(refreshed);
        return new Inspection(
                frame.bytes(),
                result,
                frame.transport(),
                null,
                latest,
                result.nextContext().mmo(),
                frame.direct(),
                row.recorded()
                        ? store.directStatus(row.connection())
                        : directLinks.status(row.connection()),
                sourcePackets(row, frame.direct()),
                transportPackets(row.connection()));
    }

    private Update foldTransport() throws SQLException {
        var folded = new ArrayList<>(directLinks.drainFoldedPackets());
        folded.addAll(gateEvidence.drainFoldedPackets());
        try {
            store.foldTransport(folded);
        } catch (SQLException ex) {
            if (ex.getErrorCode() != 13) throw ex;
            recording = false;
            notice = "Recording stopped at the database size limit";
        }
        var removed = new ArrayList<Long>();
        for (var packet : folded) {
            if (livePackets.containsKey(packet.sequence()))
                liveTransport.put(packet.sequence(), packet);
            if (assembledSources.add(packet.sequence()) && tracking) removed.add(packet.sequence());
        }
        return new Update(List.of(), removed);
    }

    private List<SessionStore.TransportPacket> transportPackets(String connection)
            throws SQLException {
        var packets = new TreeMap<Long, SessionStore.TransportPacket>();
        for (var packet : store.transportPackets(connection))
            packets.put(packet.source().sequence(), packet);
        for (var packet : liveTransport.values())
            if (packet.connection().equals(connection) && !packets.containsKey(packet.sequence()))
                packets.put(
                        packet.sequence(),
                        new SessionStore.TransportPacket(
                                sourcePacket(packet.sequence(), connection, packet.direction()),
                                packet.role()));
        return List.copyOf(packets.values());
    }

    private List<SessionStore.SourcePacket> sourcePackets(MessageRow row, DirectMetadata direct)
            throws SQLException {
        if (direct == null) return List.of();
        var packets = new ArrayList<SessionStore.SourcePacket>();
        for (long sequence : direct.evidence().records())
            packets.add(sourcePacket(sequence, row.connection(), row.direction()));
        return List.copyOf(packets);
    }

    private SessionStore.SourcePacket sourcePacket(
            long sequence, String connection, Direction direction) throws SQLException {
        var recorded = store.sourcePacket(sequence, connection, direction);
        if (recorded != null) return recorded;
        var identity = livePackets.get(sequence);
        var cached = live.get(sequence);
        if (identity != null
                && cached != null
                && identity.connection().equals(connection)
                && identity.direction() == direction) {
            var frame = cached.frame();
            return new SessionStore.SourcePacket(
                    sequence,
                    identity.time(),
                    connection,
                    direction,
                    frame.bytes(),
                    frame.transport(),
                    frame.packet(),
                    null);
        }
        return new SessionStore.SourcePacket(
                sequence,
                null,
                connection,
                direction,
                null,
                null,
                null,
                "Source datagram is not in this recording or has expired from live history");
    }

    private List<Long> rememberLive(
            long sequence, SessionStore.SavedFrame frame, DecodedMessage detail) {
        var expired = live.add(sequence, frame, detail);
        expired.forEach(livePackets::remove);
        expired.forEach(liveTransport::remove);
        return expired;
    }

    public void pin(long sequence) {
        live.pin(sequence);
    }

    public List<Long> release(long sequence) {
        var expired = live.release(sequence);
        expired.forEach(livePackets::remove);
        expired.forEach(liveTransport::remove);
        return expired;
    }

    public List<Long> pauses() throws SQLException {
        return store.pauses();
    }

    public void close() throws SQLException {
        directLinks.close();
        gateEvidence.close();
        store.close();
    }
}
