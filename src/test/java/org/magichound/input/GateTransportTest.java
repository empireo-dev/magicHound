package org.magichound.input;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.magichound.catalog.MessageCatalog;
import org.magichound.gate.Direction;
import org.magichound.session.*;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.zip.Deflater;

/** Build a protected gateway wire from the synthetic frames and decode it with the keylog. */
class GateTransportTest {
    static MessageCatalog catalog;
    static List<InputChunk> sample;
    static final byte[] KEY = HexFormat.of().parseHex("00112233445566778899aabbccddeeff01234567");
    static final long SEED = 1234L; // SyntheticRun's seed_reply value

    @TempDir Path dir;

    @BeforeAll
    static void fixtures() throws Exception {
        catalog = new MessageCatalog();
        sample = SyntheticRun.create(catalog, "conn", Instant.EPOCH);
    }

    static Map<Direction, byte[]> readableByDirection() {
        var streams = new EnumMap<Direction, ByteArrayOutputStream>(Direction.class);
        for (var d : Direction.values()) streams.put(d, new ByteArrayOutputStream());
        for (var chunk : sample) streams.get(chunk.direction()).writeBytes(chunk.bytes());
        var out = new EnumMap<Direction, byte[]>(Direction.class);
        streams.forEach((d, s) -> out.put(d, s.toByteArray()));
        return out;
    }

