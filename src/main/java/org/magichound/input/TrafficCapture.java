package org.magichound.input;

import org.magichound.gate.Direction;

import java.net.InetAddress;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;

/** Attribute traffic before protocol recognition. Unknown protocols never enter a Gate parser. */
public final class TrafficCapture implements AutoCloseable {
    private final GateDiscovery gate;
    private final GateKeyLog keys;
    private final RawTraffic.Sink sink;
    private final String executable;
    private final Consumer<String> warning;
    private final Map<String, Flow> flows = new LinkedHashMap<>();
    private List<ProcessConnectionWatcher.Endpoint> owners = List.of();
    private long buffered;

    public TrafficCapture(
            Path executable,
            GateKeyLog keys,
            ReadableStream.Sink readable,
            RawTraffic.Sink sink,
            Consumer<GateDiscovery.Status> status,
            Consumer<String> warning) {
        this.executable = executable.toString();
        this.keys = keys;
        this.sink = sink;
        this.warning = warning;
        gate =
                new GateDiscovery(
                        keys,
                        readable,
                        s -> {
                            var flow = flows.get(s.connection());
                            if (flow != null && flow.context != null && s.seed() != null)
                                flow.context = flow.context.gate(s.seed(), key(s.seed()));
                            status.accept(s);
                        });
    }

    private String key(Long seed) {
        return seed == null
                ? null
                : keys.keyForSeed(seed).map(HexFormat.of()::formatHex).orElse(null);
    }

    public void owners(ProcessConnectionWatcher.Snapshot snapshot) throws Exception {
        owners = snapshot.current();
        gate.owners(snapshot);
        for (var flow : flows.values()) claim(flow);
    }

    public void accept(WiresharkCapture.Packet packet) throws Exception {
        var flow = flows.get(packet.stream());
        if (flow == null) {
            if (flows.size() >= 4096) {
                warning.accept("Capture buffer full: some connections could not be attributed");
                return;
            }
            flow = new Flow(packet);
            flows.put(packet.stream(), flow);
        }
        flow.touched = System.nanoTime();
        flow.lastTime = packet.time();
        // UDP has no close marker. Revalidate ownership on every datagram so a reused local
        // binding cannot keep authorizing traffic from another process.
        if (flow.context != null
                && packet.protocol().equals("UDP")
                && owners.stream()
                        .noneMatch(
                                e ->
                                        e.protocol().equals("UDP")
                                                && e.pid()
                                                        == flows.get(packet.stream()).context.pid()
                                                && matches(e, packet) != null)) {
            flow.context = null;
        }
        claim(flow);
        if (flow.context != null) deliver(flow, packet);
        else {
            if (flow.pending.size() >= 4096
                    || flow.size + packet.bytes().length + 128 > 2 * 1024 * 1024
                    || buffered + packet.bytes().length + 128 > 32L * 1024 * 1024) {
                if (!flow.overflow)
                    warning.accept("Ownership buffer full: early traffic may be missing");
                flow.overflow = true;
                return;
            }
            flow.pending.add(packet);
            flow.size += packet.bytes().length + 128;
            buffered += packet.bytes().length + 128;
        }
    }

    private void claim(Flow flow) throws Exception {
        if (flow.context != null) return;
        for (var owner : owners) {
            Direction d = matches(owner, flow.first);
            if (d == null) continue;
            var p = flow.first;
            flow.context =
                    new TrafficContext(
                            p.stream(),
                            p.protocol(),
                            d == Direction.C2S ? p.source() : p.destination(),
                            d == Direction.C2S ? p.destination() : p.source(),
                            owner.pid(),
                            executable,
                            "Unknown",
                            null,
                            null);
            var pending = new ArrayList<>(flow.pending);
            flow.pending.clear();
            buffered -= flow.size;
            flow.size = 0;
            for (var packet : pending) deliver(flow, packet);
            return;
        }
    }

