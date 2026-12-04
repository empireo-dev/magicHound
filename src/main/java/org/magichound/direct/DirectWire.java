package org.magichound.direct;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Passive, subsystem-independent MH/KCP primitives. Never sends ACKs or guesses past gaps. */
public final class DirectWire {
    public static final int LIMIT = 16 * 1024 * 1024;
    static final int[][] SIZES = {
        {984},
        {984, 248},
        {984, 616, 248},
        {984, 736, 488, 248},
        {984, 800, 616, 432, 248},
        {984, 832, 688, 536, 392, 248},
        {984, 856, 736, 616, 496, 368, 248},
        {984, 872, 768, 664, 560, 456, 352, 248}
    };

    public static long u32(byte[] b, int p) {
        return Integer.toUnsignedLong(
                (b[p] & 255)
                        | ((b[p + 1] & 255) << 8)
                        | ((b[p + 2] & 255) << 16)
                        | (b[p + 3] << 24));
    }

    public record Fec(int codec, int data, int repair, int grade) {
        public static Fec options(long word) {
            return new Fec(
                    (int) (word >> 8) & 15,
                    (int) (word >> 12) & 31,
                    (int) (word >> 17) & 31,
                    (int) (word >> 22) & 7);
        }
    }

    public record Evidence(List<Long> records, List<Long> sequences, boolean recovered) {
        static Evidence packet(long record) {
            return new Evidence(List.of(record), List.of(), false);
        }

        static Evidence merge(Collection<Evidence> items) {
            var records = new TreeSet<Long>();
            var sequences = new LinkedHashSet<Long>();
            boolean recovered = false;
            for (var i : items) {
                records.addAll(i.records);
                sequences.addAll(i.sequences);
                recovered |= i.recovered;
            }
            return new Evidence(List.copyOf(records), List.copyOf(sequences), recovered);
        }
    }

    public record Bytes(byte[] bytes, Evidence evidence) {}

    public record Segment(
            int command, int fragment, long sequence, byte[] payload, Evidence evidence) {}

    public static List<Segment> segments(Bytes bundle) throws IOException {
        var out = new ArrayList<Segment>();
        byte[] b = bundle.bytes;
        for (int p = 0; p < b.length; ) {
            require(b.length - p >= 24, "Truncated KCP header");
            int cmd = b[p + 4] & 255;
            require(cmd >= 0x51 && cmd <= 0x57, "Unsupported KCP command");
            long size = cmd == 0x56 ? 0 : u32(b, p + 20);
            require(size <= b.length - p - 24, "Truncated KCP payload");
            require(cmd != 0x55 || size % 4 == 0, "Partial batched ACK");
            long sn = u32(b, p + 12);
            out.add(
                    new Segment(
                            cmd,
                            b[p + 5] & 255,
                            sn,
                            Arrays.copyOfRange(b, p + 24, p + 24 + (int) size),
                            new Evidence(
                                    bundle.evidence.records,
                                    List.of(sn),
                                    bundle.evidence.recovered)));
            p += 24 + (int) size;
        }
        return out;
    }

    static final class Group {
        final Fec config;
        final int length, size, index;
        final byte[][] symbols;
        final List<Evidence> evidence = new ArrayList<>();
        boolean emitted;

        Group(Fec config, int length, int size, int index) {
            this.config = config;
            this.length = length;
            this.size = size;
            this.index = index;
            symbols = new byte[config.data + config.repair][];
        }

        Bytes add(int id, byte[] symbol, Evidence source) throws IOException {
            require(
                    symbols[id] == null || Arrays.equals(symbols[id], symbol),
                    "Conflicting FEC symbol");
            if (symbols[id] == null) evidence.add(source);
            symbols[id] = symbol;
            int missing = 0, absent = -1;
            for (int i = 0; i < config.data; i++)
                if (symbols[i] == null) {
                    missing++;
                    absent = i;
                }
            boolean recovered = false;
            byte[][] data = symbols.clone();
            if (missing > 0) {
                if (config.codec != 8
                        || config.repair != 1
                        || missing != 1
                        || data[config.data] == null) return null;
                byte[] restored = data[config.data].clone();
                for (int i = 0; i < config.data; i++) if (i != absent) xor(restored, data[i]);
                data[absent] = restored;
                recovered = true;
            }
            if (config.codec == 8 && config.repair == 1 && data[config.data] != null) {
                byte[] parity = new byte[size];
                for (int i = 0; i < config.data; i++) xor(parity, data[i]);
                require(Arrays.equals(parity, data[config.data]), "FEC parity mismatch");
            }
            if (emitted) return null;
            emitted = true;
            var buffer = new ByteArrayOutputStream();
            for (int i = 0; i < config.data; i++) buffer.writeBytes(data[i]);
            var merged = Evidence.merge(evidence);
            return new Bytes(
                    Arrays.copyOf(buffer.toByteArray(), length),
                    new Evidence(merged.records, List.of(), recovered));
        }
    }

