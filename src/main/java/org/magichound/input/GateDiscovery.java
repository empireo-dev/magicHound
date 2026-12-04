package org.magichound.input;

import org.magichound.gate.Direction;
import org.magichound.gate.GateFrameReader;

import java.io.*;
import java.nio.*;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;

/** Bounded pre-discovery buffer. Only process-owned, verified Gate handshakes reach the decoder. */
public final class GateDiscovery implements AutoCloseable {
    public record Status(String connection, String remote, String state, Long seed, boolean key) {}

    private final GateKeyLog keys;
    private final ReadableStream.Sink sink;
    private final Consumer<Status> status;
    private final Map<String, Candidate> flows = new LinkedHashMap<>();
    private Set<ProcessConnectionWatcher.Endpoint> owners = Set.of();
    private long buffered;
    private final Set<String> reportedMidstream = new HashSet<>();

    public GateDiscovery(GateKeyLog keys, ReadableStream.Sink sink, Consumer<Status> status) {
        this.keys = keys;
        this.sink = sink;
        this.status = status;
    }

    public void owners(ProcessConnectionWatcher.Snapshot snapshot) throws Exception {
        // Current sockets only: an old tuple must not authorize a reused connection.
        owners = new HashSet<>(snapshot.current());
        for (var flow : flows.values()) claim(flow);
    }

    private void claim(Candidate c) throws Exception {
        if (c.owned || c.rejected) return;
        if (owners.stream()
                .noneMatch(
                        e ->
                                e.protocol().equals("TCP")
                                        && TrafficCapture.endpoint(e.local(), c.local, false)
                                        && TrafficCapture.endpoint(e.remote(), c.remote, false)))
            return;
        c.owned = true;
        var pending = new ArrayList<>(c.packets);
        buffered -= c.buffered;
        c.buffered = 0;
        c.packets.clear();
        for (var packet : pending) process(c, packet);
    }

    public void accept(WiresharkCapture.Packet packet) throws Exception {
        var c = flows.get(packet.stream());
        if (c == null) {
            if (flows.size() >= 1024) return;
            // SYN without ACK identifies the initiator and captures the start of its stream.
            if ((packet.flags() & 0x12) != 0x02) {
                if (packet.bytes().length > 0
                        && reportedMidstream.size() < 1024
                        && !reportedMidstream.contains(packet.stream())
                        && flows.values().stream().noneMatch(flow -> flow.transport != null)
                        && owners.stream()
                                .anyMatch(
                                        e ->
                                                (e.local().equals(packet.source())
                                                                && e.remote()
                                                                        .equals(
                                                                                packet
                                                                                        .destination()))
                                                        || (e.local().equals(packet.destination())
                                                                && e.remote()
                                                                        .equals(
                                                                                packet
                                                                                        .source())))) {
                    reportedMidstream.add(packet.stream());
                    status.accept(
                            new Status(
                                    packet.stream(),
                                    "",
                                    "Connection already open — reconnect the game to capture its"
                                            + " handshake",
                                    null,
                                    false));
                }
                return;
            }
            c = new Candidate(packet.stream(), packet.source(), packet.destination());
            flows.put(c.id, c);
        }
        c.touched = System.nanoTime();
        claim(c);
        if (c.rejected) return;
        if (!c.owned) {
            if (c.buffered + packet.bytes().length > 2 * 1024 * 1024
                    || buffered > 32L * 1024 * 1024
                    || c.packets.size() >= 4096) {
                reject(c);
                return;
            }
            c.packets.add(packet);
            c.buffered += packet.bytes().length;
            buffered += packet.bytes().length;
        } else process(c, packet);
    }

    private void process(Candidate c, WiresharkCapture.Packet p) throws Exception {
        if (c.rejected) return;
        var direction = p.source().equals(c.local) ? Direction.C2S : Direction.S2C;
        try {
            if (p.expectedLength() != p.bytes().length)
                throw new IOException("Incomplete TCP payload (raw bytes retained)");
            c.readers
                    .get(direction)
                    .segment(
                            p.sequence(),
                            (p.flags() & 2) != 0,
                            p.bytes(),
                            bytes -> {
                                if (c.transport != null)
                                    c.transport.accept(
                                            direction, bytes, (d, b) -> emit(c, d, p.time(), b));
                                else {
                                    c.pending.add(new InputChunk(c.id, direction, p.time(), bytes));
                                    c.pendingSize += bytes.length;
                                    if (c.pendingSize > 2 * 1024 * 1024)
                                        throw new IOException("Handshake buffer exceeded");
                                    var probe = c.probes.get(direction);
                                    if (probe.size() < 64)
                                        probe.write(
                                                bytes,
                                                0,
                                                Math.min(bytes.length, 64 - probe.size()));
                                    if (handshake(c.probes.get(Direction.C2S).toByteArray(), false)
                                            && handshake(
                                                    c.probes.get(Direction.S2C).toByteArray(),
                                                    true)) {
                                        c.transport = new GateTransport(keys, null);
                                        for (var chunk : c.pending) {
                                            c.transport.accept(
                                                    chunk.direction(),
                                                    chunk.bytes(),
                                                    (d, b) -> emit(c, d, chunk.time(), b));
                                        }
                                        c.pending.clear();
                                        c.pendingSize = 0;
                                        report(c);
                                    }
                                }
                            });
            if ((p.flags() & 5) != 0 && c.transport != null) {
                c.closed = true;
                status.accept(
                        new Status(
                                c.id,
                                c.remote,
                                "Gate connection closed",
                                c.transport.seed(),
                                c.transport.keyResolved()));
            }
        } catch (IOException | IllegalStateException invalid) {
            if (c.transport != null)
                status.accept(
                        new Status(
                                c.id,
                                c.remote,
                                "Gate capture error: "
                                        + invalid.getMessage()
                                        + " — reconnect the game",
                                c.transport.seed(),
                                c.transport.keyResolved()));
            reject(c);
        }
    }