    private void deliver(Flow flow, WiresharkCapture.Packet p) throws Exception {
        publishContext(flow);
        var context = flow.context;
        var direction =
                endpoint(context.local(), p.source(), false) ? Direction.C2S : Direction.S2C;
        // Emit original bytes first, so failed protocol decoding cannot discard evidence.
        sink.accept(
                new RawTraffic(
                        context,
                        direction,
                        p.time(),
                        p.bytes(),
                        p.sequence(),
                        p.acknowledgement(),
                        p.flags(),
                        p.networkInterface(),
                        p.expectedLength()));
        if (p.protocol().equals("TCP")) gate.accept(p);
        publishContext(flow);
    }

    private void publishContext(Flow flow) throws Exception {
        if (flow.context == null) return;
        if (flow.context.gateSeed() != null)
            flow.context = flow.context.gate(flow.context.gateSeed(), key(flow.context.gateSeed()));
        var matched = new ArrayList<>(flow.context.directKeys());
        for (var direct : keys.directKeys()) {
            if (eligible(flow, direct)
                    && flows.values().stream().filter(f -> eligible(f, direct)).count() == 1
                    && !matched.contains(direct)) matched.add(direct);
        }
        flow.context = flow.context.direct(matched);
        if (!flow.context.equals(flow.published)) {
            sink.context(flow.context);
            flow.published = flow.context;
        }
    }

    private static boolean eligible(Flow flow, DirectLinkKey key) {
        return flow.context != null
                && key.matches(flow.context)
                && !key.timestamp().isBefore(flow.first.time().minusSeconds(2))
                && !key.timestamp().isAfter(flow.lastTime.plusSeconds(2));
    }

    public void tick() throws Exception {
        gate.tick();
        long now = System.nanoTime();
        for (var it = flows.values().iterator(); it.hasNext(); ) {
            var f = it.next();
            publishContext(f);
            if (now - f.touched > (f.context == null ? 15_000_000_000L : 300_000_000_000L)
                    && (f.context == null
                            || owners.stream()
                                    .noneMatch(
                                            e ->
                                                    e.pid() == f.context.pid()
                                                            && matches(e, f.first) != null))) {
                buffered -= f.size;
                it.remove();
            }
        }
    }

    static Direction matches(ProcessConnectionWatcher.Endpoint owner, WiresharkCapture.Packet p) {
        if (!owner.protocol().equals(p.protocol())) return null;
        boolean udp = p.protocol().equals("UDP");
        if (endpoint(owner.local(), p.source(), udp)
                && (udp || endpoint(owner.remote(), p.destination(), false))) return Direction.C2S;
        if (endpoint(owner.local(), p.destination(), udp)
                && (udp || endpoint(owner.remote(), p.source(), false))) return Direction.S2C;
        return null;
    }

    static boolean endpoint(String binding, String actual, boolean wildcard) {
        int b = binding.lastIndexOf(':'), a = actual.lastIndexOf(':');
        if (a < 0 || b < 0 || !binding.substring(b).equals(actual.substring(a))) return false;
        String bound = binding.substring(0, b), address = actual.substring(0, a);
        if (bound.equals(address)) return true;
        try {
            var left = InetAddress.getByName(bound);
            var right = InetAddress.getByName(address);
            return left.equals(right)
                    || (wildcard
                            && left.isAnyLocalAddress()
                            && left.getAddress().length == right.getAddress().length);
        } catch (java.net.UnknownHostException ignored) {
            return false;
        }
    }

    @Override
    public void close() {
        gate.close();
        flows.clear();
        buffered = 0;
    }

    private static final class Flow {
        final WiresharkCapture.Packet first;
        final List<WiresharkCapture.Packet> pending = new ArrayList<>();
        TrafficContext context, published;
        java.time.Instant lastTime;
        long touched = System.nanoTime();
        int size;
        boolean overflow;

        Flow(WiresharkCapture.Packet first) {
            this.first = first;
            lastTime = first.time();
        }
    }
}
