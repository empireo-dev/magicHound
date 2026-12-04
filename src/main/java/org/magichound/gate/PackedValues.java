package org.magichound.gate;

import org.msgpack.core.*;
import org.msgpack.value.*;

import java.io.*;
import java.util.HexFormat;

/** Decode a single value with bounds before allocating collections advertised by the input. */
public final class PackedValues {
    /** Python byte strings and Unicode strings can both represent protocol text. */
    public static String text(Value value) {
        if (value == null) return null;
        if (value.isStringValue()) return value.asStringValue().asString();
        if (value.isBinaryValue()) {
            var bytes =
                    com.google.protobuf.ByteString.copyFrom(value.asBinaryValue().asByteArray());
            if (bytes.isValidUtf8()) return bytes.toStringUtf8();
        }
        return null;
    }

    static Value member(Value value, String key) {
        if (!value.isMapValue()) return null;
        var map = value.asMapValue().map();
        var found = map.get(ValueFactory.newString(key));
        return found != null
                ? found
                : map.get(
                        ValueFactory.newBinary(
                                key.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    public static Value decode(byte[] bytes) throws IOException {
        try (var in = MessagePack.newDefaultUnpacker(bytes)) {
            Value value = read(in, bytes.length, 0);
            if (in.hasNext()) throw new IOException("Trailing MessagePack values");
            return value;
        }
    }

    private static Value read(MessageUnpacker in, int size, int depth) throws IOException {
        if (depth > 64) throw new IOException("MessagePack nesting exceeds 64");
        var kind = in.getNextFormat().getValueType();
        return switch (kind) {
            case ARRAY, MAP -> {
                boolean map = kind == ValueType.MAP;
                long slots = map ? 2L * in.unpackMapHeader() : in.unpackArrayHeader();
                if (slots < 0 || slots > 1_000_000 || slots > size - in.getTotalReadBytes())
                    throw new IOException("Invalid MessagePack container length " + slots);
                var values = new Value[(int) slots];
                for (int i = 0; i < values.length; i++) values[i] = read(in, size, depth + 1);
                yield map ? ValueFactory.newMap(values) : ValueFactory.newArray(values);
            }
            case BINARY, STRING, EXTENSION -> {
                byte tag = 0;
                int length;
                if (kind == ValueType.EXTENSION) {
                    var header = in.unpackExtensionTypeHeader();
                    tag = header.getType();
                    length = header.getLength();
                } else
                    length =
                            kind == ValueType.STRING
                                    ? in.unpackRawStringHeader()
                                    : in.unpackBinaryHeader();
                if (length < 0 || length > size - in.getTotalReadBytes())
                    throw new IOException("Incomplete value");
                var raw = in.readPayload(length);
                yield switch (kind) {
                    case BINARY -> ValueFactory.newBinary(raw);
                    case STRING -> ValueFactory.newString(raw);
                    default -> ValueFactory.newExtension(tag, raw);
                };
            }
            default -> in.unpackValue();
        };
    }

    static String render(Value value) {
        if (value.isExtensionValue()) {
            var ext = value.asExtensionValue();
            String type =
                    switch (ext.getType()) {
                        case 42 -> "ObjectId";
                        case 43 -> "datetime";
                        case 44 -> "binary";
                        default -> "ext " + ext.getType();
                    };
            return type + "(" + HexFormat.of().formatHex(ext.getData()) + ")";
        }
        if (value.isBinaryValue())
            return "bytes(" + HexFormat.of().formatHex(value.asBinaryValue().asByteArray()) + ")";
        if (value.isArrayValue())
            return value.asArrayValue().list().stream()
                    .map(PackedValues::render)
                    .collect(java.util.stream.Collectors.joining(", ", "[", "]"));
        if (value.isMapValue()) {
            var pairs = value.asMapValue().getKeyValueArray();
            var result = new java.util.StringJoiner(", ", "{", "}");
            for (int i = 0; i < pairs.length; i += 2)
                result.add(render(pairs[i]) + ": " + render(pairs[i + 1]));
            return result.toString();
        }
        return value.toJson();
    }
}
