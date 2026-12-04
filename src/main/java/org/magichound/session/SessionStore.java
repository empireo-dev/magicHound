package org.magichound.session;

import com.google.gson.Gson;

import org.magichound.catalog.MessageCatalog;
import org.magichound.direct.*;
import org.magichound.gate.*;
import org.magichound.input.*;

import java.io.*;
import java.nio.file.*;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.zip.*;

public final class SessionStore implements AutoCloseable {
    public static final long LIMIT = 1L << 30;
    private final Connection db;
    private final Path path;
    private final Gson gson = new Gson();
    final String recordingId;
    private long memoryLimit = 64L << 20;
    private final List<Long> evicted = new ArrayList<>();

    public static SessionStore memory() throws SQLException {
        return new SessionStore(null);
    }

    public static SessionStore memory(long limit) throws SQLException {
        var store = memory();
        store.memoryLimit = limit;
        return store;
    }

    public boolean inMemory() {
        return path == null;
    }

    public List<Long> drainEvictions() {
        var result = List.copyOf(evicted);
        evicted.clear();
        return result;
    }

    public record PacketMetadata(
            long sequence,
            long acknowledgement,
            int flags,
            String networkInterface,
            Integer expectedLength) {}

    public record SavedFrame(
            byte[] bytes,
            GateConnectionContext context,
            TrafficContext transport,
            PacketMetadata packet,
            DirectMetadata direct) {
        public SavedFrame(
                byte[] bytes,
                GateConnectionContext context,
                TrafficContext transport,
                PacketMetadata packet) {
            this(bytes, context, transport, packet, null);
        }

        public SavedFrame(byte[] bytes, GateConnectionContext context) {
            this(bytes, context, null, null);
        }
    }

    public record Opened(SessionStore store, DashboardPreset preset) {}

    public SessionStore(Path path) throws SQLException {
        this.path = path;
        db =
                DriverManager.getConnection(
                        path == null
                                ? "jdbc:sqlite::memory:"
                                : "jdbc:sqlite:" + path.toAbsolutePath());
        try (var s = db.createStatement()) {
            s.execute("PRAGMA foreign_keys=ON");
            s.execute("PRAGMA trusted_schema=OFF");
            s.execute(path == null ? "PRAGMA journal_mode=MEMORY" : "PRAGMA journal_mode=DELETE");
            s.execute("PRAGMA temp_store=MEMORY");
            s.execute("PRAGMA synchronous=FULL");
            s.execute("PRAGMA busy_timeout=3000");
            s.execute(
                    "CREATE TABLE IF NOT EXISTS session_state(slot INTEGER PRIMARY KEY"
                        + " CHECK(slot=1), preset TEXT NOT NULL)");
            s.execute("PRAGMA max_page_count=" + (LIMIT / scalar("PRAGMA page_size")));
            s.execute(
                    "CREATE TABLE IF NOT EXISTS recording_identity(slot INTEGER PRIMARY KEY"
                            + " CHECK(slot=1), uuid TEXT NOT NULL)");
            try (var insert =
                    db.prepareStatement("INSERT OR IGNORE INTO recording_identity VALUES(1,?)")) {
                insert.setString(1, UUID.randomUUID().toString());
                insert.executeUpdate();
            }
            try (var id = s.executeQuery("SELECT uuid FROM recording_identity WHERE slot=1")) {
                if (!id.next()) throw new SQLException("Missing recording identity");
                recordingId = id.getString(1);
            }
            s.execute(
                    "CREATE TABLE IF NOT EXISTS gate_context(id INTEGER PRIMARY KEY, data TEXT"
                            + " UNIQUE NOT NULL)");
            s.execute(
                    """
CREATE TABLE IF NOT EXISTS message(seq INTEGER PRIMARY KEY, stamp TEXT NOT NULL,
  connection TEXT NOT NULL, direction TEXT NOT NULL, tag TEXT NOT NULL, label TEXT NOT NULL,
  summary TEXT NOT NULL, context INTEGER NOT NULL REFERENCES gate_context(id), frame BLOB NOT NULL, catalog_id INTEGER)
""");
            if (scalar("SELECT count(*) FROM pragma_table_info('message') WHERE name='direct'")
                    == 0) s.execute("ALTER TABLE message ADD COLUMN direct TEXT");
            s.execute(
                    "CREATE TABLE IF NOT EXISTS direct_status(connection TEXT PRIMARY KEY, status"
                            + " TEXT NOT NULL)");
            s.execute(
                    "CREATE TABLE IF NOT EXISTS direct_packet(seq INTEGER PRIMARY KEY REFERENCES"
                            + " message(seq), role TEXT NOT NULL)");
            s.execute(
                    "CREATE TABLE IF NOT EXISTS event(id INTEGER PRIMARY KEY, after_seq INTEGER,"
                            + " stamp TEXT, action TEXT, tag TEXT)");
            if (scalar("SELECT count(*) FROM pragma_table_info('message') WHERE name='catalog_id'")
                    == 0) s.execute("ALTER TABLE message ADD COLUMN catalog_id INTEGER");
            if (scalar("SELECT count(*) FROM pragma_table_info('message') WHERE name='children'")
                    == 0) s.execute("ALTER TABLE message ADD COLUMN children TEXT");
            s.execute(
                    "CREATE TABLE IF NOT EXISTS connection_context(id INTEGER PRIMARY KEY, data"
                            + " TEXT UNIQUE NOT NULL)");
            s.execute(
                    "CREATE TABLE IF NOT EXISTS connection_latest(connection TEXT PRIMARY KEY,"
                            + " context INTEGER NOT NULL REFERENCES connection_context(id))");
            if (scalar(
                            "SELECT count(*) FROM pragma_table_info('message') WHERE"
                                    + " name='transport_context'")
                    == 0) {
                s.execute(
                        "ALTER TABLE message ADD COLUMN transport_context INTEGER REFERENCES"
                                + " connection_context(id)");
                s.execute("ALTER TABLE message ADD COLUMN packet TEXT");
            }
        } catch (SQLException ex) {
            db.close();
            throw ex;
        }
    }

