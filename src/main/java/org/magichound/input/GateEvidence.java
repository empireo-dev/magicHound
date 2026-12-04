package org.magichound.input;

import org.magichound.gate.*;

import java.security.*;
import java.util.*;

/**
 * Verifies raw TCP against the readable Gate frames actually received by the session. Uses the
 * capture decoder unchanged, including SYN/handshake verification, reassembly and late keys. A
 * connection label alone never authorizes folding raw evidence out of the log.
 */
public final class GateEvidence implements AutoCloseable {
    private final Map<String, Link> links = new LinkedHashMap<>();
    private final List<TransportEvidence> folded = new ArrayList<>();

    private Link link(String id) {
        if (!links.containsKey(id) && links.size() >= 1024) return null;
        return links.computeIfAbsent(id, Link::new);
    }

    public void update(TrafficContext context) {
        if (!context.transport().equals("TCP")) return;
        var link = link(context.connection());
        if (link == null || link.failed || context.equals(link.context)) return;
        link.context = context;
        try {
            var endpoint =
                    new ProcessConnectionWatcher.Endpoint(
                            context.pid(), context.local(), context.remote());
            link.discovery.owners(
                    new ProcessConnectionWatcher.Snapshot(
                            List.of(context.pid()), List.of(endpoint), List.of(endpoint), null));
            if (context.gateSeed() != null && context.gateKey() != null) {
                var key = new com.google.gson.JsonObject();
                key.addProperty("seed", context.gateSeed());
                key.addProperty("key", context.gateKey());
                link.keys.add(key.toString());
                link.discovery.tick();
            }
            fold(link);
        } catch (Exception invalid) {
            link.fail();
        }
    }

    public void accept(RawTraffic traffic, long record) {
        if (!traffic.context().transport().equals("TCP")) return;
        update(traffic.context());
        var link = link(traffic.context().connection());
        if (link == null || link.failed) return;
        if (link.pending.size() >= 65536) {
            link.fail();
            return;
        }
        String role =
                traffic.bytes().length > 0
                        ? "Gate TCP data / retransmission"
                        : (traffic.flags() & 7) != 0
                                ? "TCP connection control"
                                : "TCP acknowledgement";
        link.pending.add(new TransportEvidence(record, link.id, traffic.direction(), role));
        boolean outgoing = traffic.direction() == Direction.C2S;
        try {
            link.discovery.accept(
                    new WiresharkCapture.Packet(
                            link.id,
                            traffic.time(),
                            outgoing ? traffic.context().local() : traffic.context().remote(),
                            outgoing ? traffic.context().remote() : traffic.context().local(),
                            traffic.sequence(),
                            traffic.flags(),
                            traffic.bytes(),
                            "TCP",
                            traffic.acknowledgement(),
                            traffic.networkInterface(),
                            traffic.expectedLength()));
            fold(link);
        } catch (Exception invalid) {
            link.fail();
        }
    }

    /** Called for every assembled Gate frame, independently of the user's display filters. */
    public void message(String connection, Direction direction, byte[] frame) {
        var link = link(connection);
        if (link == null || link.failed) return;
        link.compare(direction, frame, false);
        fold(link);
    }

    private void fold(Link link) {
        if (link.failed || link.matched == 0 || !link.discovery.settled(link.id)) return;
        // Saved frames may have been supplied ahead of raw replay; only wire-produced frames
        // must all have matched. Never fold bytes on the strength of a newly decoded frame alone.
        if (link.wire.values().stream().anyMatch(q -> !q.isEmpty())) return;
        folded.addAll(link.pending);
        link.pending.clear();
    }

    public List<TransportEvidence> drainFoldedPackets() {
        var result = List.copyOf(folded);
        folded.clear();
        return result;
    }

    /**
     * Keep decoder state across a new/opened session, but never reuse another store's record IDs.
     */
    public void detachRecords() {
        folded.clear();
        links.values().forEach(link -> link.pending.clear());
    }

    @Override
    public void close() {
        links.values()
                .forEach(
                        link -> {
                            link.discovery.close();
                            link.fail();
                        });
        links.clear();
        folded.clear();
    }

    private static final class Link {
        final String id;
        final GateKeyLog keys = new GateKeyLog();
        final GateDiscovery discovery;
        final EnumMap<Direction, GateFrameReader> readers = new EnumMap<>(Direction.class);
        final EnumMap<Direction, Deque<String>> wire = new EnumMap<>(Direction.class);
        final EnumMap<Direction, Deque<String>> messages = new EnumMap<>(Direction.class);
        final List<TransportEvidence> pending = new ArrayList<>();
        final MessageDigest digest;
        TrafficContext context;
        long matched;
        boolean failed;

        Link(String id) {
            this.id = id;
            try {
                digest = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException impossible) {
                throw new AssertionError(impossible);
            }
            for (var d : Direction.values()) {
                readers.put(d, new GateFrameReader());
                wire.put(d, new ArrayDeque<>());
                messages.put(d, new ArrayDeque<>());
            }
            discovery =
                    new GateDiscovery(
                            keys,
                            chunk ->
                                    readers.get(chunk.direction())
                                            .accept(
                                                    chunk.bytes(),
                                                    frame ->
                                                            compare(
                                                                    chunk.direction(),
                                                                    frame,
                                                                    true)),
                            status -> {});
        }

        void compare(Direction direction, byte[] frame, boolean fromWire) {
            if (failed) return;
            var incoming = (fromWire ? wire : messages).get(direction);
            if (incoming.size() >= 65536) {
                fail();
                return;
            }
            incoming.add(HexFormat.of().formatHex(digest.digest(frame)));
            var w = wire.get(direction);
            var m = messages.get(direction);
            while (!w.isEmpty() && !m.isEmpty()) {
                if (!w.removeFirst().equals(m.removeFirst())) {
                    fail();
                    return;
                }
                matched++;
            }
        }

        void fail() {
            // Do not close a decoder recursively from its output callback.
            failed = true;
            pending.clear();
            wire.values().forEach(Deque::clear);
            messages.values().forEach(Deque::clear);
        }
    }
}
