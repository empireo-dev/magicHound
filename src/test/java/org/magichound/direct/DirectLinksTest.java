package org.magichound.direct;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.*;
import org.magichound.catalog.MessageCatalog;
import org.magichound.gate.*;
import org.magichound.input.*;
import org.msgpack.value.*;

import java.io.*;
import java.time.Instant;
import java.util.*;
import java.util.zip.Deflater;

class DirectLinksTest {
    static Value s(String x) {
        return ValueFactory.newString(x);
    }

    static Value n(long x) {
        return ValueFactory.newInteger(x);
    }

    static Value a(Value... x) {
        return ValueFactory.newArray(x);
    }

    static byte[] frame(Value v) throws Exception {
        try (var p = org.msgpack.core.MessagePack.newDefaultBufferPacker()) {
            p.packValue(v);
            return DirectWireTest.framed(p.toByteArray());
        }
    }

    static Value request(String name, Value args, int id) {
        return a(n(1), n(0), s(""), n(0), s(name), args, n(id));
    }

    static Value reply(int id, Value result) {
        return a(n(2), n(id), a(s(""), result));
    }

    static byte[] zip(Deflater z, byte[] in) {
        z.setInput(in);
        var b = new ByteArrayOutputStream();
        byte[] buf = new byte[2048];
        int n;
        do {
            n = z.deflate(buf, 0, buf.length, Deflater.SYNC_FLUSH);
            b.write(buf, 0, n);
        } while (n == buf.length);
        return b.toByteArray();
    }

    static DirectLinkKey key(String purpose, String key) {
        return new DirectLinkKey(
                1,
                "hpma-direct",
                "123",
                key,
                "192.0.2.2:7000",
                "KCP",
                purpose,
                1,
                "instance",
                "avatar",
                "entity",
                42,
                "2026-12-03T20:11:59Z");
    }

    static TrafficContext context(List<DirectLinkKey> keys) {
        return new TrafficContext(
                "link",
                "UDP",
                "192.0.2.1:1000",
                "192.0.2.2:7000",
                42,
                "game.exe",
                "Unknown",
                null,
                null,
                keys);
    }

    static List<DirectLinks.Output> put(
            DirectLinks l, TrafficContext c, Direction d, int sn, byte[] b) {
        byte[] packet = DirectWireTest.segment(0x51, 0, sn, b);
        return l.accept(c, d, Instant.EPOCH.plusSeconds(sn), packet, sn + 100, packet.length);
    }

    @Test
    void lateKeyResumesContinuousStreamsAndBattleRemainsGeneric() throws Exception {
        byte[] keyBytes = new byte[20];
        Arrays.fill(keyBytes, (byte) 7);
        String hex = HexFormat.of().formatHex(keyBytes);
        var context = context(List.of());
        var key = key("BattleDirectLinkProxy", hex);
        var outputs = new ArrayList<DirectLinks.Output>();
        var outZip = new Deflater();
        var inZip = new Deflater();
        try (var links = new DirectLinks()) {
            outputs.addAll(
                    put(links, context, Direction.C2S, 0, frame(request("request_seed", a(), 9))));
            outputs.addAll(put(links, context, Direction.S2C, 0, frame(reply(9, n(123)))));
            byte[] clear =
                    frame(
                            request(
                                    "check_seed",
                                    a(
                                            s("wrapped"),
                                            ValueFactory.newExtension(
                                                    (byte) 42, "instance".getBytes()),
                                            s("avatar")),
                                    10));
            outputs.addAll(put(links, context, Direction.C2S, 1, zip(outZip, clear)));
            byte[] bind =
                    frame(
                            request(
                                    "bind_entity",
                                    a(
                                            s("entity"),
                                            s("avatar"),
                                            s("token"),
                                            s("instance"),
                                            ValueFactory.newBoolean(false),
                                            n(1),
                                            n(0)),
                                    11));
            var outgoing = new DirectWire.Rc4(keyBytes);
            var incoming = new DirectWire.Rc4(keyBytes);
            byte[] encrypted = outgoing.apply(zip(outZip, bind));
            outputs.addAll(put(links, context, Direction.C2S, 2, encrypted));
            outputs.addAll(
                    put(
                            links,
                            context,
                            Direction.C2S,
                            2,
                            encrypted)); // retransmission must not advance anything
            outputs.addAll(
                    put(
                            links,
                            context,
                            Direction.S2C,
                            1,
                            incoming.apply(
                                    zip(inZip, frame(reply(10, ValueFactory.newBoolean(true)))))));
            assertEquals(3, outputs.size());
            assertTrue(links.status("link").contains("waiting for matching direct key"));
            outputs.addAll(links.update(context.direct(List.of(key))));
            assertEquals(5, outputs.size(), links.status("link"));
            assertArrayEquals(bind, outputs.get(3).frame());
            var decoder = new DirectRpc(new MessageCatalog());
            for (var output : outputs) {
                var decoded =
                        decoder.decode(
                                output.direction(),
                                output.frame(),
                                GateConnectionContext.empty(),
                                output.metadata());
                assertFalse(decoded.tag(output.direction()).contains("MMO"));
                assertNull(decoded.failure());
            }
        } finally {
            outZip.end();
            inZip.end();
        }
    }

