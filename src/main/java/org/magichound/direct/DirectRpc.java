package org.magichound.direct;

import org.magichound.catalog.MessageCatalog;
import org.magichound.gate.*;
import org.msgpack.value.Value;

import java.io.*;
import java.util.*;

/** Generic MessagePack RPC envelope, followed by catalog and subsystem expansion. */
public final class DirectRpc {
    public record Envelope(
            Value value,
            int kind,
            String method,
            Value arguments,
            String requestId,
            boolean entity) {}

    public static Value at(Value v, int i) {
        return v != null && v.isArrayValue() && i >= 0 && i < v.asArrayValue().size()
                ? v.asArrayValue().get(i)
                : null;
    }

    public static String identity(Value v) {
        if (v == null) return null;
        String text = PackedValues.text(v);
        if (text != null) return text;
        if (v.isExtensionValue() && v.asExtensionValue().getType() == 42) {
            var bytes = com.google.protobuf.ByteString.copyFrom(v.asExtensionValue().getData());
            return bytes.isValidUtf8() ? bytes.toStringUtf8() : null;
        }
        return v.toString();
    }

    public static Envelope parse(byte[] frame) throws IOException {
        DirectWire.require(
                frame.length >= 4 && DirectWire.u32(frame, 0) == frame.length - 4,
                "Invalid direct frame");
        Value v = PackedValues.decode(Arrays.copyOfRange(frame, 4, frame.length));
        DirectWire.require(
                v.isArrayValue() && at(v, 0) != null && at(v, 0).isIntegerValue(),
                "Invalid direct RPC array");
        int kind = at(v, 0).asIntegerValue().asInt(), n = v.asArrayValue().size();
        if (kind == 1) {
            DirectWire.require(n == 6 || n == 7, "Invalid request envelope");
            String method = PackedValues.text(at(v, 4));
            DirectWire.require(method != null, "Nontext direct method selector");
            Value args = at(v, 5);
            boolean entity = method.isEmpty();
            if (entity) {
                method = PackedValues.text(at(args, 0));
                DirectWire.require(method != null, "Invalid entity method");
                args = at(args, 1);
            }
            return new Envelope(v, kind, method, args, n == 7 ? identity(at(v, 6)) : null, entity);
        }
        if (kind == 2) {
            DirectWire.require(
                    n == 3 && at(v, 2).isArrayValue() && at(v, 2).asArrayValue().size() == 2,
                    "Invalid reply envelope");
            return new Envelope(v, kind, null, at(v, 2), identity(at(v, 1)), false);
        }
        DirectWire.require(kind == -1, "Unknown direct RPC kind");
        return new Envelope(v, kind, "heartbeat", v, null, false);
    }

    private final MessageCatalog catalog;
    private final MmoDecoder mmo;

    public DirectRpc(MessageCatalog catalog) {
        this.catalog = catalog;
        mmo = new MmoDecoder(catalog);
    }

    public DecodedMessage decode(
            Direction direction,
            byte[] frame,
            GateConnectionContext context,
            DirectMetadata metadata) {
        try {
            var e = parse(frame);
            String method = e.kind == 2 ? metadata.replyTo() : e.method;
            MessageCatalog.Type type = null;
            // Library service IDs currently belong to MMO. Shared transport never assigns them to
            // battle.
            if (metadata.space()) {
                var table =
                        catalog.table(
                                e.kind == 2
                                        ? "dispatch-mmo-direct-service-response"
                                        : e.entity
                                                ? "dispatch-mmo-direct-entity-method"
                                                : "dispatch-mmo-direct-service-request");
                var entry = table.get(method);
                if (entry != null) type = catalog.type(entry.message());
            }
            if (e.entity && type == null) type = catalog.rpc(direction, method);
            var children = List.<MmoMessage>of();
            if (type != null && type.tag().contains("::MMO::")) {
                var expanded = mmo.decode(direction, method, type, e.arguments, context.mmo());
                type = expanded.type();
                context = context.mmo(expanded.context());
                children = expanded.messages();
            }
            if (context.mmo() != null && metadata.space()) {
                Boolean bound = null;
                if (e.kind == 2 && "bind_entity".equals(method)) {
                    String error = identity(at(e.arguments, 0));
                    var result = at(e.arguments, 1);
                    bound =
                            ("".equals(error)
                                            || "0".equals(error)
                                            || at(e.arguments, 0).isNilValue())
                                    && result != null
                                    && result.isBooleanValue()
                                    && result.asBooleanValue().getBoolean();
                }
                context =
                        context.mmo(
                                context.mmo()
                                        .directState(
                                                metadata,
                                                metadata.encrypted()
                                                        ? "RC4/zlib decoded"
                                                        : "Readable handshake",
                                                bound));
            }
            var typed = new LinkedHashMap<String, com.google.gson.JsonElement>();
            var args = GateDecoder.bind(catalog, type, e.arguments, typed);
            var payload = DecodedValues.encode(e.value);
            String label =
                    e.kind == 2
                            ? (method == null ? "reply " + e.requestId : method + "_reply")
                            : method;
            return new DecodedMessage(
                    -1,
                    "Direct RPC",
                    type,
                    label,
                    label,
                    direction == Direction.C2S ? metadata.serverEntity() : metadata.avatar(),
                    null,
                    payload.toString(),
                    args,
                    null,
                    context,
                    payload,
                    typed,
                    children);
        } catch (IOException | RuntimeException ex) {
            return new DecodedMessage(
                    -1,
                    "Direct RPC",
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    Map.of(),
                    ex.getMessage(),
                    context);
        }
    }
}
