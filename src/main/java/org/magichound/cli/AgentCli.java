package org.magichound.cli;

import com.google.gson.*;

import org.magichound.catalog.MessageCatalog;
import org.magichound.gate.*;
import org.magichound.session.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.time.Instant;
import java.util.*;

/** Read-only, versioned analysis API over the same session/decoder used by the dashboard. */
public final class AgentCli {
    public static final Gson JSON =
            new GsonBuilder()
                    .serializeNulls()
                    .disableHtmlEscaping()
                    .registerTypeAdapter(
                            Instant.class,
                            (JsonSerializer<Instant>) (v, t, c) -> new JsonPrimitive(v.toString()))
                    .create();
    public static final String HELP =
            """
magic-hound read SESSION.mhs COMMAND [options]
Commands:
  summary                  counts, time range, context availability and recording events
  connections              endpoints, protocols, direction/kind counts and byte totals
  messages                 filtered record page (100 records by default)
  inspect SEQUENCE         full decoded record and context
  window SEQUENCE          neighbors; same connection unless --scope session
  stats                    aggregates; --group name|catalog|connection|direction|kind|classification|time
  context                  --connection ID, or --type gate|mmo|transport --id ID
  events                   recording/selection events
  export                   filtered decoded records to --output FILE
  stream                   --connection ID --direction in|out --output NEW_DIRECTORY
Group pagination: --after-key KEY (connections/stats); event --after uses event ID.
Query filters: --connection ID --direction in|out --kind gate|direct|tcp|udp|transport
  --classification known|unknown|failed|transport --name TEXT --catalog ID --tag GROUP
  --since ISO_INSTANT --until ISO_INSTANT --after SEQUENCE --contains TEXT
Output: --format json|ndjson --limit 1..10000 --details --raw hex|base64 --keys
  --output NEW_FILE (optional except export/stream); --all (export only)
Window: --preceding N --following N (default 10 each); --scope connection|session
Stats: --group FIELD (default name), --bucket SECONDS (default 60 for time)
All reads use a temporary copy. Classification/context replay precedes query filtering.
TCP stream export preserves gaps as separate binary files; UDP exports one file/datagram.
JSON schema version 1; NDJSON consists of meta, item and end records.
""";

    private AgentCli() {}

    public static void error(Exception ex, PrintStream err) {
        var o = new JsonObject();
        o.addProperty("schema_version", 1);
        o.addProperty("type", "error");
        o.addProperty(
                "code",
                ex instanceof IllegalArgumentException ? "invalid_arguments" : "read_failed");
        o.addProperty("message", Objects.toString(ex.getMessage(), ex.getClass().getSimpleName()));
        err.println(JSON.toJson(o));
    }

    public static void run(String[] args, PrintStream stdout) throws Exception {
        if (args.length == 1 || args[1].equals("--help")) {
            stdout.println(HELP);
            return;
        }
        if (args.length < 3)
            throw new IllegalArgumentException("Expected SESSION.mhs COMMAND; use read --help");
        var options = new Options(args);
        Path source = Path.of(args[1]).toAbsolutePath();
        Path directory = Files.createTempDirectory("magic-hound-analysis-");
        Path database = directory.resolve("working.sqlite");
        try {
            var catalog = new MessageCatalog();
            var opened = SessionStore.open(source, database);
            try (var store = opened.store();
                    var session = new CaptureSession(catalog, store, opened.preset())) {
                boolean replay = !Set.of("stream", "events").contains(options.command);
                if (replay) store.reprocess(catalog);
                var meta =
                        obj(
                                "schema_version",
                                1,
                                "command",
                                options.command,
                                "recording_id",
                                session.recordingId(),
                                "catalog_sha256",
                                fingerprint("/catalog/messages.json.gz", "/catalog/gateway.pb"),
                                "decoder_sha256",
                                fingerprint(
                                        "/org/magichound/gate/GateDecoder.class",
                                        "/org/magichound/gate/MmoDecoder.class",
                                        "/org/magichound/gate/MmoContext.class",
                                        "/org/magichound/gate/MmoMessage.class",
                                        "/org/magichound/gate/PackedValues.class",
                                        "/org/magichound/gate/RpcNames.class",
                                        "/org/magichound/catalog/GateOperations.class",
                                        "/org/magichound/gate/DecodedValues.class"),
                                "interpretation",
                                replay ? "current" : "retained",
                                "source",
                                source.toString());
                PrintStream out = stdout;
                if (options.has("output") && !options.command.equals("stream"))
                    out =
                            new PrintStream(
                                    Files.newOutputStream(
                                            Path.of(options.get("output")),
                                            StandardOpenOption.CREATE_NEW),
                                    false,
                                    StandardCharsets.UTF_8);
                try {
                    var writer =
                            new Output(
                                    out,
                                    options.get(
                                            "format",
                                            options.command.equals("export") ? "ndjson" : "json"),
                                    meta);
                    new Query(store, session, options, writer).execute();
                    writer.finish();
                    if (out.checkError()) throw new IOException("Could not write analysis output");
                } finally {
                    if (out != stdout) out.close();
                }
            }
        } finally {
            Files.deleteIfExists(database);
            Files.deleteIfExists(directory);
        }
    }