    @Test
    void wrongSeedDoesNotGuessKey() throws Exception {
        var c = context(List.of(key("SpaceDirect", "07".repeat(20))));
        var z = new Deflater();
        try (var l = new DirectLinks()) {
            put(l, c, Direction.C2S, 0, frame(request("request_seed", a(), 1)));
            put(l, c, Direction.S2C, 0, frame(reply(1, n(456))));
            put(
                    l,
                    c,
                    Direction.C2S,
                    1,
                    zip(
                            z,
                            frame(
                                    request(
                                            "check_seed",
                                            a(s("wrapped"), s("instance"), s("avatar")),
                                            2))));
            assertTrue(put(l, c, Direction.S2C, 1, new byte[] {1, 2, 3}).isEmpty());
            assertTrue(l.status("link").contains("waiting for matching"));
        } finally {
            z.end();
        }
    }

    @Test
    void unreliableFramesBypassHandshakeCipherAndCompression() throws Exception {
        byte[] body = frame(a(n(-1)));
        byte[] packet = DirectWireTest.segment(0x57, 0, 123, body);
        try (var l = new DirectLinks()) {
            var out =
                    l.accept(
                            context(List.of()),
                            Direction.S2C,
                            Instant.EPOCH,
                            packet,
                            1,
                            packet.length);
            assertEquals(1, out.size());
            assertFalse(out.getFirst().metadata().encrypted());
            assertFalse(out.getFirst().metadata().reliable());
            assertArrayEquals(body, out.getFirst().frame());
            byte[] other = frame(a(n(-1), n(2)));
            byte[] bundle =
                    DirectWireTest.concat(packet, DirectWireTest.segment(0x57, 0, 124, other));
            var batch =
                    l.accept(
                            context(List.of()),
                            Direction.S2C,
                            Instant.EPOCH,
                            bundle,
                            2,
                            bundle.length);
            assertEquals(2, batch.size());
            assertArrayEquals(body, batch.get(0).frame());
            assertArrayEquals(other, batch.get(1).frame());
            byte[] malformed = DirectWireTest.segment(0x57, 0, 125, frame(a(n(99))));
            var failed =
                    l.accept(
                            context(List.of()),
                            Direction.S2C,
                            Instant.EPOCH,
                            malformed,
                            3,
                            malformed.length);
            assertEquals(1, failed.size());
            assertNotNull(
                    new DirectRpc(new MessageCatalog())
                            .decode(
                                    Direction.S2C,
                                    failed.getFirst().frame(),
                                    GateConnectionContext.empty(),
                                    failed.getFirst().metadata())
                            .failure());
        }
    }
}
