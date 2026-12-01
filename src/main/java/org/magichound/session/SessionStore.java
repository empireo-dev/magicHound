package org.magichound.session;

import com.google.gson.Gson;

import org.magichound.gate.*;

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

    public record SavedFrame(byte[] bytes, GateConnectionContext context) {}

    public record Opened(SessionStore store, DashboardPreset preset) {}

    public SessionStore(Path path) throws SQLException {
        this.path = path;
        db = DriverManager.getConnection("jdbc:sqlite:" + path.toAbsolutePath());
        try (var s = db.createStatement()) {
            s.execute("PRAGMA foreign_keys=ON");
            s.execute("PRAGMA trusted_schema=OFF");
            s.execute("PRAGMA journal_mode=DELETE");
            s.execute("PRAGMA max_page_count=" + (LIMIT / scalar("PRAGMA page_size")));
            s.execute(
                    "CREATE TABLE IF NOT EXISTS gate_context(id INTEGER PRIMARY KEY, data TEXT"
                            + " UNIQUE NOT NULL)");
            s.execute(
                    """
CREATE TABLE IF NOT EXISTS message(seq INTEGER PRIMARY KEY, stamp TEXT NOT NULL,
  connection TEXT NOT NULL, direction TEXT NOT NULL, tag TEXT NOT NULL, label TEXT NOT NULL,
  summary TEXT NOT NULL, context INTEGER NOT NULL REFERENCES gate_context(id), frame BLOB NOT NULL, catalog_id INTEGER)
""");
            s.execute(
                    "CREATE TABLE IF NOT EXISTS event(id INTEGER PRIMARY KEY, after_seq INTEGER,"
                            + " stamp TEXT, action TEXT, tag TEXT)");
            if (scalar("SELECT count(*) FROM pragma_table_info('message') WHERE name='catalog_id'")
                    == 0) s.execute("ALTER TABLE message ADD COLUMN catalog_id INTEGER");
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

    public void append(MessageRow row, byte[] bytes, GateConnectionContext context)
            throws SQLException {
        String json = gson.toJson(context);
        db.setAutoCommit(false);
        try (var c = db.prepareStatement("INSERT OR IGNORE INTO gate_context(data) VALUES(?)");
                var m =
                        db.prepareStatement(
                                "INSERT INTO message VALUES(?,?,?,?,?,?,?,(SELECT id FROM"
                                        + " gate_context WHERE data=?),?,?)")) {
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
            m.setBytes(9, bytes);
            m.setObject(10, row.catalogId());
            m.executeUpdate();
            db.commit();
        } catch (SQLException ex) {
            db.rollback();
            throw ex;
        } finally {
            db.setAutoCommit(true);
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
                                "SELECT seq,stamp,connection,direction,tag,label,summary,catalog_id"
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
                                true));
        }
        return rows;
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

    public void selectionEvents(long seq, Map<String, Boolean> changes) throws SQLException {
        if (changes.isEmpty()) return;
        db.setAutoCommit(false);
        try (var p =
                db.prepareStatement(
                        "INSERT INTO event(after_seq,stamp,action,tag) VALUES(?,?,?,?)")) {
            var now = Instant.now().toString();
            for (var entry : changes.entrySet()) {
                p.setLong(1, seq);
                p.setString(2, now);
                p.setString(3, entry.getValue() ? "enable" : "disable");
                p.setString(4, entry.getKey());
                p.addBatch();
            }
            p.executeBatch();
            db.commit();
        } catch (SQLException ex) {
            db.rollback();
            throw ex;
        } finally {
            db.setAutoCommit(true);
        }
    }

    public SavedFrame frame(long seq) throws SQLException {
        try (var p =
                db.prepareStatement(
                        "SELECT frame,data FROM message JOIN gate_context ON context=id WHERE"
                                + " seq=?")) {
            p.setLong(1, seq);
            try (var r = p.executeQuery()) {
                if (!r.next()) throw new SQLException("Unknown recorded message " + seq);
                return new SavedFrame(
                        r.getBytes(1), gson.fromJson(r.getString(2), GateConnectionContext.class));
            }
        }
    }

    public void refresh(MessageRow row) throws SQLException {
        try (var p =
                db.prepareStatement(
                        "UPDATE message SET tag=?,label=?,summary=?,catalog_id=? WHERE seq=?")) {
            p.setString(1, row.tag());
            p.setString(2, row.label());
            p.setString(3, row.summary());
            p.setObject(4, row.catalogId());
            p.setLong(5, row.sequence());
            p.executeUpdate();
        }
    }

    public long size() throws IOException {
        return Files.size(path);
    }

    /** Called by the working session's single writer between committed messages. */
    public void save(Path destination, DashboardPreset preset) throws IOException {
        var target = destination.toAbsolutePath();
        var temp = Files.createTempFile(target.getParent(), ".hound-", ".tmp");
        try {
            try (var zip =
                    new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(temp)))) {
                zip.setLevel(3);
                zip.putNextEntry(new ZipEntry("messages.sqlite"));
                Files.copy(path, zip);
                zip.closeEntry();
                zip.putNextEntry(new ZipEntry("dashboard.json"));
                zip.write(preset.json().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            Files.move(
                    temp,
                    target,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public static Opened open(Path bundle, Path newDatabase) throws IOException, SQLException {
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
            return new Opened(new SessionStore(newDatabase), preset);
        } catch (IOException | SQLException | RuntimeException ex) {
            Files.deleteIfExists(newDatabase);
            throw ex;
        }
    }

    public static DashboardPreset preset(Path bundle) throws IOException {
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