    static JsonObject obj(Object... pairs) {
        var o = new JsonObject();
        for (int i = 0; i < pairs.length; i += 2)
            o.add((String) pairs[i], JSON.toJsonTree(pairs[i + 1]));
        return o;
    }

    private static String fingerprint(String... resources) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        for (var resource : resources)
            try (var in = AgentCli.class.getResourceAsStream(resource)) {
                if (in == null) throw new IOException("Missing resource " + resource);
                digest.update(in.readAllBytes());
            }
        return HexFormat.of().formatHex(digest.digest());
    }

    static final class Options {
        final String command;
        final Map<String, String> values = new HashMap<>();
        final Long sequence;

        Options(String[] args) {
            command = args[2];
            if (!Set.of(
                            "summary",
                            "connections",
                            "messages",
                            "inspect",
                            "window",
                            "stats",
                            "context",
                            "events",
                            "export",
                            "stream")
                    .contains(command))
                throw new IllegalArgumentException("Unknown read command " + command);
            int i = 3;
            if (Set.of("inspect", "window").contains(command)) {
                if (i >= args.length)
                    throw new IllegalArgumentException("Expected message sequence");
                sequence = Long.parseLong(args[i++]);
            } else sequence = null;
            Set<String> flags = Set.of("details", "keys", "all");
            Set<String> names =
                    Set.of(
                            "connection",
                            "direction",
                            "kind",
                            "classification",
                            "name",
                            "catalog",
                            "tag",
                            "since",
                            "until",
                            "after",
                            "contains",
                            "format",
                            "limit",
                            "raw",
                            "output",
                            "preceding",
                            "following",
                            "scope",
                            "group",
                            "bucket",
                            "type",
                            "id",
                            "after-key");
            while (i < args.length) {
                String key = args[i++];
                if (!key.startsWith("--"))
                    throw new IllegalArgumentException("Expected option, got " + key);
                key = key.substring(2);
                if (values.containsKey(key))
                    throw new IllegalArgumentException("Duplicate option --" + key);
                if (flags.contains(key)) values.put(key, "true");
                else if (names.contains(key) && i < args.length && !args[i].startsWith("--"))
                    values.put(key, args[i++]);
                else
                    throw new IllegalArgumentException("Unknown option or missing value: --" + key);
            }
            choice("format", "json", "ndjson");
            choice("raw", "hex", "base64");
            choice("kind", "gate", "direct", "tcp", "udp", "transport");
            choice("classification", "known", "unknown", "failed", "transport");
            choice("direction", "in", "out", "c2s", "s2c");
            choice("scope", "connection", "session");
            choice(
                    "group",
                    "name",
                    "catalog",
                    "connection",
                    "direction",
                    "kind",
                    "classification",
                    "time");
            choice("type", "gate", "transport", "mmo");
            number("limit", 100, 1, 10000);
            number("preceding", 10, 0, 10000);
            number("following", 10, 0, 10000);
            number("bucket", 60, 1, Integer.MAX_VALUE);
            if (has("since")) Instant.parse(get("since"));
            if (has("until")) Instant.parse(get("until"));
            if (has("since")
                    && has("until")
                    && !Instant.parse(get("since")).isBefore(Instant.parse(get("until"))))
                throw new IllegalArgumentException("--since must precede --until");
            for (String key : List.of("after", "catalog", "id"))
                if (has(key)) Long.parseLong(get(key));
            for (String key : List.of("preceding", "following", "scope")) allowed(key, "window");
            for (String key : List.of("group", "bucket")) allowed(key, "stats");
            if (has("after-key") && !Set.of("stats", "connections").contains(command))
                throw new IllegalArgumentException(
                        "--after-key is only valid for stats/connections");
            if (command.equals("inspect"))
                for (String key : values.keySet())
                    if (!Set.of("format", "output", "raw", "keys", "details").contains(key))
                        throw new IllegalArgumentException("inspect does not accept --" + key);
            if (command.equals("events"))
                for (String key : values.keySet())
                    if (!Set.of("format", "output", "limit", "after", "since", "until")
                            .contains(key))
                        throw new IllegalArgumentException("events does not accept --" + key);
            for (String key : List.of("id", "type")) allowed(key, "context");
            allowed("all", "export");
            if (Set.of("stream", "export").contains(command) && !has("output"))
                throw new IllegalArgumentException(command + " requires --output");
            if (command.equals("stream")) {
                if (!has("connection") || !has("direction"))
                    throw new IllegalArgumentException(
                            "stream requires --connection and --direction");
                for (String key : values.keySet())
                    if (!Set.of("connection", "direction", "output", "format").contains(key))
                        throw new IllegalArgumentException(
                                "stream reads the full recorded direction; unsupported --" + key);
            }
            if (command.equals("context") && !(has("connection") || has("id") && has("type")))
                throw new IllegalArgumentException(
                        "context requires --connection or --type and --id");
            if (has("all") && has("limit"))
                throw new IllegalArgumentException("Use --all or --limit, not both");
        }

        void allowed(String key, String cmd) {
            if (has(key) && !command.equals(cmd))
                throw new IllegalArgumentException("--" + key + " is only valid for " + cmd);
        }

        void choice(String key, String... choices) {
            if (has(key) && !List.of(choices).contains(get(key)))
                throw new IllegalArgumentException(
                        "Invalid --" + key + "; expected " + String.join("|", choices));
        }

        boolean has(String key) {
            return values.containsKey(key);
        }

        String get(String key) {
            return values.get(key);
        }

        String get(String key, String fallback) {
            return values.getOrDefault(key, fallback);
        }

        int number(String key, int fallback, int min, int max) {
            int n = has(key) ? Integer.parseInt(get(key)) : fallback;
            if (n < min || n > max)
                throw new IllegalArgumentException("--" + key + " outside " + min + ".." + max);
            return n;
        }

        Direction direction() {
            return Set.of("in", "s2c").contains(get("direction", "out"))
                    ? Direction.S2C
                    : Direction.C2S;
        }
    }

    static final class Output {
        final PrintStream out;
        final boolean lines;
        final JsonObject meta;
        final JsonArray items = new JsonArray();
        final JsonObject end = new JsonObject();
        long count;

        Output(PrintStream out, String format, JsonObject meta) {
            this.out = out;
            this.meta = meta;
            lines = format.equals("ndjson");
            if (lines) out.println(JSON.toJson(obj("type", "meta", "data", meta)));
        }

        void item(JsonObject item) {
            count++;
            if (lines) out.println(JSON.toJson(obj("type", "item", "data", item)));
            else items.add(item);
        }

        void finish() {
            end.addProperty("returned", count);
            if (lines) out.println(JSON.toJson(obj("type", "end", "data", end)));
            else {
                meta.add("items", items);
                meta.add("page", end);
                out.println(
                        new GsonBuilder()
                                .serializeNulls()
                                .setPrettyPrinting()
                                .disableHtmlEscaping()
                                .create()
                                .toJson(meta));
            }
        }
    }

    static String kind(SessionStore.RecordInfo info, SessionStore store) throws SQLException {
        if (info.packet() == null) return store.isDirect(info.row().sequence()) ? "direct" : "gate";
        if (info.transportContextId() == null)
            throw new SQLException("Transport record lacks context: " + info.row().sequence());
        return store.transportContext(info.transportContextId())
                .transport()
                .toLowerCase(Locale.ROOT);
    }

    static String classification(SessionStore.RecordInfo info) {
        if (info.packet() != null)
            return info.row().tag().endsWith("::Transport") ? "Transport" : "Unknown";
        return info.row().tag().endsWith("::Failed")
                ? "Failed"
                : info.row().catalogId() == null ? "Unknown" : "Known";
    }

    static JsonElement transport(org.magichound.input.TrafficContext context, boolean keys) {
        if (context == null) return JsonNull.INSTANCE;
        var o = JSON.toJsonTree(context).getAsJsonObject();
        o.addProperty("gateKeyAvailable", context.gateKey() != null);
        if (!keys && o.has("directKeys"))
            for (var item : o.getAsJsonArray("directKeys")) {
                item.getAsJsonObject().remove("key");
                item.getAsJsonObject().addProperty("keyAvailable", true);
            }
        if (!keys) o.remove("gateKey");
        return o;
    }

    static final class Query {
        final SessionStore store;
        final CaptureSession session;
        final Options o;
        final Output out;
        final Map<Long, String> kinds = new HashMap<>();

        String kind(SessionStore.RecordInfo info, SessionStore ignored) throws SQLException {
            if (info.packet() == null)
                return store.isDirect(info.row().sequence()) ? "direct" : "gate";
            var cached = kinds.get(info.transportContextId());
            if (cached != null) return cached;
            String value = AgentCli.kind(info, store);
            kinds.put(info.transportContextId(), value);
            return value;
        }

        Query(SessionStore s, CaptureSession c, Options o, Output w) {
            store = s;
            session = c;
            this.o = o;
            out = w;
        }

        boolean matches(SessionStore.RecordInfo i) throws SQLException {
            var r = i.row();
            String k = kind(i, store);
            if (o.has("connection") && !r.connection().equals(o.get("connection"))) return false;
            if (o.has("direction") && r.direction() != o.direction()) return false;
            if (o.has("kind")
                    && !(o.get("kind").equals(k)
                            || o.get("kind").equals("transport") && i.packet() != null))
                return false;
            if (o.has("classification")
                    && !classification(i).equalsIgnoreCase(o.get("classification"))) return false;
            if (o.has("since") && r.time().isBefore(Instant.parse(o.get("since")))) return false;
            if (o.has("until") && !r.time().isBefore(Instant.parse(o.get("until")))) return false;
            if (o.has("after") && r.sequence() <= Long.parseLong(o.get("after"))) return false;
            if (o.has("catalog")
                    && !Objects.equals(r.catalogId(), Integer.valueOf(o.get("catalog")))
                    && r.children().stream()
                            .noneMatch(
                                    c ->
                                            Objects.equals(
                                                    c.catalogId(),
                                                    Integer.valueOf(o.get("catalog")))))
                return false;
            if (o.has("tag") && !r.matches(o.get("tag"))) return false;
            if (o.has("name")
                    && !r.label()
                            .toLowerCase(Locale.ROOT)
                            .contains(o.get("name").toLowerCase(Locale.ROOT))
                    && r.children().stream()
                            .noneMatch(
                                    c ->
                                            c.name() != null
                                                    && c.name()
                                                            .toLowerCase(Locale.ROOT)
                                                            .contains(
                                                                    o.get("name")
                                                                            .toLowerCase(
                                                                                    Locale.ROOT))))
                return false;
            return !o.has("contains")
                    || record(i, true)
                            .toString()
                            .toLowerCase(Locale.ROOT)
                            .contains(o.get("contains").toLowerCase(Locale.ROOT));
        }

        JsonObject record(SessionStore.RecordInfo i, boolean details) throws SQLException {
            var r = i.row();
            var result =
                    obj(
                            "sequence",
                            r.sequence(),
                            "record_id",
                            session.recordingId() + ":" + r.sequence(),
                            "time",
                            r.time(),
                            "connection",
                            r.connection(),
                            "direction",
                            r.direction(),
                            "kind",
                            kind(i, store),
                            "classification",
                            classification(i),
                            "catalog_id",
                            r.catalogId(),
                            "tag",
                            r.tag(),
                            "name",
                            r.label(),
                            "summary",
                            r.summary(),
                            "byte_length",
                            i.byteLength(),
                            "gate_context_id",
                            i.contextId(),
                            "transport_context_id",
                            i.transportContextId());
            if (!r.children().isEmpty()) result.add("children", JSON.toJsonTree(r.children()));
            if (i.packet() != null) result.add("packet", JSON.toJsonTree(i.packet()));
            if (details) {
                var inspection = session.inspect(r);
                var d = inspection.decoded();
                result.add("direct_context", JSON.toJsonTree(inspection.direct()));
                result.addProperty("direct_status", inspection.directStatus());
                result.add("gate_context", JSON.toJsonTree(store.gateContext(i.contextId())));
                result.add("mmo_context", JSON.toJsonTree(inspection.mmo()));
                result.add("transport_context", transport(inspection.transport(), o.has("keys")));
                result.add(
                        "latest_transport_context",
                        transport(inspection.latestTransport(), o.has("keys")));
                if (d != null) {
                    result.add(
                            "decoded",
                            obj(
                                    "classification",
                                    d.classification(),
                                    "operation",
                                    d.operation(),
                                    "ordinal",
                                    d.ordinal(),
                                    "method",
                                    d.method(),
                                    "selector",
                                    d.selector(),
                                    "target",
                                    d.target(),
                                    "arguments",
                                    d.argumentValues(),
                                    "payload",
                                    d.payloadValue(),
                                    "protobuf",
                                    d.protobuf() == null
                                            ? null
                                            : DecodedValues.encode(d.protobuf()),
                                    "failure",
                                    d.failure(),
                                    "children",
                                    d.children()));
                } else
                    result.addProperty(
                            "decode_status",
                            "Unframed transport payload; no application-message decoder applied");
            }
            if (o.has("raw")) {
                var bytes = store.frame(r.sequence()).bytes();
                result.add(
                        "raw",
                        obj(
                                "encoding",
                                o.get("raw"),
                                "data",
                                o.get("raw").equals("hex")
                                        ? HexFormat.of().formatHex(bytes)
                                        : Base64.getEncoder().encodeToString(bytes)));
            }
            return result;
        }

        void execute() throws Exception {
            switch (o.command) {
                case "messages", "export" -> page();
                case "inspect", "window" -> window();
                case "summary", "connections", "stats" -> aggregate();
                case "events" -> events();
                case "context" -> contexts();
                case "stream" ->
                        out.item(
                                StreamExport.write(
                                        store,
                                        o.get("connection"),
                                        o.direction(),
                                        Path.of(o.get("output")),
                                        session.recordingId()));
                default -> throw new IllegalArgumentException("Unknown command");
            }
        }

        void page() throws SQLException {
            long limit = o.has("all") ? Long.MAX_VALUE : o.number("limit", 100, 1, 10000);
            long[] n = {0, 0};
            store.scan(
                    i -> {
                        if (!matches(i)) return;
                        n[0]++;
                        if (n[0] <= limit) {
                            out.item(record(i, o.has("details") || o.command.equals("export")));
                            n[1] = i.row().sequence();
                        }
                    });
            out.end.addProperty("matched", n[0]);
            out.end.addProperty("has_more", n[0] > limit);
            out.end.add("next_after", n[0] > limit ? new JsonPrimitive(n[1]) : JsonNull.INSTANCE);
        }

        void window() throws SQLException {
            SessionStore.RecordInfo[] anchor = {null};
            store.scan(
                    i -> {
                        if (i.row().sequence() == o.sequence) anchor[0] = i;
                    });
            if (anchor[0] == null)
                throw new IllegalArgumentException("Unknown sequence " + o.sequence);
            if (o.command.equals("inspect")) {
                out.item(record(anchor[0], true));
                return;
            }
            int before = o.number("preceding", 10, 0, 10000),
                    after = o.number("following", 10, 0, 10000);
            var prior = new ArrayDeque<SessionStore.RecordInfo>();
            int[] following = {0};
            store.scan(
                    i -> {
                        if (i.row().sequence() == o.sequence) {
                            for (var p : prior) out.item(record(p, o.has("details")));
                            out.item(record(i, true));
                            return;
                        }
                        if (o.get("scope", "connection").equals("connection")
                                && !i.row().connection().equals(anchor[0].row().connection()))
                            return;
                        if (!matches(i)) return;
                        if (i.row().sequence() < o.sequence) {
                            if (before > 0) {
                                prior.add(i);
                                if (prior.size() > before) prior.removeFirst();
                            }
                        } else if (following[0]++ < after) out.item(record(i, o.has("details")));
                    });
        }

        void aggregate() throws SQLException {
            var groups = new TreeMap<String, JsonObject>();
            var counts = new TreeMap<String, Long>();
            long[] total = {0, 0};
            Instant[] range = {null, null};
            store.scan(
                    i -> {
                        if (!matches(i)) return;
                        var r = i.row();
                        String k = kind(i, store);
                        total[0]++;
                        total[1] += i.byteLength();
                        if (range[0] == null || r.time().isBefore(range[0])) range[0] = r.time();
                        if (range[1] == null || r.time().isAfter(range[1])) range[1] = r.time();
                        counts.merge(k + "/" + classification(i), 1L, Long::sum);
                        String key =
                                Set.of("connections", "summary").contains(o.command)
                                        ? r.connection()
                                        : switch (o.get("group", "name")) {
                                            case "catalog" ->
                                                    Objects.toString(r.catalogId(), "none");
                                            case "connection" -> r.connection();
                                            case "direction" -> r.direction().name();
                                            case "kind" -> k;
                                            case "classification" -> classification(i);
                                            case "time" ->
                                                    Instant.ofEpochSecond(
                                                                    Math.floorDiv(
                                                                                    r.time()
                                                                                            .getEpochSecond(),
                                                                                    o.number(
                                                                                            "bucket",
                                                                                            60,
                                                                                            1,
                                                                                            Integer
                                                                                                    .MAX_VALUE))
                                                                            * o.number(
                                                                                    "bucket",
                                                                                    60,
                                                                                    1,
                                                                                    Integer
                                                                                            .MAX_VALUE))
                                                            .toString();
                                            default -> k + "/" + r.label();
                                        };
                        var g =
                                groups.computeIfAbsent(
                                        key,
                                        x ->
                                                obj(
                                                        "key",
                                                        x,
                                                        "records",
                                                        0,
                                                        "bytes",
                                                        0,
                                                        "first_time",
                                                        r.time(),
                                                        "last_time",
                                                        r.time(),
                                                        "kinds",
                                                        new JsonObject(),
                                                        "directions",
                                                        new JsonObject(),
                                                        "classifications",
                                                        new JsonObject()));
                        g.addProperty("records", g.get("records").getAsLong() + 1);
                        g.addProperty("bytes", g.get("bytes").getAsLong() + i.byteLength());
                        if (r.time().isBefore(Instant.parse(g.get("first_time").getAsString())))
                            g.addProperty("first_time", r.time().toString());
                        if (r.time().isAfter(Instant.parse(g.get("last_time").getAsString())))
                            g.addProperty("last_time", r.time().toString());
                        increment(g.getAsJsonObject("kinds"), k);
                        increment(g.getAsJsonObject("directions"), r.direction().name());
                        increment(
                                g.getAsJsonObject("classifications"), k + "/" + classification(i));
                        g.addProperty("latest_gate_context_id", i.contextId());
                    });
            if (o.command.equals("summary")) {
                long transportContexts = 0, keys = 0, salts = 0;
                for (var g : groups.values()) {
                    var c = store.latestConnection(g.get("key").getAsString());
                    if (c != null) {
                        transportContexts++;
                        if (c.gateKey() != null) keys++;
                    }
                    if (!store.gateContext(g.get("latest_gate_context_id").getAsLong())
                            .salts()
                            .isEmpty()) salts++;
                }
                var eventCounts = new TreeMap<String, Long>();
                for (var e : store.events()) eventCounts.merge(e.action(), 1L, Long::sum);
                out.item(
                        obj(
                                "records",
                                total[0],
                                "retained_bytes",
                                total[1],
                                "first_time",
                                range[0],
                                "last_time",
                                range[1],
                                "connections",
                                groups.size(),
                                "counts_by_kind_and_classification",
                                counts,
                                "recording_events_by_action",
                                eventCounts,
                                "context_availability",
                                obj(
                                        "connections_with_transport_context",
                                        transportContexts,
                                        "connections_with_gate_key",
                                        keys,
                                        "connections_with_rpc_salts",
                                        salts),
                                "note",
                                "Gate frames and transport records are separate evidence layers;"
                                        + " byte totals include both. Event counts cover the entire"
                                        + " recording."));
            } else {
                int limit = o.number("limit", 100, 1, 10000), n = 0;
                String last = null;
                int remaining = 0;
                for (var g : groups.values()) {
                    String groupKey = g.get("key").getAsString();
                    if (o.has("after-key") && groupKey.compareTo(o.get("after-key")) <= 0) continue;
                    remaining++;
                    if (n++ >= limit) continue;
                    last = groupKey;
                    if (o.command.equals("connections")) {
                        String id = g.get("key").getAsString();
                        g.add("context", transport(store.latestConnection(id), o.has("keys")));
                        g.addProperty("direct_status", store.directStatus(id));
                        var state = store.gateContext(g.get("latest_gate_context_id").getAsLong());
                        g.add(
                                "gate_context_summary",
                                obj(
                                        "entities",
                                        state.entities().size(),
                                        "aliases",
                                        state.aliases().size(),
                                        "salts",
                                        state.salts()));
                    }
                    out.item(g);
                }
                out.end.addProperty("matched_groups", groups.size());
                out.end.addProperty("has_more", remaining > limit);
                out.end.add(
                        "next_after_key",
                        remaining > limit ? new JsonPrimitive(last) : JsonNull.INSTANCE);
            }
        }

        void events() {
            int limit = o.number("limit", 100, 1, 10000);
            try {
                long total = 0;
                for (var e : store.events()) {
                    if (o.has("after") && e.id() <= Long.parseLong(o.get("after"))) continue;
                    if (o.has("since")
                            && Instant.parse(e.time()).isBefore(Instant.parse(o.get("since"))))
                        continue;
                    if (o.has("until")
                            && !Instant.parse(e.time()).isBefore(Instant.parse(o.get("until"))))
                        continue;
                    if (total++ < limit) {
                        out.item(JSON.toJsonTree(e).getAsJsonObject());
                        out.end.addProperty("next_after", e.id());
                    }
                }
                out.end.addProperty("matched", total);
                out.end.addProperty("has_more", total > limit);
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }

        void contexts() throws SQLException {
            if (o.has("id")) {
                long id = Long.parseLong(o.get("id"));
                out.item(
                        obj(
                                "type",
                                o.get("type"),
                                "id",
                                id,
                                "data",
                                switch (o.get("type")) {
                                    case "gate" -> JSON.toJsonTree(store.gateContext(id));
                                    case "mmo" -> JSON.toJsonTree(store.gateContext(id).mmo());
                                    default -> transport(store.transportContext(id), o.has("keys"));
                                }));
                return;
            }
            var ids = new TreeSet<Long>();
            var transports = new TreeSet<Long>();
            store.scan(
                    i -> {
                        if (matches(i)) {
                            ids.add(i.contextId());
                            if (i.transportContextId() != null)
                                transports.add(i.transportContextId());
                        }
                    });
            if (ids.isEmpty()) throw new IllegalArgumentException("No matching connection records");
            out.item(
                    obj(
                            "connection",
                            o.get("connection"),
                            "gate_context_ids",
                            ids,
                            "transport_context_ids",
                            transports,
                            "latest_transport",
                            transport(store.latestConnection(o.get("connection")), o.has("keys"))));
        }

        void increment(JsonObject o, String k) {
            o.addProperty(k, o.has(k) ? o.get(k).getAsLong() + 1 : 1);
        }
    }
}
