package org.magichound.gate;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.*;

import org.junit.jupiter.api.*;
import org.magichound.catalog.MessageCatalog;

import java.nio.*;
import java.util.*;

class GateSaltTest {
    static MessageCatalog catalog;
    static GateDecoder decoder;

    @BeforeAll
    static void setup() throws Exception {
        catalog = new MessageCatalog();
        decoder = new GateDecoder(catalog);
    }

    private static DynamicMessage message(String type, Object... fields) {
        var b = DynamicMessage.newBuilder(catalog.descriptor("mobile.server." + type));
        for (int i = 0; i < fields.length; i += 2)
            b.setField(b.getDescriptorForType().findFieldByName((String) fields[i]), fields[i + 1]);
        return b.build();
    }

    private static ByteString bytes(String s) {
        return ByteString.copyFromUtf8(s);
    }

    private static byte[] frame(int op, DynamicMessage body) {
        var raw = body.toByteArray();
        return ByteBuffer.allocate(raw.length + 6)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putInt(raw.length + 2)
                .putShort((short) op)
                .put(raw)
                .array();
    }

    private static byte[] create(String entity, String info) {
        return frame(
                3,
                message(
                        "EntityInfo",
                        "type",
                        message("Md5OrIndex", "md5", bytes(entity)),
                        "id",
                        bytes("fixture"),
                        "info",
                        ByteString.copyFrom(HexFormat.of().parseHex(info))));
    }

    private static byte[] rpc(int op, String name, int index, String parameters) {
        return frame(
                op,
                message(
                        "EntityMessage",
                        "id",
                        bytes("fixture"),
                        "method",
                        message("Md5OrIndex", "md5", bytes(name), "index", index),
                        "parameters",
                        ByteString.copyFrom(HexFormat.of().parseHex(parameters))));
    }

    @Test
    void hiddenEntityInitializationSuppliesOutgoingSaltIncludingClientDefault() {
        for (var entity : List.of("ClientAccount", "ClientAvatar")) {
            // {b"salt": b"9"}; Python 3 bytes use MessagePack bin rather than str.
            var initialized =
                    decoder.decode(
                            Direction.S2C,
                            create(entity, "81c40473616c74c40139"),
                            GateConnectionContext.empty(),
                            tag -> false);
            assertNull(initialized.payload());
            assertEquals("9", initialized.nextContext().salts().get(Direction.C2S));
            var call =
                    decoder.decode(
                            Direction.C2S, rpc(3, "", 903004380, "90"), initialized.nextContext());
            assertEquals("keep_alive", call.method());
            assertEquals(
                    "0",
                    decoder.decode(
                                    Direction.S2C,
                                    create(entity, "80"),
                                    GateConnectionContext.empty(),
                                    tag -> false)
                            .nextContext()
                            .salts()
                            .get(Direction.C2S));
        }
        assertTrue(
                decoder.decode(
                                Direction.S2C,
                                create("UnresearchedEntity", "80"),
                                GateConnectionContext.empty())
                        .nextContext()
                        .salts()
                        .isEmpty());
    }

    @Test
    void binarySaltAnnouncementWorksWhenHiddenInBothDirections() {
        for (var direction : Direction.values()) {
            int op = direction == Direction.C2S ? 3 : 5;
            for (var parameters : List.of("91c40130", "81c403537472c40130", "91a130")) {
                var result =
                        decoder.decode(
                                direction,
                                rpc(op, "set_send_rpc_salt", -1, parameters),
                                GateConnectionContext.empty(),
                                tag -> false);
                assertEquals("0", result.nextContext().salts().get(direction.opposite()));
                assertNull(result.failure());
            }
        }
    }

    @Test
    void binaryNamedArgumentsBindWithoutChangingStoredWireValues() {
        var result =
                decoder.decode(
                        Direction.S2C,
                        rpc(5, "set_send_rpc_salt", -1, "81c403537472c40130"),
                        GateConnectionContext.empty());
        assertNotEquals("(absent)", result.arguments().get("salt"));
        assertTrue(result.payload().contains("bytes(30)"));
    }
}