    private long scalar(String sql) throws SQLException {
        try (var s = db.createStatement();
                var r = s.executeQuery(sql)) {
            r.next();
            return r.getLong(1);
        }
    }

    public long lastSequence() throws SQLException {
        return scalar(
                "SELECT max(n) FROM (SELECT max(seq) n FROM message UNION ALL SELECT max(after_seq)"
                        + " n FROM event)");
    }

    public long recordCount() throws SQLException {
        return scalar("SELECT count(*) FROM message");
    }

    public void append(MessageRow row, byte[] bytes, GateConnectionContext context)
            throws SQLException {
        append(row, new SavedFrame(bytes, context));
    }

    public void append(MessageRow row, SavedFrame saved) throws SQLException {
        String json = gson.toJson(saved.context());
        db.setAutoCommit(false);
        try (var c = db.prepareStatement("INSERT OR IGNORE INTO gate_context(data) VALUES(?)");
                var m =
                        db.prepareStatement(
                                "INSERT INTO"
                                    + " message(seq,stamp,connection,direction,tag,label,summary,context,frame,catalog_id,transport_context,packet,children,direct)"
                                    + " VALUES(?,?,?,?,?,?,?,(SELECT id FROM gate_context WHERE"
                                    + " data=?),?,?,?,?,?,?)")) {
            c.setString(1, json);
            c.executeUpdate();
            m.setLong(1, row.sequence());
            m.setString(2, row.time().toString());
            m.setString(3, row.connection());
            m.setString(4, row.direction().name());
            m.setString(5, row.tag());
            m.setString(6, row.label());
            m.setString(7, row.summary());
            m.setString(8, json);
            m.setBytes(9, saved.bytes());
            m.setObject(10, row.catalogId());
            if (saved.transport() == null) m.setNull(11, Types.INTEGER);
            else m.setLong(11, connectionContext(saved.transport()));
            m.setString(12, saved.packet() == null ? null : gson.toJson(saved.packet()));
            m.setString(13, gson.toJson(row.children()));
            m.setString(14, saved.direct() == null ? null : gson.toJson(saved.direct()));
            m.executeUpdate();
            db.commit();
        } catch (SQLException ex) {
            db.rollback();
            throw ex;
        } finally {
            db.setAutoCommit(true);
        }
        if (inMemory() && (row.sequence() % 32 == 0 || saved.bytes().length > memoryLimit / 16))
            trimMemory();
    }

