package org.magichound.direct;

import org.magichound.gate.Direction;
import org.magichound.input.*;

import java.io.*;
import java.time.Instant;
import java.util.*;
import java.util.zip.Inflater;

/** Per-connection epochs, independent directions and keys; usable by any direct-link subsystem. */
public final class DirectLinks implements AutoCloseable {
    public record Output(
            String connection,
            Direction direction,
            Instant time,
            byte[] frame,
            DirectMetadata metadata) {}

    private final Map<String, Link> links = new LinkedHashMap<>();

    public List<TransportEvidence> drainFoldedPackets() {
        var result = new ArrayList<TransportEvidence>();
        for (var link : links.values()) {
            result.addAll(link.foldedPackets);
            link.foldedPackets.clear();
        }
        return result;
    }

    public List<Output> update(TrafficContext context) {
        Link link = links.get(context.connection());
        if (link == null) return List.of();
        link.context = context;
        return link.run();
    }

    public List<Output> accept(
            TrafficContext context,
            Direction direction,
            Instant time,
            byte[] bytes,
            long record,
            int expectedLength) {
        if (!"UDP".equals(context.transport()) || "Gate".equals(context.protocol()))
            return List.of();
        Link link = links.get(context.connection());
        boolean heuristic =
                bytes.length >= 6 && ((bytes[0] & 127) == 0x5c || (bytes[0] & 127) == 0x5d);
        if (link == null && !heuristic) return List.of();
        if (link == null) {
            // Bound native stream state; stale flows remain represented by their raw recording.
            if (links.size() >= 256) {
                var first = links.keySet().iterator().next();
                links.remove(first).close();
            }
            link = new Link(context);
            links.put(context.connection(), link);
        }
        link.context = context;
        link.time = time;
        try {
            if (link.failure != null) return List.of();
            DirectWire.require(
                    bytes.length == expectedLength, "Truncated captured direct datagram");
            DirectWire.require(
                    heuristic, "Unrecognized MH discriminator (capture-specific heuristic)");
            String role;
            if ((bytes[0] & 1) != 0) {
                DirectWire.require(
                        (bytes.length == 30 || bytes.length == 48)
                                && (bytes[4] == 0 || (bytes[4] & 255) == 127)
                                && (bytes[5] & 255) <= 4,
                        "Unsupported MH control packet");
                role = "Connection control";
                if ((bytes[5] & 255) == 2) {
                    DirectWire.require(bytes.length >= 10, "Truncated MH negotiation");
                    long options = DirectWire.u32(bytes, 6);
                    var fec = (options & 2) != 0 ? DirectWire.Fec.options(options) : null;
                    DirectWire.require(
                            link.fec == null || Objects.equals(link.fec, fec),
                            "FEC settings changed within epoch");
                    link.fec = fec;
                }
            } else {
                Side side = link.sides.get(direction);
                boolean fecPacket = (bytes[4] & 128) != 0;
                role = fecPacket ? "FEC shard" : "Acknowledgement / window control";
                DirectWire.Bytes bundle =
                        (bytes[4] & 128) != 0
                                ? side.fec.accept(bytes, link.fec, record)
                                : new DirectWire.Bytes(bytes, DirectWire.Evidence.packet(record));
                if (bundle != null)
                    for (var segment : DirectWire.segments(bundle)) {
                        if (!fecPacket && (segment.command() == 0x51 || segment.command() == 0x57))
                            role =
                                    segment.command() == 0x51
                                            ? "Reliable data / retransmission"
                                            : "Unreliable data";
                        if (segment.command() == 0x51)
                            for (var delivery : side.reliable.accept(segment))
                                side.enqueue(delivery, time, true);
                        if (segment.command() == 0x57)
                            side.enqueue(
                                    new DirectWire.Bytes(segment.payload(), segment.evidence()),
                                    time,
                                    false);
                    }
            }
            link.pendingPackets.put(
                    record, new TransportEvidence(record, context.connection(), direction, role));
            // Keep unresolved evidence visible if the bookkeeping guard is reached.
            while (link.pendingPackets.size() > 65536)
                link.pendingPackets.remove(link.pendingPackets.keySet().iterator().next());
        } catch (IOException | RuntimeException ex) {
            link.fail(ex);
        }
        return link.run();
    }