    /** Bounded extended group numbering: allows 16-bit wrap, rejects ambiguous ancient shards. */
    public static final class FecReader {
        private final TreeMap<Long, Group> groups = new TreeMap<>();
        private Long newest;

        public Bytes accept(byte[] b, Fec config, long record) throws IOException {
            require(config != null, "FEC negotiation missing");
            require(b.length >= 10, "Truncated FEC header");
            long word = u32(b, 6);
            int id = (int) (word >> 16) & 63, index = (int) (word >> 22) & 7;
            require(word >> 25 == 0, "Unsupported FEC header bits");
            require(
                    config.data > 0
                            && config.data + config.repair <= 64
                            && index < SIZES[config.grade].length,
                    "Invalid FEC configuration");
            int size = SIZES[config.grade][index], length = ((b[4] & 127) << 8) | (b[5] & 255);
            require(
                    length > 0
                            && length <= config.data * size
                            && id < config.data + config.repair
                            && b.length - 10 <= size,
                    "Invalid FEC symbol size");
            long group = word & 65535;
            if (newest != null) group = newest + (short) ((group - (newest & 65535)) & 65535);
            if (newest == null || group > newest) newest = group;
            require(group >= newest - 2048, "FEC shard outside retained window");
            while (!groups.isEmpty() && groups.firstKey() < newest - 2048) groups.pollFirstEntry();
            Group g = groups.computeIfAbsent(group, k -> new Group(config, length, size, index));
            require(
                    g.length == length
                            && g.size == size
                            && g.index == index
                            && g.config.equals(config),
                    "Conflicting FEC metadata");
            return g.add(
                    id,
                    Arrays.copyOfRange(Arrays.copyOf(b, 10 + size), 10, 10 + size),
                    Evidence.packet(record));
        }

        public int pending() {
            return (int) groups.values().stream().filter(g -> !g.emitted).count();
        }

        public Set<Long> pendingRecords() {
            var result = new HashSet<Long>();
            for (var group : groups.values())
                if (!group.emitted) for (var e : group.evidence) result.addAll(e.records());
            return result;
        }
    }

    static void xor(byte[] a, byte[] b) {
        for (int i = 0; i < a.length; i++) a[i] ^= b[i];
    }

    public static final class Reliable {
        private final Map<Long, Segment> pending = new HashMap<>();
        private final LinkedHashMap<Long, Segment> seen = new LinkedHashMap<>();
        private final ByteArrayOutputStream fragments = new ByteArrayOutputStream();
        private final List<Evidence> evidence = new ArrayList<>();
        private long next;
        private Integer fragment;
        private long retained, seenBytes;

        public List<Bytes> accept(Segment s) throws IOException {
            var out = new ArrayList<Bytes>();
            if (s.command != 0x51) return out;
            Segment old =
                    pending.containsKey(s.sequence)
                            ? pending.get(s.sequence)
                            : seen.get(s.sequence);
            if (old != null) {
                require(
                        old.fragment == s.fragment && Arrays.equals(old.payload, s.payload),
                        "Conflicting KCP retransmission");
                return out;
            }
            long distance = (s.sequence - next) & 0xffffffffL;
            if (distance >= 0x80000000L)
                return out; // already delivered outside bounded duplicate history
            require(distance < 65536, "KCP sequence gap exceeds window");
            require(retained + s.payload.length + fragments.size() <= LIMIT, "KCP buffering limit");
            pending.put(s.sequence, s);
            seen.put(s.sequence, s);
            retained += s.payload.length;
            seenBytes += s.payload.length;
            while (seen.size() > 4096 || seenBytes > LIMIT) {
                var removed = seen.remove(seen.keySet().iterator().next());
                seenBytes -= removed.payload.length;
            }
            while ((s = pending.remove(next)) != null) {
                retained -= s.payload.length;
                require(
                        fragment == null || fragment == s.fragment,
                        "Invalid KCP fragment countdown");
                fragments.writeBytes(s.payload);
                evidence.add(s.evidence);
                fragment = s.fragment - 1;
                next = (next + 1) & 0xffffffffL;
                if (s.fragment == 0) {
                    out.add(new Bytes(fragments.toByteArray(), Evidence.merge(evidence)));
                    fragments.reset();
                    evidence.clear();
                    fragment = null;
                }
            }
            return out;
        }

