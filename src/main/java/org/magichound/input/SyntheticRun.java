package org.magichound.input;

import static org.magichound.gate.Direction.*;
import static org.msgpack.value.ValueFactory.*;

import com.google.protobuf.ByteString;
import com.google.protobuf.DynamicMessage;

import org.magichound.catalog.*;
import org.magichound.gate.Direction;
import org.msgpack.core.MessagePack;
import org.msgpack.value.Value;

import java.io.*;
import java.nio.*;
import java.time.Instant;
import java.util.*;

/** A deterministic readable conversation with fictional IDs and inventory values. */
public final class SyntheticRun {
    private final MessageCatalog catalog;
    private final List<InputChunk> chunks = new ArrayList<>();
    private final String connection;
    private final Instant start;

    private SyntheticRun(MessageCatalog catalog, String connection, Instant start) {
        this.catalog = catalog;
        this.connection = connection;
        this.start = start;
    }

    public static List<InputChunk> create(MessageCatalog catalog, String connection, Instant time)
            throws IOException {
        var run = new SyntheticRun(catalog, connection, time);
        run.build();
        return List.copyOf(run.chunks);
    }

    private void build() throws IOException {
        add(C2S, "seed_request", message("Void"));
        add(S2C, "seed_reply", message("SessionSeed", "seed", 1234L));
        add(C2S, "session_key", message("EncryptString", "encryptstr", bytes("synthetic")));
        add(S2C, "session_key_ok", message("Void"));
        add(C2S, "connect_server", message("ConnectServerRequest", "type", 0));
        add(S2C, "connect_reply", message("ConnectServerReply", "type", 1));
        create("account", "ClientAccount");
        rpc(
                C2S,
                "account",
                "login",
                -1,
                -1,
                args(newString("research"), newString(""), newMap(Map.of()), newMap(Map.of())));
        rpc(
                S2C,
                "account",
                "login_succ",
                -1,
                -1,
                args(
                        newString("research"),
                        newArray(newString("avatar")),
                        newMap(Map.of()),
                        newMap(Map.of())));
        rpc(C2S, "account", "select_avatar", -1, -1, args(newString("avatar")));
        create("avatar", "ClientAvatar");
        add(S2C, "destroy_entity", message("EntityInfo", "id", bytes("account")));
        rpc(C2S, "avatar", "set_send_rpc_salt", -1, -1, args(newString("7")));
        rpc(C2S, "avatar", "get_all_card", -1, -1, args());
        try (var pack = MessagePack.newDefaultBufferPacker()) {
            pack.packArrayHeader(1)
                    .packMapHeader(1)
                    .packInt(42)
                    .packMapHeader(1)
                    .packString("num")
                    .packInt(3);
            rpc(S2C, "avatar", "send_all_card", -1, 17, ByteString.copyFrom(pack.toByteArray()));
        }
        // Independent expected index for MD5("update_item7"), supplied by the fixture.
        rpc(S2C, "", "", UPDATE_INDEX, 17, args(newInteger(42), newInteger(8)));
        rpc(
                C2S,
                "avatar",
                "send_to_space_scene",
                -1,
                -1,
                args(
                        newString("op_client_send_pos"),
                        newArray(newBinary(new byte[] {12, 19})),
                        newMap(Map.of())));
        rpc(S2C, "", "unmapped_walk_sample", -1, 17, args(newInteger(12), newInteger(19)));
        emit(S2C, 65534, new byte[] {1, 2, 3});
    }

    private static final int UPDATE_INDEX = 411941314;

    private static ByteString bytes(String text) {
        return ByteString.copyFromUtf8(text);
    }

    private static ByteString args(Value... values) throws IOException {
        try (var pack = MessagePack.newDefaultBufferPacker()) {
            pack.packValue(newArray(values));
            return ByteString.copyFrom(pack.toByteArray());
        }
    }

    private DynamicMessage message(String type, Object... fields) {
        var b = DynamicMessage.newBuilder(catalog.descriptor("mobile.server." + type));
        for (int i = 0; i < fields.length; i += 2) {
            var field = b.getDescriptorForType().findFieldByName((String) fields[i]);
            Object value = fields[i + 1];
            if (field.getJavaType()
                    == com.google.protobuf.Descriptors.FieldDescriptor.JavaType.ENUM)
                value = field.getEnumType().findValueByNumber((int) value);
            b.setField(field, value);
        }
        return b.build();
    }

    private void create(String id, String type) {
        add(
                S2C,
                "create_entity",
                message(
                        "EntityInfo",
                        "id",
                        bytes(id),
                        "type",
                        message("Md5OrIndex", "md5", bytes(type)),
                        "info",
                        ByteString.copyFrom(new byte[] {(byte) 0x80})));
    }

    private void rpc(Direction dir, String id, String name, int index, int alias, ByteString args) {
        add(
                dir,
                "entity_message",
                message(
                        "EntityMessage",
                        "id",
                        bytes(id),
                        "localid",
                        alias,
                        "method",
                        message("Md5OrIndex", "md5", bytes(name), "index", index),
                        "parameters",
                        args,
                        "reliable",
                        true));
    }

    private void add(Direction dir, String name, DynamicMessage body) {
        var op =
                GateOperations.ALL.stream()
                        .filter(o -> o.direction().equals(dir.key()) && o.name().equals(name))
                        .findFirst()
                        .orElseThrow();
        emit(dir, op.ordinal(), body.toByteArray());
    }

    private void emit(Direction dir, int ordinal, byte[] body) {
        byte[] frame =
                ByteBuffer.allocate(6 + body.length)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .putInt(body.length + 2)
                        .putShort((short) ordinal)
                        .put(body)
                        .array();
        var stamp = start.plusMillis(120L * chunks.size());
        chunks.add(new InputChunk(connection, dir, stamp, Arrays.copyOfRange(frame, 0, 3)));
        chunks.add(
                new InputChunk(
                        connection,
                        dir,
                        stamp.plusMillis(1),
                        Arrays.copyOfRange(frame, 3, frame.length)));
    }
}