    public Map<String, String> statuses() {
        var result = new LinkedHashMap<String, String>();
        links.forEach((id, l) -> result.put(id, l.status()));
        return result;
    }

    public String status(String connection) {
        var link = links.get(connection);
        return link == null ? null : link.status();
    }

    public void close() {
        links.values().forEach(Link::close);
        links.clear();
    }

    private record Delivery(DirectWire.Bytes data, Instant time, boolean reliable) {}

    private static final class Side implements AutoCloseable {
        final DirectWire.FecReader fec = new DirectWire.FecReader();
        final DirectWire.Reliable reliable = new DirectWire.Reliable();
        final DirectWire.Frames frames = new DirectWire.Frames();
        final Inflater inflater = new Inflater();
        final ArrayDeque<Delivery> waiting = new ArrayDeque<>();
        final ArrayDeque<Delivery> unreliable = new ArrayDeque<>();
        final Map<String, String> requests = new HashMap<>();
        DirectWire.Rc4 cipher;
        int phase;
        long index;
        long buffered;
        final List<DirectWire.Evidence> transformEvidence = new ArrayList<>();

        void enqueue(DirectWire.Bytes data, Instant time, boolean reliable) throws IOException {
            DirectWire.require(
                    buffered + data.bytes().length <= DirectWire.LIMIT,
                    "Waiting for key: buffering limit");
            if (reliable) waiting.add(new Delivery(data, time, true));
            else unreliable.addLast(new Delivery(data, time, false));
            buffered += data.bytes().length;
        }

        public void close() {
            inflater.end();
        }
    }

    private static final class Link implements AutoCloseable {
        TrafficContext context;
        Instant time;
        DirectWire.Fec fec;
        final EnumMap<Direction, Side> sides = new EnumMap<>(Direction.class);
        String failure, seed, seedRequest, instance, avatar;
        DirectLinkKey key;
        int frames;
        final Map<Long, TransportEvidence> pendingPackets = new LinkedHashMap<>();
        final List<TransportEvidence> foldedPackets = new ArrayList<>();

        Link(TrafficContext context) {
            this.context = context;
            for (var d : Direction.values()) sides.put(d, new Side());
        }

        void fail(Exception ex) {
            failure = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
        }

        String status() {
            String prefix = "MH KCP (magic heuristic) · ";
            if (failure != null) return prefix + "Stopped: " + failure;
            boolean gaps =
                    sides.values().stream()
                            .anyMatch(
                                    s ->
                                            s.reliable.incomplete()
                                                    || s.fec.pending() > 0
                                                    || s.frames.incomplete());
            boolean waiting = sides.values().stream().anyMatch(s -> !s.waiting.isEmpty());
            return prefix
                    + frames
                    + " RPCs"
                    + (gaps ? " · incomplete transport/frame range" : "")
                    + (waiting
                            ? (key == null
                                            ? " · waiting for matching direct key/handshake"
                                            : " · waiting for handshake order")
                                    + " · "
                                    + sides.values().stream().mapToInt(s -> s.waiting.size()).sum()
                                    + " assembled deliveries / "
                                    + sides.values().stream().mapToLong(s -> s.buffered).sum()
                                    + " bytes queued"
                            : "")
                    + (fec != null && fec.codec() != 8
                            ? " · OpenFEC recovery unsupported (original symbols only)"
                            : "");
        }