    private static List<byte[]> frames(byte[] stream) {
        var out = new ArrayList<byte[]>();
        int off = 0;
        while (off + 4 <= stream.length) {
            int size = ByteBuffer.wrap(stream, off, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            out.add(Arrays.copyOfRange(stream, off, off + 4 + size));
            off += 4 + size;
        }
        assertEquals(stream.length, off, "frames tile the stream exactly");
        return out;
    }

    private static byte[] concat(List<byte[]> parts) {
        var out = new ByteArrayOutputStream();
        parts.forEach(out::writeBytes);
        return out.toByteArray();
    }

    private static byte[] deflate(byte[] data) {
        var deflater = new Deflater();
        deflater.setInput(data);
        deflater.finish();
        var out = new ByteArrayOutputStream();
        var buf = new byte[8192];
        while (!deflater.finished()) out.write(buf, 0, deflater.deflate(buf));
        deflater.end();
        return out.toByteArray();
    }

    /**
     * Encrypt one direction the way the native channel does: clear handshake, then RC4 over the
     * uncompressed first frame followed by a continuous zlib stream.
     */
    private static byte[] protect(List<byte[]> frames, int handshakeCount, boolean compress) {
        byte[] clear = concat(frames.subList(0, handshakeCount));
        byte[] first = frames.get(handshakeCount);
        byte[] tail = concat(frames.subList(handshakeCount + 1, frames.size()));
        var plain = new ByteArrayOutputStream();
        plain.writeBytes(first);
        plain.writeBytes(compress ? deflate(tail) : tail);
        var wire = new ByteArrayOutputStream();
        wire.writeBytes(clear);
        wire.writeBytes(new Rc4(KEY).process(plain.toByteArray()));
        return wire.toByteArray();
    }

    static Map<Direction, byte[]> protectedWire(boolean compress) {
        var readable = readableByDirection();
        var out = new EnumMap<Direction, byte[]>(Direction.class);
        // C2S handshake: seed_request, session_key (2). S2C handshake: seed_reply (1).
        out.put(Direction.C2S, protect(frames(readable.get(Direction.C2S)), 2, compress));
        out.put(Direction.S2C, protect(frames(readable.get(Direction.S2C)), 1, compress));
        return out;
    }

    private static byte[] feed(GateTransport transport, Map<Direction, byte[]> wire, int step)
            throws Exception {
        // Interleave both directions in `step`-sized pieces, S2C first so the seed resolves early.
        var emitted = new EnumMap<Direction, ByteArrayOutputStream>(Direction.class);
        for (var d : Direction.values()) emitted.put(d, new ByteArrayOutputStream());
        GateTransport.Readable sink = (d, bytes) -> emitted.get(d).writeBytes(bytes);
        var order = List.of(Direction.S2C, Direction.C2S);
        var pos = new EnumMap<Direction, Integer>(Direction.class);
        for (var d : order) pos.put(d, 0);
        boolean more = true;
        while (more) {
            more = false;
            for (var d : order) {
                byte[] w = wire.get(d);
                int p = pos.get(d);
                if (p >= w.length) continue;
                int end = Math.min(p + step, w.length);
                transport.accept(d, Arrays.copyOfRange(w, p, end), sink);
                pos.put(d, end);
                more = true;
            }
        }
        transport.finish();
        var both = new ByteArrayOutputStream();
        both.writeBytes(emitted.get(Direction.C2S).toByteArray());
        both.writeBytes(emitted.get(Direction.S2C).toByteArray());
        return both.toByteArray();
    }

    private GateKeyLog keylog() {
        var keys = new GateKeyLog();
        keys.add(
                "{\"v\":1,\"protocol\":\"hpma-gate\",\"seed\":"
                        + SEED
                        + ",\"key\":\""
                        + HexFormat.of().formatHex(KEY)
                        + "\"}");
        return keys;
    }

    @Test
    void recoversReadableBytesAcrossArbitraryChunkBoundaries() throws Exception {
        var readable = readableByDirection();
        byte[] expected = concat(List.of(readable.get(Direction.C2S), readable.get(Direction.S2C)));
        var wire = protectedWire(true);
        for (int step : new int[] {1, 3, 7, 64, 100000}) {
            var transport = new GateTransport(keylog(), null);
            assertArrayEquals(expected, feed(transport, wire, step), "step=" + step);
            assertEquals(SEED, transport.seed());
            assertTrue(transport.keyResolved());
            assertFalse(transport.keyMissing());
        }
    }

    @Test
    void decodedProtectedTrafficMatchesThePlaintextRun() throws Exception {
        var wire = protectedWire(true);
        var transport = new GateTransport(keylog(), null);
        var recovered = new EnumMap<Direction, ByteArrayOutputStream>(Direction.class);
        for (var d : Direction.values()) recovered.put(d, new ByteArrayOutputStream());
        GateTransport.Readable sink = (d, bytes) -> recovered.get(d).writeBytes(bytes);
        // Deliver S2C before C2S so the key resolves before C2S ciphertext.
        transport.accept(Direction.S2C, wire.get(Direction.S2C), sink);
        transport.accept(Direction.C2S, wire.get(Direction.C2S), sink);
        transport.finish();

        // Replay recovered frames in the original cross-direction order so the
        // decoder learns salts/entities in-band exactly as on the live wire.
        var queues = new EnumMap<Direction, Deque<byte[]>>(Direction.class);
        for (var d : Direction.values())
            queues.put(d, new ArrayDeque<>(frames(recovered.get(d).toByteArray())));
        var emitted = new ArrayList<InputChunk>();
        for (int i = 0; i < sample.size(); i += 2) { // each frame is two sample chunks
            var d = sample.get(i).direction();
            emitted.add(new InputChunk("conn", d, Instant.EPOCH, queues.get(d).removeFirst()));
        }

        try (var session =
                new CaptureSession(
                        catalog,
                        new SessionStore(dir.resolve("protected.sqlite")),
                        new DashboardPreset())) {
            session.recording(true);
            for (var chunk : emitted) session.accept(chunk);
            var rows = session.recordedRows();
            assertEquals(sample.size() / 2, rows.size());
            var update =
                    rows.stream()
                            .filter(r -> r.label().equals("update_item"))
                            .findFirst()
                            .orElseThrow();
            var decoded = session.inspect(update).decoded();
            assertEquals("Known", decoded.classification());
            assertEquals(Map.of("item_id", "42", "count", "8"), decoded.arguments());
            assertTrue(rows.stream().anyMatch(r -> r.label().equals("connect_reply")));
            for (var row : rows) assertNull(session.inspect(row).decoded().failure(), row.label());
        }
    }

    @Test
    void handshakeStillReadableWhenKeyIsMissing() throws Exception {
        var wire = protectedWire(true);
        var transport = new GateTransport(new GateKeyLog(), null); // empty keylog
        var ops = new ArrayList<String>();
        GateTransport.Readable sink =
                (d, bytes) -> {
                    // Count whole frames emitted (plaintext handshake only here).
                    int off = 0;
                    while (off + 6 <= bytes.length) {
                        int size =
                                ByteBuffer.wrap(bytes, off, 4)
                                        .order(ByteOrder.LITTLE_ENDIAN)
                                        .getInt();
                        ops.add(d + ":" + off);
                        off += 4 + size;
                    }
                };
        transport.accept(Direction.S2C, wire.get(Direction.S2C), sink);
        transport.accept(Direction.C2S, wire.get(Direction.C2S), sink);
        transport.finish();
        assertTrue(transport.keyMissing(), "missing key is reported");
        assertFalse(transport.keyResolved());
        // At least the plaintext handshake frames surfaced (seed_request/session_key/seed_reply).
        assertFalse(ops.isEmpty());
    }

    @Test
    void uncompressedSessionsDecodeToo() throws Exception {
        var readable = readableByDirection();
        byte[] expected = concat(List.of(readable.get(Direction.C2S), readable.get(Direction.S2C)));
        var wire = protectedWire(false); // compression disabled: tail is plain
        var transport = new GateTransport(keylog(), null);
        assertArrayEquals(expected, feed(transport, wire, 5));
    }

    @Test
    void lateKeyPreservesCrossDirectionContextOrder() throws Exception {
        var wire = protectedWire(false);
        var keys = new GateKeyLog();
        try (var transport = new GateTransport(keys, null);
                var session =
                        new CaptureSession(
                                catalog,
                                new SessionStore(dir.resolve("late.sqlite")),
                                new DashboardPreset())) {
            session.recording(true);
            var offsets = new EnumMap<Direction, Integer>(Direction.class);
            for (var d : Direction.values()) offsets.put(d, 0);
            for (var chunk : sample) {
                int offset = offsets.get(chunk.direction());
                int end = offset + chunk.bytes().length;
                transport.accept(
                        chunk.direction(),
                        Arrays.copyOfRange(wire.get(chunk.direction()), offset, end),
                        (d, bytes) ->
                                session.accept(new InputChunk("late", d, chunk.time(), bytes)));
                offsets.put(chunk.direction(), end);
            }
            keys.add("{\"seed\":1234,\"key\":\"" + HexFormat.of().formatHex(KEY) + "\"}");
            transport.refresh();
            var rows = session.recordedRows();
            assertEquals(19, rows.size());
            for (int i = 0; i < rows.size(); i++)
                assertEquals(sample.get(i * 2).direction(), rows.get(i).direction());
            for (int i = 0; i < rows.size(); i++)
                assertEquals(sample.get(i * 2 + 1).time(), rows.get(i).time());
            var rpc =
                    rows.stream()
                            .filter(r -> r.label().equals("update_item"))
                            .findFirst()
                            .orElseThrow();
            assertEquals(
                    Map.of("item_id", "42", "count", "8"),
                    session.inspect(rpc).decoded().arguments());
        }
    }
}