    private void trimMemory() throws SQLException {
        while ((scalar("PRAGMA page_count") - scalar("PRAGMA freelist_count"))
                        * scalar("PRAGMA page_size")
                > memoryLimit) {
            long take = Math.min(256, recordCount() - 1);
            if (take <= 0) return;
            long cutoff = 0;
            try (var statement = db.createStatement();
                    var rows =
                            statement.executeQuery(
                                    "SELECT seq FROM message ORDER BY seq LIMIT " + take)) {
                while (rows.next()) {
                    cutoff = rows.getLong(1);
                    evicted.add(cutoff);
                }
            }
            try (var statement = db.createStatement()) {
                statement.executeUpdate("DELETE FROM direct_packet WHERE seq<=" + cutoff);
                statement.executeUpdate("DELETE FROM message WHERE seq<=" + cutoff);
                statement.executeUpdate("DELETE FROM event WHERE after_seq<=" + cutoff);
                statement.executeUpdate(
                        "DELETE FROM gate_context WHERE id NOT IN (SELECT context FROM message)");
                statement.executeUpdate(
                        "DELETE FROM connection_latest WHERE connection NOT IN (SELECT connection"
                            + " FROM message)");
                statement.executeUpdate(
                        "DELETE FROM connection_context WHERE id NOT IN (SELECT transport_context"
                            + " FROM message WHERE transport_context IS NOT NULL) AND id NOT IN"
                            + " (SELECT context FROM connection_latest)");
                statement.executeUpdate(
                        "DELETE FROM direct_status WHERE connection NOT IN (SELECT connection FROM"
                            + " message)");
            }
        }
    }

    public void updatePreset(DashboardPreset preset) throws SQLException {
        try (var statement =
                db.prepareStatement("INSERT OR REPLACE INTO session_state VALUES(1,?)")) {
            statement.setString(1, preset.json());
            statement.executeUpdate();
        }
    }

    public DashboardPreset preset() throws SQLException {
        try (var statement = db.createStatement();
                var row = statement.executeQuery("SELECT preset FROM session_state WHERE slot=1")) {
            return row.next() ? DashboardPreset.parse(row.getString(1)) : new DashboardPreset();
        }
    }

    public void event(long sequence, String action, String tag) throws SQLException {
        try (var p =
                db.prepareStatement(
                        "INSERT INTO event(after_seq,stamp,action,tag) VALUES(?,?,?,?)")) {
            p.setLong(1, sequence);
            p.setString(2, Instant.now().toString());
            p.setString(3, action);
            p.setString(4, tag);
            p.executeUpdate();
        }
    }

    public List<MessageRow> rows() throws SQLException {
        var rows = new ArrayList<MessageRow>();
        try (var s = db.createStatement();
                var r =
                        s.executeQuery(
                                "SELECT"
                                    + " seq,stamp,connection,direction,tag,label,summary,catalog_id,children"
                                    + " FROM message ORDER BY seq")) {
            while (r.next())
                rows.add(
                        new MessageRow(
                                r.getLong(1),
                                Instant.parse(r.getString(2)),
                                r.getString(3),
                                Direction.valueOf(r.getString(4)),
                                (Integer) r.getObject(8),
                                r.getString(5),
                                r.getString(6),
                                r.getString(7),
                                true,
                                true,
                                children(r.getString(9))));
        }
        return rows;
    }

    /** Presentation relationship only: neither packet bytes nor evidence rows are deleted. */
    public Set<Long> assembledSources() throws SQLException {
        var result = new HashSet<Long>();
        try (var statement = db.createStatement();
                var rows =
                        statement.executeQuery(
                                """
SELECT DISTINCT source.seq FROM message assembled,
  json_each(COALESCE(json_extract(assembled.direct, '$.foldedRecords'),
    json_extract(assembled.direct, '$.evidence.records'))) reference
JOIN message source ON source.seq=reference.value
WHERE assembled.direct IS NOT NULL AND source.packet IS NOT NULL
                      AND source.connection=assembled.connection AND source.direction=assembled.direction
                    UNION SELECT seq FROM direct_packet
""")) {
            while (rows.next()) result.add(rows.getLong(1));
        }
        return result;
    }

    public record SourcePacket(
            long sequence,
            Instant time,
            String connection,
            Direction direction,
            byte[] bytes,
            TrafficContext transport,
            PacketMetadata packet,
            String unavailable) {}

    public record TransportPacket(SourcePacket source, String role) {}