        DirectLinkKey select() throws IOException {
            if (seed == null || instance == null || avatar == null) return null;
            var candidates =
                    context.directKeys().stream()
                            .filter(
                                    k ->
                                            k.matches(context)
                                                    && seed.equals(k.seed())
                                                    && instance.equals(k.instance_uid())
                                                    && avatar.equals(k.avatar_id()))
                            .distinct()
                            .toList();
            DirectWire.require(
                    candidates.size() <= 1, "Ambiguous direct keys for seed/instance/avatar");
            return candidates.isEmpty() ? null : candidates.getFirst();
        }

        List<Output> run() {
            var out = new ArrayList<Output>();
            if (failure != null) return out;
            try {
                boolean progress;
                do {
                    progress = false;
                    for (var direction : Direction.values()) {
                        Side s = sides.get(direction),
                                opposite =
                                        sides.get(
                                                direction == Direction.C2S
                                                        ? Direction.S2C
                                                        : Direction.C2S);
                        var queue = s.unreliable.isEmpty() ? s.waiting : s.unreliable;
                        if (queue.isEmpty()) continue;
                        var delivery = queue.peek();
                        boolean compressed = delivery.reliable && s.phase > 0;
                        boolean encrypted =
                                compressed && (direction == Direction.S2C || s.phase > 1);
                        if (delivery.reliable
                                && direction == Direction.S2C
                                && s.phase == 0
                                && seedRequest == null) continue;
                        if (encrypted) {
                            if (key == null) key = select();
                            if (key == null) continue;
                            if (s.cipher == null)
                                s.cipher = new DirectWire.Rc4(HexFormat.of().parseHex(key.key()));
                        }
                        byte[] data = delivery.data.bytes();
                        if (encrypted) data = s.cipher.apply(data);
                        if (compressed) {
                            s.transformEvidence.add(delivery.data.evidence());
                            data = DirectWire.inflate(s.inflater, data);
                        }
                        var evidence =
                                compressed
                                        ? DirectWire.Evidence.merge(s.transformEvidence)
                                        : delivery.data.evidence();
                        var reader = delivery.reliable ? s.frames : new DirectWire.Frames();
                        var parsed = reader.accept(new DirectWire.Bytes(data, evidence));
                        if (compressed && data.length > 0) s.transformEvidence.clear();
                        if (!delivery.reliable)
                            DirectWire.require(!reader.incomplete(), "Partial unreliable frame");
                        boolean boundary =
                                delivery.reliable
                                        && (s.phase == 0
                                                || direction == Direction.C2S && s.phase == 1);
                        if (boundary)
                            DirectWire.require(
                                    parsed.size() == 1 && !reader.incomplete(),
                                    "Handshake differs from verified delivery-boundary model");
                        for (var frame : parsed) {
                            DirectRpc.Envelope rpc = null;
                            try {
                                rpc = DirectRpc.parse(frame.bytes());
                            } catch (IOException | RuntimeException malformed) {
                                if (boundary) throw malformed;
                            }
                            String replyTo = null;
                            if (rpc != null && rpc.kind() == 1 && rpc.requestId() != null) {
                                DirectWire.require(
                                        s.requests.size() < 4096, "Pending direct request limit");
                                s.requests.put(rpc.requestId(), rpc.method());
                            }
                            if (rpc != null && rpc.kind() == 2)
                                replyTo = opposite.requests.remove(rpc.requestId());
                            if (boundary && s.phase == 0) {
                                if (direction == Direction.C2S) {
                                    DirectWire.require(
                                            "request_seed".equals(rpc.method())
                                                    && rpc.requestId() != null,
                                            "Missing initial request_seed");
                                    seedRequest = rpc.requestId();
                                } else {
                                    DirectWire.require(
                                            "request_seed".equals(replyTo)
                                                    && seedRequest.equals(rpc.requestId()),
                                            "Unmatched seed reply");
                                    DirectWire.require(
                                            success(rpc.arguments()), "Seed request failed");
                                    seed = DirectRpc.identity(DirectRpc.at(rpc.arguments(), 1));
                                }
                            } else if (boundary) {
                                DirectWire.require(
                                        "check_seed".equals(rpc.method()),
                                        "Missing clear compressed check_seed");
                                instance = DirectRpc.identity(DirectRpc.at(rpc.arguments(), 1));
                                avatar = DirectRpc.identity(DirectRpc.at(rpc.arguments(), 2));
                            }
                            if (rpc != null && key != null && "bind_entity".equals(rpc.method())) {
                                DirectWire.require(
                                        key.server_entity()
                                                        .equals(
                                                                DirectRpc.identity(
                                                                        DirectRpc.at(
                                                                                rpc.arguments(),
                                                                                0)))
                                                && key.avatar_id()
                                                        .equals(
                                                                DirectRpc.identity(
                                                                        DirectRpc.at(
                                                                                rpc.arguments(),
                                                                                1)))
                                                && key.instance_uid()
                                                        .equals(
                                                                DirectRpc.identity(
                                                                        DirectRpc.at(
                                                                                rpc.arguments(),
                                                                                3)))
                                                && Integer.toString(key.channel())
                                                        .equals(
                                                                DirectRpc.identity(
                                                                        DirectRpc.at(
                                                                                rpc.arguments(),
                                                                                5))),
                                        "Direct binding/key identity mismatch");
                            }
                            var annotation =
                                    key != null
                                            ? key
                                            : context.directKeys().size() == 1
                                                    ? context.directKeys().getFirst()
                                                    : null;
                            var metadata =
                                    new DirectMetadata(
                                            s.index++,
                                            delivery.reliable,
                                            encrypted,
                                            compressed,
                                            seed,
                                            annotation == null ? null : annotation.direct_type(),
                                            annotation == null ? null : annotation.channel(),
                                            instance,
                                            avatar,
                                            annotation == null ? null : annotation.server_entity(),
                                            replyTo,
                                            frame.evidence(),
                                            null);
                            out.add(
                                    new Output(
                                            context.connection(),
                                            direction,
                                            delivery.time,
                                            frame.bytes(),
                                            metadata));
                            frames++;
                        }
                        if (delivery.reliable) s.phase++;
                        queue.remove();
                        s.buffered -= delivery.data.bytes().length;
                        progress = true;
                    }
                } while (progress);
            } catch (IOException | RuntimeException ex) {
                fail(ex);
            }
            var pending = new HashSet<Long>();
            for (var side : sides.values()) {
                pending.addAll(side.fec.pendingRecords());
                pending.addAll(side.reliable.pendingRecords());
                pending.addAll(side.frames.pendingRecords());
                for (var delivery : side.waiting)
                    pending.addAll(delivery.data.evidence().records());
                for (var delivery : side.unreliable)
                    pending.addAll(delivery.data.evidence().records());
                for (var evidence : side.transformEvidence) pending.addAll(evidence.records());
            }
            // A complete verified range accounts for ACK/control, redundant shards and
            // retransmissions too. A gap, missing key, partial frame or parse failure keeps
            // newly received traffic in the ordinary log until it can be accounted for.
            if (failure == null && frames > 0 && pending.isEmpty()) {
                foldedPackets.addAll(pendingPackets.values());
                pendingPackets.clear();
            }
            return out.stream()
                    .map(
                            message ->
                                    new Output(
                                            message.connection(),
                                            message.direction(),
                                            message.time(),
                                            message.frame(),
                                            message.metadata().folded(pending)))
                    .toList();
        }

        boolean success(org.msgpack.value.Value args) {
            var error = DirectRpc.at(args, 0);
            return error != null
                    && (error.isNilValue()
                            || "".equals(DirectRpc.identity(error))
                            || "0".equals(DirectRpc.identity(error)));
        }

        public void close() {
            sides.values().forEach(Side::close);
        }
    }
}