        public boolean incomplete() {
            return !pending.isEmpty() || fragments.size() > 0;
        }

        public Set<Long> pendingRecords() {
            var result = new HashSet<Long>();
            for (var segment : pending.values()) result.addAll(segment.evidence.records());
            for (var item : evidence) result.addAll(item.records());
            return result;
        }
    }

    public static final class Frames {
        private byte[] pending = new byte[0];
        private final List<Evidence> evidence = new ArrayList<>();

        public List<Bytes> accept(Bytes input) throws IOException {
            require(
                    (long) pending.length + input.bytes.length <= LIMIT + 4L,
                    "Frame buffering limit");
            int old = pending.length;
            pending = Arrays.copyOf(pending, old + input.bytes.length);
            System.arraycopy(input.bytes, 0, pending, old, input.bytes.length);
            evidence.add(input.evidence);
            var out = new ArrayList<Bytes>();
            int p = 0;
            while (pending.length - p >= 4) {
                long n = u32(pending, p);
                require(n > 0 && n <= LIMIT, "Invalid direct frame length");
                if (n > pending.length - p - 4) break;
                out.add(
                        new Bytes(
                                Arrays.copyOfRange(pending, p, p + 4 + (int) n),
                                Evidence.merge(evidence)));
                p += 4 + (int) n;
            }
            pending = Arrays.copyOfRange(pending, p, pending.length);
            if (pending.length == 0) evidence.clear();
            return out;
        }

        public boolean incomplete() {
            return pending.length != 0;
        }

        public Set<Long> pendingRecords() {
            var result = new HashSet<Long>();
            for (var item : evidence) result.addAll(item.records());
            return result;
        }
    }

    public static final class Rc4 {
        private final int[] s = new int[256];
        private int i, j;

        public Rc4(byte[] key) {
            if (key.length == 0) throw new IllegalArgumentException("Empty RC4 key");
            int j = 0;
            for (int i = 0; i < 256; i++) s[i] = i;
            for (int i = 0; i < 256; i++) {
                j = (j + s[i] + (key[i % key.length] & 255)) & 255;
                int t = s[i];
                s[i] = s[j];
                s[j] = t;
            }
        }

        public byte[] apply(byte[] input) {
            byte[] out = input.clone();
            for (int p = 0; p < out.length; p++) {
                i = (i + 1) & 255;
                j = (j + s[i]) & 255;
                int t = s[i];
                s[i] = s[j];
                s[j] = t;
                out[p] ^= (byte) s[(s[i] + s[j]) & 255];
            }
            return out;
        }
    }

    public static byte[] inflate(Inflater inflater, byte[] input) throws IOException {
        require(inflater.needsInput(), "Unconsumed compressed bytes");
        inflater.setInput(input);
        var out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        try {
            while (!inflater.needsInput()) {
                int n = inflater.inflate(buffer);
                out.write(buffer, 0, n);
                require(out.size() <= LIMIT, "Inflated delivery limit");
                require(
                        !inflater.finished() && !inflater.needsDictionary(),
                        "Unsupported zlib boundary/dictionary");
                require(n > 0 || inflater.needsInput(), "Inflater made no progress");
            }
        } catch (DataFormatException ex) {
            throw new IOException("Invalid direct zlib stream (key or capture mismatch)", ex);
        }
        return out.toByteArray();
    }

    static void require(boolean valid, String message) throws IOException {
        if (!valid) throw new IOException(message);
    }
}
