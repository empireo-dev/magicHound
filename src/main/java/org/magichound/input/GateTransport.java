package org.magichound.input;

import org.magichound.catalog.GateOperations;
import org.magichound.gate.Direction;
import org.magichound.gate.GateFrameReader;

import java.io.*;
import java.nio.*;
import java.util.*;
import java.util.zip.*;

/**
 * Turns one gateway connection's raw TCP application bytes into the readable Gate frame bytes the
 * decoder expects, using a shared RC4 session key from {@link GateKeyLog}. One instance per
 * connection; feed each direction's reassembled bytes in order.
 *
 * <p>Per direction: the plaintext handshake frames pass through unchanged; after the direction's
 * last clear frame the stream is RC4-decrypted; its first (uncompressed) frame is emitted as-is and
 * everything after it is one continuous zlib stream that is inflated. See {@code
 * gate-keylog-patch/SPEC.md}.
 */
public final class GateTransport implements AutoCloseable {
    @FunctionalInterface
    public interface Readable {
        void bytes(Direction direction, byte[] readable) throws Exception;
    }

    private static final int C2S_TERMINAL = ordinal("c2s", "session_key");
    private static final int S2C_TERMINAL = ordinal("s2c", "seed_reply");

    private static int ordinal(String direction, String name) {
        return GateOperations.ALL.stream()
                .filter(o -> o.direction().equals(direction) && o.name().equals(name))
                .findFirst()
                .orElseThrow()
                .ordinal();
    }

    private final GateKeyLog keys;
    private final String remoteHint;
    private final EnumMap<Direction, DirState> dirs = new EnumMap<>(Direction.class);
    private Long seed;
    private byte[] key;
    private boolean keyMissing;

    private record Pending(Direction direction, byte[] bytes, Readable output) {}

    private final Deque<Pending> pending = new ArrayDeque<>();
    private int pendingBytes;

    public GateTransport(GateKeyLog keys, String remoteHint) {
        this.keys = Objects.requireNonNull(keys);
        this.remoteHint = remoteHint;
    }

    public Long seed() {
        return seed;
    }

    public boolean keyResolved() {
        return key != null;
    }

    /** True when a direction became encrypted but no key could be found. */
    public boolean keyMissing() {
        return keyMissing;
    }

    /** True until all supplied bytes reach a frame/transform boundary. */
    public boolean incomplete() {
        if (!pending.isEmpty()) return true;
        for (var st : dirs.values()) {
            if (st.clear.size() != 0
                    || st.encRaw.size() != 0
                    || st.dec.size() != 0
                    || st.probe.size() != 0) return true;
            if (st.inflater != null
                    && !(st.inflater.finished() && st.inflater.getRemaining() == 0)
                    && !(st.inflater.needsInput() && st.compressedTail == 0x0000ffff)) return true;
        }
        return false;
    }

    private DirState state(Direction direction) {
        return dirs.computeIfAbsent(direction, d -> new DirState());
    }

    public void accept(Direction direction, byte[] raw, Readable out) throws Exception {
        var st = state(direction);
        if (!st.encrypted) {
            st.clear.write(raw);
            drainPlaintext(direction, st, out);
        } else {
            queue(direction, raw, out);
        }
        // Drain every encrypted direction: the seed (hence key) can resolve on
        // one direction after ciphertext has already buffered on the other.
        refresh();
    }

    /** A UDP key may arrive after the last captured packet. Drain without waiting for traffic. */
    public void refresh() throws Exception {
        resolveKey();
        if (key == null) return;
        // Preserve cross-direction arrival order when releasing traffic after a late key.
        while (!pending.isEmpty()) {
            var chunk = pending.removeFirst();
            pendingBytes -= chunk.bytes().length;
            var st = state(chunk.direction());
            st.encRaw.write(chunk.bytes());
            drainEncrypted(chunk.direction(), st, chunk.output());
        }
    }

    private void queue(Direction direction, byte[] bytes, Readable out) throws IOException {
        if (bytes.length == 0) return;
        if (pendingBytes + bytes.length > 8 * 1024 * 1024)
            throw new IOException("Waiting for session key exceeded the 8 MiB buffer");
        pending.addLast(new Pending(direction, bytes, out));
        pendingBytes += bytes.length;
    }

    public void finish() throws IOException {
        for (var entry : dirs.entrySet()) {
            var st = entry.getValue();
            if (st.encrypted && key == null) keyMissing = true;
        }
    }

    @Override
    public void close() {
        for (var state : dirs.values()) if (state.inflater != null) state.inflater.end();
        dirs.clear();
        pending.clear();
        pendingBytes = 0;
    }

    // --- plaintext handshake ---------------------------------------------------