    private void emit(Candidate c, Direction d, Instant time, byte[] bytes) throws Exception {
        c.frames.get(d).accept(bytes, frame -> c.completed++);
        sink.accept(new InputChunk(c.id, d, time, bytes));
    }

    /** A verified Gate stream with no captured bytes still awaiting assembly. */
    public boolean settled(String connection) {
        var c = flows.get(connection);
        return c != null
                && !c.rejected
                && c.transport != null
                && c.completed > 0
                && !c.transport.incomplete()
                && c.readers.values().stream().noneMatch(TcpReassembler::incomplete)
                && c.frames.values().stream().noneMatch(GateFrameReader::incomplete);
    }

    private static boolean handshake(byte[] bytes, boolean reply) throws IOException {
        if (bytes.length < 6) return false;
        var b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int length = b.getInt();
        int op = Short.toUnsignedInt(b.getShort());
        if (op != 0 || (reply ? length < 4 || length > 13 : length != 2))
            throw new IOException("Not a Gate handshake");
        if (bytes.length < length + 4) return false;
        if (!reply) return true;
        var input = com.google.protobuf.CodedInputStream.newInstance(bytes, 6, length - 2);
        if (input.readTag() != 8) throw new IOException("Not a Gate seed reply");
        input.readInt64();
        if (!input.isAtEnd()) throw new IOException("Invalid seed reply");
        return true;
    }

    public void tick() throws Exception {
        long now = System.nanoTime();
        for (var iterator = flows.values().iterator(); iterator.hasNext(); ) {
            var c = iterator.next();
            long age = now - c.touched;
            if ((c.transport == null && age > 15_000_000_000L)
                    || (c.closed && age > 5_000_000_000L)) {
                buffered -= c.buffered;
                if (c.transport != null) c.transport.close();
                iterator.remove();
                continue;
            }
            if (c.transport != null && !c.rejected) {
                try {
                    c.transport.refresh();
                    if (!c.closed) report(c);
                } catch (IOException | IllegalStateException ex) {
                    status.accept(
                            new Status(
                                    c.id,
                                    c.remote,
                                    "Gate capture error: " + ex.getMessage(),
                                    c.transport.seed(),
                                    false));
                    reject(c);
                }
            }
        }
    }

    private void report(Candidate c) {
        status.accept(
                new Status(
                        c.id,
                        c.remote,
                        c.transport.keyResolved()
                                ? "Decoding Gate messages"
                                : "Gate detected — waiting for session key on UDP 52000",
                        c.transport.seed(),
                        c.transport.keyResolved()));
    }

    private void reject(Candidate c) {
        buffered -= c.buffered;
        c.buffered = 0;
        c.packets.clear();
        c.pending.clear();
        c.readers.clear();
        c.probes.clear();
        if (c.transport != null) c.transport.close();
        c.transport = null;
        c.rejected = true;
    }

    @Override
    public void close() {
        for (var c : flows.values()) if (c.transport != null) c.transport.close();
        flows.clear();
        buffered = 0;
    }

    private static final class Candidate {
        final String id, local, remote;
        final List<WiresharkCapture.Packet> packets = new ArrayList<>();
        final List<InputChunk> pending = new ArrayList<>();
        final EnumMap<Direction, TcpReassembler> readers = new EnumMap<>(Direction.class);
        final EnumMap<Direction, ByteArrayOutputStream> probes = new EnumMap<>(Direction.class);
        final EnumMap<Direction, GateFrameReader> frames = new EnumMap<>(Direction.class);
        long completed;
        int buffered, pendingSize;
        boolean owned, rejected, closed;
        long touched = System.nanoTime();
        GateTransport transport;

        Candidate(String id, String local, String remote) {
            this.id = id;
            this.local = local;
            this.remote = remote;
            for (var d : Direction.values()) {
                readers.put(d, new TcpReassembler());
                frames.put(d, new GateFrameReader());
                probes.put(d, new ByteArrayOutputStream());
            }
        }
    }
}