    public void foldTransport(List<TransportEvidence> packets) throws SQLException {
        if (packets.isEmpty()) return;
        try (var statement =
                db.prepareStatement(
                        """
INSERT OR IGNORE INTO direct_packet(seq,role)
SELECT seq,? FROM message WHERE seq=? AND connection=? AND direction=? AND packet IS NOT NULL
""")) {
            for (var packet : packets) {
                statement.setString(1, packet.role());
                statement.setLong(2, packet.sequence());
                statement.setString(3, packet.connection());
                statement.setString(4, packet.direction().name());
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    public List<TransportPacket> transportPackets(String connection) throws SQLException {
        var result = new ArrayList<TransportPacket>();
        try (var statement =
                db.prepareStatement(
                        """
SELECT m.seq,stamp,direction,frame,c.data,packet,d.role FROM direct_packet d
JOIN message m ON m.seq=d.seq LEFT JOIN connection_context c ON m.transport_context=c.id
WHERE m.connection=? ORDER BY m.seq
""")) {
            statement.setString(1, connection);
            try (var row = statement.executeQuery()) {
                while (row.next())
                    result.add(
                            new TransportPacket(
                                    new SourcePacket(
                                            row.getLong(1),
                                            Instant.parse(row.getString(2)),
                                            connection,
                                            Direction.valueOf(row.getString(3)),
                                            row.getBytes(4),
                                            gson.fromJson(row.getString(5), TrafficContext.class),
                                            gson.fromJson(row.getString(6), PacketMetadata.class),
                                            null),
                                    row.getString(7)));
            }
        }
        return result;
    }

    public SourcePacket sourcePacket(long sequence, String connection, Direction direction)
            throws SQLException {
        try (var statement =
                db.prepareStatement(
                        """
                        SELECT stamp,frame,c.data,packet FROM message
                          LEFT JOIN connection_context c ON transport_context=c.id
                        WHERE seq=? AND connection=? AND direction=? AND packet IS NOT NULL
                        """)) {
            statement.setLong(1, sequence);
            statement.setString(2, connection);
            statement.setString(3, direction.name());
            try (var row = statement.executeQuery()) {
                return row.next()
                        ? new SourcePacket(
                                sequence,
                                Instant.parse(row.getString(1)),
                                connection,
                                direction,
                                row.getBytes(2),
                                gson.fromJson(row.getString(3), TrafficContext.class),
                                gson.fromJson(row.getString(4), PacketMetadata.class),
                                null)
                        : null;
            }
        }
    }

    public record RecordInfo(
            MessageRow row,
            long byteLength,
            long contextId,
            Long transportContextId,
            PacketMetadata packet) {}

    @FunctionalInterface
    public interface RecordVisitor {
        void accept(RecordInfo info) throws SQLException;
    }

    public void scan(RecordVisitor visitor) throws SQLException {
        try (var s = db.createStatement();
                var r =
                        s.executeQuery(
                                "SELECT"
                                    + " seq,stamp,connection,direction,tag,label,summary,catalog_id,length(frame),context,transport_context,packet,children"
                                    + " FROM message ORDER BY seq")) {
            while (r.next()) {
                var row =
                        new MessageRow(
                                r.getLong(1),
                                Instant.parse(r.getString(2)),
                                r.getString(3),
                                Direction.valueOf(r.getString(4)),
                                (Integer) r.getObject(8),
                                r.getString(5),
                                r.getString(6),
                                r.getString(7),
                                true,
                                true,
                                children(r.getString(13)));
                Long transport = r.getObject(11) == null ? null : r.getLong(11);
                visitor.accept(
                        new RecordInfo(
                                row,
                                r.getLong(9),
                                r.getLong(10),
                                transport,
                                gson.fromJson(r.getString(12), PacketMetadata.class)));
            }
        }
    }

    public GateConnectionContext gateContext(long id) throws SQLException {
        return gson.fromJson(contextData("gate_context", id), GateConnectionContext.class);
    }

    private List<MessageRow.Child> children(String json) {
        return json == null
                ? List.of()
                : Arrays.asList(gson.fromJson(json, MessageRow.Child[].class));
    }

    public TrafficContext transportContext(long id) throws SQLException {
        return gson.fromJson(contextData("connection_context", id), TrafficContext.class);
    }

    private String contextData(String table, long id) throws SQLException {
        try (var p = db.prepareStatement("SELECT data FROM " + table + " WHERE id=?")) {
            p.setLong(1, id);
            try (var r = p.executeQuery()) {
                if (!r.next()) throw new SQLException("Unknown context " + id);
                return r.getString(1);
            }
        }
    }

    public record Event(long id, long afterSequence, String time, String action, String tag) {}

    public List<Event> events() throws SQLException {
        var events = new ArrayList<Event>();
        try (var s = db.createStatement();
                var r =
                        s.executeQuery(
                                "SELECT id,after_seq,stamp,action,tag FROM event ORDER BY id")) {
            while (r.next())
                events.add(
                        new Event(
                                r.getLong(1),
                                r.getLong(2),
                                r.getString(3),
                                r.getString(4),
                                r.getString(5)));
        }
        return events;
    }

    public List<Long> pauses() throws SQLException {
        var result = new ArrayList<Long>();
        try (var s = db.createStatement();
                var r =
                        s.executeQuery(
                                "SELECT after_seq FROM event WHERE action='pause' ORDER BY id")) {
            while (r.next()) result.add(r.getLong(1));
        }
        return result;
    }

    public SavedFrame frame(long seq) throws SQLException {
        try (var p =
                db.prepareStatement(
                        "SELECT frame,g.data,c.data,packet,direct FROM message JOIN gate_context g"
                                + " ON message.context=g.id LEFT JOIN connection_context c ON"
                                + " transport_context=c.id WHERE seq=?")) {
            p.setLong(1, seq);
            try (var r = p.executeQuery()) {
                if (!r.next()) throw new SQLException("Unknown recorded message " + seq);
                return new SavedFrame(
                        r.getBytes(1),
                        gson.fromJson(r.getString(2), GateConnectionContext.class),
                        gson.fromJson(r.getString(3), TrafficContext.class),
                        gson.fromJson(r.getString(4), PacketMetadata.class),
                        gson.fromJson(r.getString(5), DirectMetadata.class));
            }
        }
    }

    public GateConnectionContext recordedContext(long sequence) throws SQLException {
        try (var p =
                db.prepareStatement(
                        "SELECT data FROM message JOIN gate_context ON"
                                + " message.context=gate_context.id WHERE seq=?")) {
            p.setLong(1, sequence);
            try (var r = p.executeQuery()) {
                return r.next() ? gson.fromJson(r.getString(1), GateConnectionContext.class) : null;
            }
        }
    }

    private long connectionContext(TrafficContext context) throws SQLException {
        String data = gson.toJson(context);
        try (var insert =
                        db.prepareStatement(
                                "INSERT OR IGNORE INTO connection_context(data) VALUES(?)");
                var find = db.prepareStatement("SELECT id FROM connection_context WHERE data=?");
                var latest =
                        db.prepareStatement(
                                "INSERT INTO connection_latest VALUES(?,?) ON CONFLICT(connection)"
                                        + " DO UPDATE SET context=excluded.context")) {
            insert.setString(1, data);
            insert.executeUpdate();
            find.setString(1, data);
            try (var r = find.executeQuery()) {
                r.next();
                long id = r.getLong(1);
                latest.setString(1, context.connection());
                latest.setLong(2, id);
                latest.executeUpdate();
                return id;
            }
        }
    }

    /** Keep late-arriving keys even when no subsequent message is recorded. */
    public void updateConnection(TrafficContext context) throws SQLException {
        try (var p = db.prepareStatement("SELECT 1 FROM connection_latest WHERE connection=?")) {
            p.setString(1, context.connection());
            try (var r = p.executeQuery()) {
                if (!r.next()) return;
            }
        }
        connectionContext(context);
    }

    public TrafficContext latestConnection(String connection) throws SQLException {
        try (var p =
                db.prepareStatement(
                        "SELECT data FROM connection_latest l JOIN connection_context c ON"
                                + " l.context=c.id WHERE connection=?")) {
            p.setString(1, connection);
            try (var r = p.executeQuery()) {
                return r.next() ? gson.fromJson(r.getString(1), TrafficContext.class) : null;
            }
        }
    }

    public void refresh(MessageRow row) throws SQLException {
        try (var p =
                db.prepareStatement(
                        "UPDATE message SET tag=?,label=?,summary=?,catalog_id=?,children=? WHERE"
                                + " seq=?")) {
            p.setString(1, row.tag());
            p.setString(2, row.label());
            p.setString(3, row.summary());
            p.setObject(4, row.catalogId());
            p.setString(5, gson.toJson(row.children()));
            p.setLong(6, row.sequence());
            p.executeUpdate();
        }
    }

    /**
     * Rebuild cached labels and pre-frame context in an extracted working copy, preserving raw
     * evidence.
     */
    public Map<String, Integer> reprocess(MessageCatalog catalog) throws SQLException {
        var decoder = new GateDecoder(catalog);
        var directDecoder = new DirectRpc(catalog);
        var learned = new HashMap<String, GateConnectionContext>();
        MmoContext[] mmo = {null};
        var counts = new TreeMap<String, Integer>();
        db.setAutoCommit(false);
        try (var insert =
                        db.prepareStatement("INSERT OR IGNORE INTO gate_context(data) VALUES(?)");
                var update =
                        db.prepareStatement(
                                "UPDATE message SET context=(SELECT id FROM gate_context WHERE"
                                        + " data=?) WHERE seq=?")) {
            scan(
                    info -> {
                        var row = info.row();
                        var saved = frame(row.sequence());
                        // New snapshots retain hidden MMO traffic. Older recordings reconstruct it
                        // from the preceding readable Gate frames without modifying the archive.
                        if (saved.context().mmo() != null) mmo[0] = saved.context().mmo();
                        if (saved.transport() != null && mmo[0] != null)
                            mmo[0] = mmo[0].observe(saved.transport());
                        var prior =
                                learned.getOrDefault(
                                        row.connection(), GateConnectionContext.empty());
                        var salts = new EnumMap<Direction, String>(Direction.class);
                        salts.putAll(prior.salts());
                        // A recorded snapshot includes context learned from unrecorded traffic, so
                        // it wins.
                        salts.putAll(saved.context().salts());
                        var context =
                                new GateConnectionContext(
                                        saved.context().entities(),
                                        saved.context().aliases(),
                                        salts,
                                        mmo[0]);
                        DecodedMessage decoded = null;
                        if (saved.direct() != null) {
                            decoded =
                                    directDecoder.decode(
                                            row.direction(),
                                            saved.bytes(),
                                            saved.context(),
                                            saved.direct());
                            context = saved.context();
                        } else if (info.packet() == null) {
                            if (context.mmo() != null
                                    && context.mmo().gateConnection() != null
                                    && !context.mmo().gateConnection().equals(row.connection()))
                                context = context.mmo(null);
                            decoded = decoder.decode(row.direction(), saved.bytes(), context);
                            learned.put(row.connection(), decoded.nextContext());
                            if (decoded.nextContext().mmo() != null)
                                mmo[0] = decoded.nextContext().mmo().gate(row.connection());
                        }
                        if (!context.equals(saved.context())) {
                            String json = gson.toJson(context);
                            insert.setString(1, json);
                            insert.executeUpdate();
                            update.setString(1, json);
                            update.setLong(2, row.sequence());
                            update.executeUpdate();
                        }
                        if (decoded != null) {
                            refresh(row.interpreted(decoded));
                            counts.merge(decoded.classification(), 1, Integer::sum);
                        } else {
                            if (mmo[0] != null
                                    && mmo[0].observedConnections().containsKey(row.connection()))
                                refresh(
                                        new MessageRow(
                                                row.sequence(),
                                                row.time(),
                                                row.connection(),
                                                row.direction(),
                                                null,
                                                "MMO::Transport",
                                                row.label(),
                                                row.summary(),
                                                row.recorded(),
                                                row.archived()));
                            counts.merge("Transport", 1, Integer::sum);
                        }
                    });
            db.commit();
            db.setAutoCommit(true);
            reprocessTransports(catalog, counts);
            return counts;
        } catch (SQLException | RuntimeException ex) {
            db.rollback();
            throw ex;
        } finally {
            db.setAutoCommit(true);
        }
    }

    public void directStatus(String connection, String status) throws SQLException {
        try (var p =
                db.prepareStatement(
                        "INSERT INTO direct_status VALUES(?,?) ON CONFLICT(connection) DO UPDATE"
                                + " SET status=excluded.status")) {
            p.setString(1, connection);
            p.setString(2, status);
            p.executeUpdate();
        }
    }

    public String directStatus(String connection) throws SQLException {
        try (var p = db.prepareStatement("SELECT status FROM direct_status WHERE connection=?")) {
            p.setString(1, connection);
            try (var r = p.executeQuery()) {
                return r.next() ? r.getString(1) : null;
            }
        }
    }

    public boolean isDirect(long sequence) throws SQLException {
        try (var p = db.prepareStatement("SELECT direct IS NOT NULL FROM message WHERE seq=?")) {
            p.setLong(1, sequence);
            try (var r = p.executeQuery()) {
                return r.next() && r.getBoolean(1);
            }
        }
    }

    /**
     * Replay raw evidence through exactly the live assembler. Derived rows never replace packets.
     */
    private void reprocessTransports(MessageCatalog catalog, Map<String, Integer> counts)
            throws SQLException {
        var existing = new HashSet<String>();
        var latest = new HashMap<String, TrafficContext>();
        var raw = new ArrayList<RecordInfo>();
        scan(
                info -> {
                    if (info.packet() != null) {
                        raw.add(info);
                        if (!latest.containsKey(info.row().connection()))
                            latest.put(
                                    info.row().connection(),
                                    latestConnection(info.row().connection()));
                    } else if (isDirect(info.row().sequence())) {
                        var meta = frame(info.row().sequence()).direct();
                        existing.add(
                                info.row().connection()
                                        + "/"
                                        + info.row().direction()
                                        + "/"
                                        + meta.index());
                    } else raw.add(info); // Replay assembled Gate frames alongside raw evidence.
                });
        var decoder = new DirectRpc(catalog);
        var learnedMmo = new HashMap<String, MmoContext>();
        long sequence = lastSequence();
        try (var links = new DirectLinks();
                var gate = new GateEvidence()) {
            for (var info : raw) {
                var row = info.row();
                var saved = frame(row.sequence());
                if (saved.packet() == null) {
                    gate.message(row.connection(), row.direction(), saved.bytes());
                    foldTransport(gate.drainFoldedPackets());
                    continue;
                }
                var transport = latest.get(row.connection());
                if (transport == null) transport = saved.transport();
                if (transport == null) continue;
                int expected =
                        saved.packet().expectedLength() == null
                                ? saved.bytes().length
                                : saved.packet().expectedLength();
                gate.accept(
                        new RawTraffic(
                                transport,
                                row.direction(),
                                row.time(),
                                saved.bytes(),
                                saved.packet().sequence(),
                                saved.packet().acknowledgement(),
                                saved.packet().flags(),
                                saved.packet().networkInterface(),
                                expected),
                        row.sequence());
                foldTransport(gate.drainFoldedPackets());
                var output =
                        links.accept(
                                transport,
                                row.direction(),
                                row.time(),
                                saved.bytes(),
                                row.sequence(),
                                expected);
                foldTransport(links.drainFoldedPackets());
                for (var message : output) {
                    if (!existing.add(
                            message.connection()
                                    + "/"
                                    + message.direction()
                                    + "/"
                                    + message.metadata().index())) continue;
                    // The completion record supplies the historical subsystem context. The wire
                    // metadata separately carries immutable seed/channel/binding identity.
                    var context = saved.context();
                    if (context.mmo() != null)
                        context =
                                context.mmo(
                                        context.mmo()
                                                .retainDirectEvidence(
                                                        learnedMmo.get(message.connection())));
                    var decoded =
                            decoder.decode(
                                    message.direction(),
                                    message.frame(),
                                    context,
                                    message.metadata());
                    if (decoded.nextContext().mmo() != null)
                        learnedMmo.put(message.connection(), decoded.nextContext().mmo());
                    var derived =
                            new MessageRow(
                                            ++sequence,
                                            message.time(),
                                            message.connection(),
                                            message.direction(),
                                            null,
                                            "",
                                            "",
                                            "",
                                            true,
                                            true)
                                    .interpreted(decoded);
                    append(
                            derived,
                            new SavedFrame(
                                    message.frame(), context, transport, null, message.metadata()));
                    counts.merge(decoded.classification(), 1, Integer::sum);
                }
            }
            for (var entry : links.statuses().entrySet())
                directStatus(entry.getKey(), entry.getValue());
        }
    }

    public long size() throws IOException {
        if (path != null) return Files.size(path);
        try {
            return (scalar("PRAGMA page_count") - scalar("PRAGMA freelist_count"))
                    * scalar("PRAGMA page_size");
        } catch (SQLException ex) {
            throw new IOException(ex);
        }
    }

    /** Consistent SQLite snapshot. Regular capture writes directly to the chosen session file. */
    public void save(Path destination, DashboardPreset preset) throws IOException {
        var target = destination.toAbsolutePath().normalize();
        if (path != null && Files.exists(target) && Files.isSameFile(path, target)) {
            try {
                updatePreset(preset);
            } catch (SQLException ex) {
                throw new IOException(ex);
            }
            return;
        }
        var temp = Files.createTempFile(target.getParent(), ".hound-copy-", ".tmp");
        try {
            updatePreset(preset);
            backup(db, temp);
            Files.move(
                    temp,
                    target,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (SQLException ex) {
            throw new IOException(ex);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void backup(Connection source, Path target) throws SQLException {
        int result =
                ((org.sqlite.SQLiteConnection) source)
                        .getDatabase()
                        .backup("main", target.toAbsolutePath().toString(), null);
        if (result != 0) throw new SQLException("Session copy failed (SQLite " + result + ")");
    }

    public static boolean nativeFile(Path file) throws IOException {
        try (var input = Files.newInputStream(file)) {
            return Arrays.equals(
                    input.readNBytes(16),
                    "SQLite format 3\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        }
    }

    private static Connection readOnly(Path file) throws SQLException {
        var config = new org.sqlite.SQLiteConfig();
        config.setReadOnly(true);
        return DriverManager.getConnection(
                "jdbc:sqlite:" + file.toAbsolutePath(), config.toProperties());
    }

    public static Opened openWritable(Path file) throws IOException, SQLException {
        if (!nativeFile(file))
            throw new IOException("Legacy archive: choose a new session file for an editable copy");
        try (var connection = readOnly(file);
                var statement = connection.createStatement()) {
            statement.execute("PRAGMA trusted_schema=OFF");
            try (var row =
                    statement.executeQuery(
                            "SELECT count(*) FROM sqlite_schema WHERE type='table' AND name IN"
                                + " ('message','event','gate_context')")) {
                if (!row.next() || row.getInt(1) != 3)
                    throw new IOException("Not a Magic Hound session");
            }
            try (var row = statement.executeQuery("PRAGMA quick_check(1)")) {
                if (!row.next() || !"ok".equals(row.getString(1)))
                    throw new IOException("Damaged session database");
            }
        }
        var store = new SessionStore(file);
        try {
            return new Opened(store, store.preset());
        } catch (Exception ex) {
            store.close();
            throw ex;
        }
    }

    public static Opened open(Path bundle, Path newDatabase) throws IOException, SQLException {
        if (nativeFile(bundle)) {
            Files.createFile(newDatabase);
            try {
                try (var source = readOnly(bundle)) {
                    backup(source, newDatabase);
                }
                return openWritable(newDatabase);
            } catch (IOException | SQLException | RuntimeException ex) {
                Files.deleteIfExists(newDatabase);
                throw ex;
            }
        }
        DashboardPreset preset;
        // A fresh working file keeps the current session intact if opening the bundle fails.
        Files.createFile(newDatabase);
        try {
            try (var zip = new ZipFile(bundle.toFile())) {
                var log = zip.getEntry("messages.sqlite");
                var layout = zip.getEntry("dashboard.json");
                if (log == null
                        || layout == null
                        || log.getSize() < 100
                        || log.getSize() > LIMIT
                        || layout.getSize() < 0
                        || layout.getSize() > 8_000_000)
                    throw new IOException("Invalid Magic Hound session");
                try (var in = zip.getInputStream(layout)) {
                    preset =
                            DashboardPreset.parse(
                                    new String(
                                            in.readNBytes(8_000_001),
                                            java.nio.charset.StandardCharsets.UTF_8));
                }
                try (var in = zip.getInputStream(log);
                        var out = Files.newOutputStream(newDatabase)) {
                    byte[] chunk = new byte[65536];
                    long total = 0;
                    for (int n; (n = in.read(chunk)) >= 0; ) {
                        total += n;
                        if (total > log.getSize())
                            throw new IOException("Invalid session database size");
                        out.write(chunk, 0, n);
                    }
                    if (total != log.getSize()) throw new IOException("Truncated session database");
                }
            }
            try (var check =
                            DriverManager.getConnection(
                                    "jdbc:sqlite:" + newDatabase.toAbsolutePath());
                    var s = check.createStatement()) {
                s.execute("PRAGMA trusted_schema=OFF");
                try (var r =
                        s.executeQuery(
                                "SELECT count(*) FROM sqlite_schema WHERE type='table' AND name IN"
                                        + " ('message','event','gate_context')")) {
                    if (!r.next() || r.getInt(1) != 3)
                        throw new IOException("Missing session tables");
                }
                try (var r = s.executeQuery("PRAGMA quick_check(1)")) {
                    if (!r.next() || !"ok".equals(r.getString(1)))
                        throw new IOException("Damaged session database");
                }
            }
            var store = new SessionStore(newDatabase);
            store.updatePreset(preset);
            return new Opened(store, preset);
        } catch (IOException | SQLException | RuntimeException ex) {
            Files.deleteIfExists(newDatabase);
            throw ex;
        }
    }

    public static DashboardPreset preset(Path bundle) throws IOException {
        if (nativeFile(bundle)) {
            try (var source = readOnly(bundle);
                    var statement = source.createStatement();
                    var row =
                            statement.executeQuery(
                                    "SELECT preset FROM session_state WHERE slot=1")) {
                return row.next() ? DashboardPreset.parse(row.getString(1)) : new DashboardPreset();
            } catch (SQLException ex) {
                throw new IOException(ex);
            }
        }
        try (var zip = new ZipFile(bundle.toFile())) {
            var entry = zip.getEntry("dashboard.json");
            if (entry == null || entry.getSize() < 0 || entry.getSize() > 8_000_000)
                throw new IOException("Invalid session preset");
            try (var input = zip.getInputStream(entry)) {
                return DashboardPreset.parse(
                        new String(
                                input.readNBytes(8_000_001),
                                java.nio.charset.StandardCharsets.UTF_8));
            }
        }
    }

    public void close() throws SQLException {
        db.close();
    }
}
