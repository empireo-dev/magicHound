package org.magichound.gate;

import com.google.gson.*;
import com.google.protobuf.*;

import org.msgpack.value.Value;

import java.math.BigInteger;
import java.util.Base64;

/** Lossless JSON projection of the values already parsed by the shared decoder. */
public final class DecodedValues {
    private DecodedValues() {}

    public static JsonElement encode(Object value) {
        if (value == null) {
            var o = new JsonObject();
            o.addProperty("$type", "absent");
            return o;
        }
        if (value instanceof Value v) {
            return switch (v.getValueType()) {
                case NIL -> JsonNull.INSTANCE;
                case BOOLEAN -> new JsonPrimitive(v.asBooleanValue().getBoolean());
                case INTEGER -> integer(v.asIntegerValue().asBigInteger());
                case FLOAT -> number(v.asFloatValue().toDouble());
                case STRING -> new JsonPrimitive(v.asStringValue().asString());
                case BINARY -> binary(v.asBinaryValue().asByteArray());
                case EXTENSION -> {
                    var o = binary(v.asExtensionValue().getData());
                    o.addProperty("$type", "extension");
                    o.addProperty("tag", v.asExtensionValue().getType());
                    yield o;
                }
                case ARRAY -> {
                    var a = new JsonArray();
                    v.asArrayValue().forEach(x -> a.add(encode(x)));
                    yield a;
                }
                case MAP -> {
                    var o = new JsonObject();
                    o.addProperty("$type", "map");
                    var a = new JsonArray();
                    var pairs = v.asMapValue().getKeyValueArray();
                    for (int i = 0; i < pairs.length; i += 2) {
                        var entry = new JsonObject();
                        entry.add("key", encode(pairs[i]));
                        entry.add("value", encode(pairs[i + 1]));
                        a.add(entry);
                    }
                    o.add("entries", a);
                    yield o;
                }
            };
        }
        if (value instanceof ByteString b) return binary(b.toByteArray());
        if (value instanceof Message m) {
            var o = new JsonObject();
            m.getAllFields().forEach((field, v) -> o.add(field.getName(), protobuf(field, v)));
            if (!m.getUnknownFields().asMap().isEmpty())
                o.add("$unknownFields", binary(m.getUnknownFields().toByteArray()));
            return o;
        }
        if (value instanceof Iterable<?> list) {
            var a = new JsonArray();
            for (var v : list) a.add(encode(v));
            return a;
        }
        if (value instanceof Boolean b) return new JsonPrimitive(b);
        if (value instanceof Float || value instanceof Double)
            return number(((Number) value).doubleValue());
        if (value instanceof Number n) return integer(new BigInteger(n.toString()));
        if (value instanceof Descriptors.EnumValueDescriptor e)
            return new JsonPrimitive(e.getName());
        return new JsonPrimitive(value.toString());
    }

    private static JsonElement protobuf(Descriptors.FieldDescriptor field, Object value) {
        if (value instanceof Iterable<?> list) {
            var array = new JsonArray();
            for (var item : list) array.add(protobuf(field, item));
            return array;
        }
        return switch (field.getType()) {
            case UINT32, FIXED32 ->
                    integer(
                            BigInteger.valueOf(
                                    Integer.toUnsignedLong(((Number) value).intValue())));
            case UINT64, FIXED64 ->
                    integer(new BigInteger(Long.toUnsignedString(((Number) value).longValue())));
            default -> encode(value);
        };
    }

    private static JsonElement integer(BigInteger n) {
        if (n.abs().compareTo(BigInteger.valueOf(9007199254740991L)) <= 0)
            return new JsonPrimitive(n);
        var o = new JsonObject();
        o.addProperty("$type", "integer");
        o.addProperty("decimal", n.toString());
        return o;
    }

    private static JsonElement number(double n) {
        if (Double.isFinite(n)) return new JsonPrimitive(n);
        var o = new JsonObject();
        o.addProperty("$type", "float");
        o.addProperty("value", Double.toString(n));
        return o;
    }

    public static JsonObject binary(byte[] bytes) {
        var o = new JsonObject();
        o.addProperty("$type", "binary");
        o.addProperty("base64", Base64.getEncoder().encodeToString(bytes));
        return o;
    }
}
