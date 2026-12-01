package org.magichound.catalog;

import com.google.gson.*;
import com.google.protobuf.DescriptorProtos.FileDescriptorSet;
import com.google.protobuf.Descriptors.*;
import com.google.protobuf.Descriptors.FileDescriptor;

import org.magichound.gate.Direction;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPInputStream;

public final class MessageCatalog {
    public record Preview(int position, String label) {}

    public record Type(
            int id,
            String title,
            String tag,
            int scheme,
            List<String> input,
            List<Preview> previews) {}

    public record Binding(String name, Map<String, List<JsonPrimitive>> sources) {}

    private record Data(
            List<Type> types,
            Map<String, Map<String, Integer>> methods,
            Map<String, List<String>> names,
            Map<Integer, List<Binding>> bindings) {}

    private final Data data;
    private final Map<String, Descriptor> descriptors = new HashMap<>();
    private final Map<Integer, Type> byId = new HashMap<>();
    private final Map<String, Type> setup = new HashMap<>();

    public MessageCatalog() throws IOException, DescriptorValidationException {
        try (var stream = new GZIPInputStream(resource("messages.json.gz"));
                var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            data = new Gson().fromJson(reader, Data.class);
        }
        for (Type type : data.types) {
            byId.put(type.id, type);
            var parts = type.tag.split("::");
            if (!type.input.contains("rpc_arguments") && parts.length == 4)
                setup.put(parts[0] + "/" + parts[3], type);
        }
        try (var stream = resource("gateway.pb")) {
            var pending = new ArrayList<>(FileDescriptorSet.parseFrom(stream).getFileList());
            var files = new HashMap<String, FileDescriptor>();
            while (!pending.isEmpty()) {
                int before = pending.size();
                for (var it = pending.iterator(); it.hasNext(); ) {
                    var file = it.next();
                    if (!files.keySet().containsAll(file.getDependencyList())) continue;
                    var deps =
                            file.getDependencyList().stream()
                                    .map(files::get)
                                    .toArray(FileDescriptor[]::new);
                    var descriptor = FileDescriptor.buildFrom(file, deps);
                    files.put(file.getName(), descriptor);
                    descriptor.getMessageTypes().forEach(d -> descriptors.put(d.getFullName(), d));
                    it.remove();
                }
                if (before == pending.size()) throw new IOException("Missing Protobuf dependency");
            }
        }
    }

    private static InputStream resource(String name) throws IOException {
        var input = MessageCatalog.class.getResourceAsStream("/catalog/" + name);
        if (input == null) throw new IOException("Missing catalog resource " + name);
        return input;
    }

    public List<Type> types() {
        return data.types;
    }

    public Descriptor descriptor(String fullName) {
        return descriptors.get(fullName);
    }

    public Type rpc(Direction direction, String method) {
        return byId.get(data.methods.get(direction.key()).get(method));
    }

    public List<String> names(Direction direction) {
        return data.names.get(direction.key());
    }

    public List<Binding> bindings(Type type) {
        return data.bindings.getOrDefault(type.scheme, List.of());
    }

    public Type setup(Direction direction, String operation) {
        return setup.get(direction.catalogName + "/" + operation);
    }

    public GateOperations.Operation operation(Direction direction, int ordinal) {
        for (var op : GateOperations.ALL)
            if (op.ordinal() == ordinal && op.direction().equals(direction.key())) return op;
        return null;
    }
}
