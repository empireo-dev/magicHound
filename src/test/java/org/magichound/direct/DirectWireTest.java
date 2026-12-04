package org.magichound.direct;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.*;

import java.io.*;
import java.nio.*;
import java.util.*;

class DirectWireTest {
    static byte[] segment(int cmd, int frg, long sn, byte[] data) {
        return ByteBuffer.allocate(24 + data.length)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putInt(0x5c)
                .put((byte) cmd)
                .put((byte) frg)
                .putShort((short) 0)
                .putInt(0)
                .putInt((int) sn)
                .putInt(0)
                .putInt(data.length)
                .put(data)
                .array();
    }

    static DirectWire.Bytes source(byte[] b, long record) {
        return new DirectWire.Bytes(b, DirectWire.Evidence.packet(record));
    }

    static byte[] concat(byte[]... parts) {
        var b = new ByteArrayOutputStream();
        for (var p : parts) b.writeBytes(p);
        return b.toByteArray();
    }

    static byte[] framed(byte[] body) {
        return ByteBuffer.allocate(body.length + 4)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putInt(body.length)
                .put(body)
                .array();
    }

    @Test
    void ack56DoesNotConsumeField20Bytes() throws Exception {
        byte[] ack = segment(0x56, 0, 1, new byte[0]);
        ByteBuffer.wrap(ack).order(ByteOrder.LITTLE_ENDIAN).putInt(20, 90000);
        var parts =
                DirectWire.segments(source(concat(ack, segment(0x51, 0, 0, new byte[] {1})), 7));
        assertEquals(2, parts.size());
        assertEquals(1, parts.get(1).payload()[0]);
        assertThrows(
                IOException.class, () -> DirectWire.segments(source(Arrays.copyOf(ack, 23), 1)));
    }

    @Test
    void reliableOrdersDeduplicatesAndWaitsForGaps() throws Exception {
        var q = new DirectWire.Reliable();
        var a = DirectWire.segments(source(segment(0x51, 1, 0, new byte[] {1}), 1)).getFirst();
        var b = DirectWire.segments(source(segment(0x51, 0, 1, new byte[] {2}), 2)).getFirst();
        assertTrue(q.accept(b).isEmpty());
        assertTrue(q.incomplete());
        var out = q.accept(a);
        assertArrayEquals(new byte[] {1, 2}, out.getFirst().bytes());
        assertFalse(q.incomplete());
        assertTrue(q.accept(a).isEmpty());
        var bad = DirectWire.segments(source(segment(0x51, 1, 0, new byte[] {9}), 3)).getFirst();
        assertThrows(IOException.class, () -> q.accept(bad));
    }

    @Test
    void fragmentsMustCountDown() throws Exception {
        var q = new DirectWire.Reliable();
        q.accept(DirectWire.segments(source(segment(0x51, 2, 0, new byte[] {1}), 1)).getFirst());
        assertThrows(
                IOException.class,
                () ->
                        q.accept(
                                DirectWire.segments(source(segment(0x51, 0, 1, new byte[] {2}), 2))
                                        .getFirst()));
    }

    static byte[] shard(int group, int id, int length, byte[] data) {
        var b = ByteBuffer.allocate(10 + data.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x5c);
        b.put((byte) (0x80 | (length >> 8))).put((byte) length);
        b.putInt(group | (id << 16) | (3 << 22));
        b.put(data);
        return b.array();
    }

    @Test
    void xorRecoversEitherSourceAndChecksLateParity() throws Exception {
        byte[] bundle = segment(0x51, 0, 0, new byte[300]);
        var a = Arrays.copyOf(bundle, 248);
        var b = Arrays.copyOfRange(Arrays.copyOf(bundle, 496), 248, 496);
        var parity = a.clone();
        DirectWire.xor(parity, b);
        var cfg = new DirectWire.Fec(8, 2, 1, 3);
        for (int missing = 0; missing < 2; missing++) {
            var fec = new DirectWire.FecReader();
            assertNull(
                    fec.accept(shard(1, 1 - missing, bundle.length, missing == 0 ? b : a), cfg, 1));
            var recovered = fec.accept(shard(1, 2, bundle.length, parity), cfg, 2);
            assertArrayEquals(bundle, recovered.bytes());
            assertTrue(recovered.evidence().recovered());
            assertNull(fec.accept(shard(1, missing, bundle.length, missing == 0 ? a : b), cfg, 3));
        }
        var fec = new DirectWire.FecReader();
        fec.accept(shard(1, 0, bundle.length, a), cfg, 1);
        fec.accept(shard(1, 1, bundle.length, b), cfg, 2);
        parity[0] ^= 1;
        assertThrows(
                IOException.class, () -> fec.accept(shard(1, 2, bundle.length, parity), cfg, 3));
    }

    @Test
    void fecWrapAndOpenFecDoNotTreatRepairAsOriginal() throws Exception {
        var f = new DirectWire.FecReader();
        var cfg = new DirectWire.Fec(2, 1, 1, 3);
        byte[] b = segment(0x51, 0, 0, new byte[] {4});
        assertNull(f.accept(shard(65535, 1, b.length, b), cfg, 1));
        assertArrayEquals(b, f.accept(shard(65535, 0, b.length, b), cfg, 2).bytes());
        assertArrayEquals(b, f.accept(shard(0, 0, b.length, b), cfg, 3).bytes());
    }

    @Test
    void framesAreIncrementalAndBounded() throws Exception {
        var f = new DirectWire.Frames();
        byte[] frame = framed(new byte[] {(byte) 0x91, 1});
        assertTrue(f.accept(source(Arrays.copyOf(frame, 3), 1)).isEmpty());
        var out = f.accept(source(concat(Arrays.copyOfRange(frame, 3, frame.length), frame), 2));
        assertEquals(2, out.size());
        assertArrayEquals(frame, out.getFirst().bytes());
        assertFalse(f.incomplete());
        assertThrows(IOException.class, () -> f.accept(source(new byte[4], 3)));
    }

    @Test
    void rc4KnownVectorAndContinuousState() {
        var cipher = new DirectWire.Rc4("Key".getBytes());
        byte[] actual = concat(cipher.apply("Plain".getBytes()), cipher.apply("text".getBytes()));
        assertEquals("bbf316e8d940af0ad3", HexFormat.of().formatHex(actual));
    }
}
