package org.magichound.gate;

import com.google.gson.JsonPrimitive;
import com.google.protobuf.ByteString;
import com.google.protobuf.DynamicMessage;
import com.google.protobuf.Message;

import org.magichound.catalog.MessageCatalog;
import org.msgpack.value.*;

import java.io.*;
import java.nio.*;
import java.util.*;

public final class GateDecoder {
    private final MessageCatalog catalog;
    private final RpcNames names;
    private final MmoDecoder mmo;

    public GateDecoder(MessageCatalog catalog) {
        this.catalog = catalog;
        names = new RpcNames(catalog);
        mmo = new MmoDecoder(catalog);
    }

    private static Object field(Message message, String name) {
        return message.getField(message.getDescriptorForType().findFieldByName(name));
    }

    private static ByteString bytes(Message message, String name) {
        return (ByteString) field(message, name);
    }

    public DecodedMessage decode(Direction direction, byte[] frame, GateConnectionContext context) {
        return decode(direction, frame, context, tag -> true);
    }

    /** Classify envelopes and maintain routing even when the UI does not want payload details. */
    public DecodedMessage decode(
            Direction direction,
            byte[] frame,
            GateConnectionContext context,
            java.util.function.Predicate<String> details) {
        var in = ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN);
        int ordinal = -1;
        String opName = "Frame",
                method = null,
                selector = null,
                target = null,
                payload = null,
                failure = null;
        DynamicMessage body = null;
        MessageCatalog.Type type = null;
        Map<String, String> args = new LinkedHashMap<>();
        Map<String, com.google.gson.JsonElement> typedArgs = new LinkedHashMap<>();
        com.google.gson.JsonElement typedPayload = com.google.gson.JsonNull.INSTANCE;
        List<MmoMessage> children = List.of();
        try {
            if (frame.length < 6 || in.getInt() != frame.length - 4)
                throw new IOException("Invalid frame length");
            ordinal = Short.toUnsignedInt(in.getShort());
            var op = catalog.operation(direction, ordinal);
            opName = "Operation " + ordinal;
            if (op != null) {
                opName = op.name();
                body =
                        DynamicMessage.parseFrom(
                                catalog.descriptor(op.body()),
                                ByteString.copyFrom(frame, 6, frame.length - 6));
                type = catalog.setup(direction, opName);
                Object input = body;
                switch (opName) {
                    case "create_entity", "destroy_entity" -> {
                        String id = HexFormat.of().formatHex(bytes(body, "id").toByteArray());
                        String entity = null;
                        if (opName.equals("create_entity")) {
                            entity = bytes((Message) field(body, "type"), "md5").toStringUtf8();
                        }
                        target =
                                id
                                        + " "
                                        + (entity != null
                                                ? entity
                                                : context.entities().getOrDefault(id, ""));
                        if ("ClientAvatar".equals(entity)
                                || (entity == null
                                        && "ClientAvatar".equals(context.entities().get(id))))
                            context = context.mmo(MmoContext.empty());
                        context = context.entity(id, entity);
                        if (entity != null && !bytes(body, "info").isEmpty()) {
                            boolean initializesSalt =
                                    direction == Direction.S2C
                                            && (entity.equals("ClientAccount")
                                                    || entity.equals("ClientAvatar"));
                            if (initializesSalt || details.test(tag(direction, type))) {
                                var info = PackedValues.decode(bytes(body, "info").toByteArray());
                                if (initializesSalt && info.isMapValue()) {
                                    // Both client init_from_dict implementations use
                                    // bdict.get('salt', '0').
                                    var supplied = PackedValues.member(info, "salt");
                                    String salt =
                                            supplied == null ? "0" : PackedValues.text(supplied);
                                    if (salt != null) context = context.salt(Direction.C2S, salt);
                                }
                                if (details.test(tag(direction, type))) {
                                    payload = PackedValues.render(info);
                                    typedPayload = DecodedValues.encode(info);
                                }
                            }
                        }
                    }
                    case "entity_message" -> {
                        String id = HexFormat.of().formatHex(bytes(body, "id").toByteArray());
                        int alias = (int) field(body, "localid");
                        if (!id.isEmpty() && alias > 0) context = context.alias(alias, id);
                        if (id.isEmpty())
                            id = context.aliases().getOrDefault(alias, "alias " + alias);
                        target = context.entities().getOrDefault(id, "Unknown entity") + " · " + id;
                        var ref = (Message) field(body, "method");
                        int index = (int) field(ref, "index");
                        method =
                                index >= 0
                                        ? names.resolve(
                                                direction, context.salts().get(direction), index)
                                        : bytes(ref, "md5").toStringUtf8();
                        selector = index >= 0 ? "#" + index : method;
                        type = method == null ? null : catalog.rpc(direction, method);
                        if (!details.test(tag(direction, type))
                                && !"set_send_rpc_salt".equals(method)
                                && !MmoDecoder.contextMethod(method)
                                && catalog.expansions(type).isEmpty()) break;
                        var raw = bytes(body, "parameters");
                        boolean opaque = type != null && type.input().size() > 1;
                        if (!raw.isEmpty() && !opaque) {
                            input = PackedValues.decode(raw.toByteArray());
                        } else {
                            input = opaque ? ValueFactory.newBinary(raw.toByteArray()) : null;
                        }
                        typedPayload =
                                input == null
                                        ? com.google.gson.JsonNull.INSTANCE
                                        : DecodedValues.encode(input);
                        payload =
                                input instanceof Value v
                                        ? PackedValues.render(v)
                                        : "(no parameter bytes)";
                        if (input instanceof Value v
                                && (MmoDecoder.contextMethod(method)
                                        || !catalog.expansions(type).isEmpty())) {
                            var result = mmo.decode(direction, method, type, v, context.mmo());
                            type = result.type();
                            context = context.mmo(result.context());
                            children = result.messages();
                        }
                        if ("set_send_rpc_salt".equals(method) && input instanceof Value v) {
                            Value salt =
                                    v.isArrayValue() && v.asArrayValue().size() > 0
                                            ? v.asArrayValue().get(0)
                                            : v.isMapValue() ? PackedValues.member(v, "Str") : null;
                            String saltText = PackedValues.text(salt);
                            if (saltText != null)
                                context = context.salt(direction.opposite(), saltText);
                        }
                    }
                }
                if (details.test(tag(direction, type)) && (type != null || selector != null))
                    args = bind(catalog, type, input, typedArgs);
            }
        } catch (IOException | RuntimeException ex) {
            failure = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
        }
        return new DecodedMessage(
                ordinal,
                opName,
                type,
                method,
                selector,
                target,
                body,
                payload,
                Collections.unmodifiableMap(args),
                failure,
                context,
                typedPayload,
                Collections.unmodifiableMap(typedArgs),
                children);
    }

    private static String tag(Direction direction, MessageCatalog.Type type) {
        return type == null ? direction.catalogName + "::Gate::Unknowns" : type.tag();
    }

    public static Map<String, String> bind(
            MessageCatalog catalog,
            MessageCatalog.Type type,
            Object input,
            Map<String, com.google.gson.JsonElement> typed) {
        var result = new LinkedHashMap<String, String>();
        String kind = input instanceof Value v && v.isArrayValue() ? "array" : "object";
        var mapped = new HashSet<Integer>();
        var bindings = type == null ? List.<MessageCatalog.Binding>of() : catalog.bindings(type);
        for (var binding : bindings) {
            var path = binding.sources().getOrDefault(kind, binding.sources().get("any"));
            Object value = path == null ? null : resolve(input, path);
            if (path != null && input instanceof Value v && v.isArrayValue() && value != null) {
                if (path.isEmpty()) for (int i = 0; i < v.asArrayValue().size(); i++) mapped.add(i);
                else if (path.getFirst().isNumber()) mapped.add(path.getFirst().getAsInt());
            }
            result.put(binding.name(), display(value));
            typed.put(binding.name(), DecodedValues.encode(value));
        }
        if (input instanceof Value v && v.isArrayValue()) {
            for (int i = 0; i < v.asArrayValue().size(); i++)
                if (!mapped.contains(i)) {
                    result.put("[" + i + "] No mapping", display(v.asArrayValue().get(i)));
                    typed.put(
                            "[" + i + "] No mapping",
                            DecodedValues.encode(v.asArrayValue().get(i)));
                }
        }
        return result;
    }

    static Object resolve(Object value, List<JsonPrimitive> path) {
        for (var key : path) {
            if (value instanceof Message m) value = field(m, key.getAsString());
            else if (value instanceof Value v && v.isArrayValue() && key.isNumber()) {
                int i = key.getAsInt();
                value = i >= 0 && i < v.asArrayValue().size() ? v.asArrayValue().get(i) : null;
            } else if (value instanceof Value v && v.isMapValue())
                value = PackedValues.member(v, key.getAsString());
            else return null;
        }
        return value;
    }

    private static String display(Object value) {
        if (value == null) return "(absent)";
        if (value instanceof Value v) return PackedValues.render(v);
        if (value instanceof ByteString b)
            return b.isValidUtf8() && b.toStringUtf8().chars().allMatch(c -> c >= 32)
                    ? b.toStringUtf8()
                    : HexFormat.of().formatHex(b.toByteArray());
        return value.toString();
    }
}