    private void drainPlaintext(Direction direction, DirState st, Readable out) throws Exception {
        int terminal = direction == Direction.C2S ? C2S_TERMINAL : S2C_TERMINAL;
        while (true) {
            byte[] buf = st.clear.toByteArray();
            int frameLen = frameLength(buf, 0);
            if (frameLen < 0) return; // need more bytes
            byte[] frame = Arrays.copyOfRange(buf, 0, frameLen);
            int op =
                    Short.toUnsignedInt(
                            ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN).getShort(4));
            emit(direction, frame, out);
            if (direction == Direction.S2C && op == S2C_TERMINAL && seed == null) {
                seed = readSeed(frame);
                resolveKey();
            }
            byte[] rest = Arrays.copyOfRange(buf, frameLen, buf.length);
            st.clear.reset();
            if (op == terminal) {
                st.encrypted = true;
                queue(direction, rest, out);
                return;
            }
            st.clear.write(rest);
        }
    }

    // --- encrypted (and compressed) body --------------------------------------

    private void drainEncrypted(Direction direction, DirState st, Readable out) throws Exception {
        if (key == null) {
            resolveKey();
            if (key == null) return; // buffer until the key arrives
        }
        if (st.rc4 == null) st.rc4 = new Rc4(key);
        byte[] enc = st.encRaw.toByteArray();
        st.encRaw.reset();
        if (enc.length == 0) return;
        byte[] dec = st.rc4.process(enc);

        if (!st.firstFrameDone) {
            st.dec.write(dec);
            byte[] pending = st.dec.toByteArray();
            int frameLen = frameLength(pending, 0);
            if (frameLen < 0) return; // first encrypted frame not complete yet
            emit(direction, Arrays.copyOfRange(pending, 0, frameLen), out);
            st.firstFrameDone = true;
            byte[] tail = Arrays.copyOfRange(pending, frameLen, pending.length);
            st.dec.reset();
            feedTail(direction, st, tail, out);
            return;
        }
        feedTail(direction, st, dec, out);
    }

    private void feedTail(Direction direction, DirState st, byte[] bytes, Readable out)
            throws Exception {
        if (bytes.length == 0) return;
        if (st.tailMode == DirState.UNDECIDED) {
            st.probe.write(bytes);
            byte[] probe = st.probe.toByteArray();
            if (probe.length < 2) return; // need two bytes to classify
            st.tailMode = looksLikeZlib(probe) ? DirState.ZLIB : DirState.RAW;
            bytes = probe;
            st.probe.reset();
        }
        if (st.tailMode == DirState.RAW) {
            emit(direction, bytes, out);
            return;
        }
        if (st.inflater == null) st.inflater = new Inflater();
        for (byte b : bytes) st.compressedTail = (st.compressedTail << 8) | (b & 0xff);
        st.inflater.setInput(bytes);
        var output = new ByteArrayOutputStream();
        var window = new byte[8192];
        try {
            while (!st.inflater.needsInput() && !st.inflater.finished()) {
                int n = st.inflater.inflate(window);
                if (n == 0) break;
                output.write(window, 0, n);
            }
        } catch (DataFormatException ex) {
            throw new IOException("Gate zlib stream is corrupt: " + ex.getMessage(), ex);
        }
        if (output.size() > 0) emit(direction, output.toByteArray(), out);
    }

    private void resolveKey() {
        if (key != null) return;
        if (seed != null) {
            keys.keyForSeed(seed).ifPresent(k -> key = k);
        }
        if (key == null && remoteHint != null) {
            keys.keyForRemote(remoteHint).ifPresent(k -> key = k);
        }
    }

    private static void emit(Direction direction, byte[] bytes, Readable out) throws Exception {
        if (bytes.length > 0) out.bytes(direction, bytes);
    }

    /** Length (4 + body) of the frame starting at {@code off}, or -1 if incomplete. */
    private static int frameLength(byte[] buf, int off) {
        if (buf.length - off < 4) return -1;
        int size = ByteBuffer.wrap(buf, off, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
        if (size < 2 || size > GateFrameReader.MAX_BODY)
            throw new IllegalStateException("Invalid Gate body length " + size);
        if (buf.length - off < 4 + size) return -1;
        return 4 + size;
    }

    /** Read field 1 (int64 varint) from a seed_reply frame's SessionSeed body. */
    private static Long readSeed(byte[] frame) {
        int pos = 6; // after 4-byte length and 2-byte op
        if (pos >= frame.length || (frame[pos] & 0xff) != 0x08) return null;
        pos++;
        long value = 0;
        int shift = 0;
        while (pos < frame.length && shift < 64) {
            int b = frame[pos++] & 0xff;
            value |= (long) (b & 0x7f) << shift;
            if ((b & 0x80) == 0) return value;
            shift += 7;
        }
        return null;
    }

    private static boolean looksLikeZlib(byte[] head) {
        int cmf = head[0] & 0xff, flg = head[1] & 0xff;
        if ((cmf & 0x0f) != 8 || (cmf >> 4) > 7) return false;
        return ((cmf << 8) | flg) % 31 == 0;
    }

    private static final class DirState {
        static final int UNDECIDED = 0, ZLIB = 1, RAW = 2;

        boolean encrypted;
        final ByteArrayOutputStream clear = new ByteArrayOutputStream();
        final ByteArrayOutputStream encRaw = new ByteArrayOutputStream();
        Rc4 rc4;
        boolean firstFrameDone;
        final ByteArrayOutputStream dec = new ByteArrayOutputStream();
        final ByteArrayOutputStream probe = new ByteArrayOutputStream();
        int tailMode = UNDECIDED;
        Inflater inflater;
        int compressedTail;
    }
}
