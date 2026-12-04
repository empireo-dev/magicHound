package org.magichound.gate;

import com.google.gson.*;

import org.magichound.catalog.MessageCatalog;
import org.msgpack.value.Value;

import java.util.*;

/** Executes the library's MMO expansions at a decoded RPC boundary; never guesses wire framing. */
public final class MmoDecoder {
    public record Result(MessageCatalog.Type type, MmoContext context, List<MmoMessage> messages) {}

    private final MessageCatalog catalog;

    public MmoDecoder(MessageCatalog catalog) {
        this.catalog = catalog;
    }

    public static boolean contextMethod(String method) {
        return Set.of(
                        "to_bind_space",
                        "to_bind_kcp_result",
                        "pre_enter_area",
                        "pre_enter_area_by_server",
                        "send_to_space_scene",
                        "send_to_space_scene_directly")
                .contains(method == null ? "" : method);
    }

    public Result decode(
            Direction direction,
            String method,
            MessageCatalog.Type type,
            Value args,
            MmoContext previous) {
        MmoContext context = previous == null ? MmoContext.empty() : previous;
        var env = new HashMap<String, Value>();
        env.put("rpc_arguments", args);
        Integer scoped = catalog.scoped(direction, method);
        if (scoped != null) type = resolve(scoped, env).type();
        if (direction == Direction.S2C) {
            if ("to_bind_space".equals(method)) context = context.bind(args);
            if ("pre_enter_area".equals(method) || "pre_enter_area_by_server".equals(method))
                context = context.enter(args);
            if ("send_to_space_scene".equals(method)
                    || "send_to_space_scene_directly".equals(method)) {
                Value area = MmoContext.at(args, 0), batch = MmoContext.at(args, 1);
                if (batch != null && batch.isArrayValue())
                    for (Value operation : batch.asArrayValue()) {
                        if (validOperation(operation)
                                && "sync_space_info"
                                        .equals(MmoContext.text(MmoContext.at(operation, 0)))) {
                            Value info = MmoContext.at(MmoContext.at(operation, 1), 0);
                            if (info == null) {
                                Value kwargs = MmoContext.at(operation, 2);
                                if (kwargs != null && kwargs.isMapValue())
                                    info = PackedValues.member(kwargs, "space_info");
                            }
                            context = context.sync(area, info);
                        }
                    }
            }
        } else if ("to_bind_kcp_result".equals(method)
                && "2".equals(MmoContext.text(MmoContext.at(args, 5)))) context = context.failure();
        return new Result(type, context, expand(type, env, "rpc", 0));
    }

    private record Resolution(MessageCatalog.Type type, List<Integer> candidates, String note) {}

    private Resolution resolve(int id, Map<String, Value> env) {
        for (int limit = 0; limit < 12; limit++) {
            var step = catalog.step(id);
            if (step == null)
                return new Resolution(null, List.of(), "Missing classification step " + id);
            Value input = path(env, step.path());
            if (step.scheme().equals("session-mmo-s2c-resolve-component-handler")) {
                String method = MmoContext.text(input);
                var ids =
                        catalog.table("dispatch-mmo-s2c-component-handler").entrySet().stream()
                                .filter(e -> e.getValue().label().equals(method))
                                .map(e -> e.getValue().message())
                                .filter(Objects::nonNull)
                                .distinct()
                                .sorted()
                                .toList();
                return new Resolution(
                        ids.size() == 1 ? catalog.type(ids.getFirst()) : null,
                        ids,
                        ids.size() > 1
                                ? "Active component/rpc_map registration is unknown; receiver is"
                                        + " ambiguous"
                                : ids.isEmpty()
                                        ? "Operation not in the receiver catalog"
                                        : "Unique catalog receiver; active component not observed");
            }
            if (!step.kind().equals("dispatch"))
                return new Resolution(null, List.of(), "Decoder unavailable: " + step.scheme());
            var entry = catalog.table(step.scheme()).get(MmoContext.text(input));
            if (entry != null && entry.message() != null)
                return new Resolution(catalog.type(entry.message()), List.of(), null);
            if (entry != null && entry.next() != null) {
                id = entry.next();
                continue;
            }
            if (step.message() != null)
                return new Resolution(catalog.type(step.message()), List.of(), null);
            if (step.next() != null) {
                id = step.next();
                continue;
            }
            return new Resolution(null, List.of(), "Selector not in " + step.scheme());
        }
        return new Resolution(null, List.of(), "Classification depth exceeded");
    }

    private List<MmoMessage> expand(
            MessageCatalog.Type parent, Map<String, Value> env, String prefix, int depth) {
        var children = new ArrayList<MmoMessage>();
        if (depth >= 8) return children;
        for (var expansion : catalog.expansions(parent)) {
            Value source = path(env, expansion.path());
            String path = prefix + "/" + expansion.name();
            if (expansion.cardinality().equals("many")) {
                if (source == null || !source.isArrayValue()) {
                    children.add(
                            problem(
                                    path,
                                    source,
                                    "Failed",
                                    "Expected a list for " + expansion.name()));
                    continue;
                }
                int i = 0;
                for (Value item : source.asArrayValue())
                    children.add(child(expansion, env, item, path + "/" + i++, depth));
            } else children.add(child(expansion, env, source, path, depth));
        }
        return List.copyOf(children);
    }

    private MmoMessage child(
            MessageCatalog.Expansion expansion,
            Map<String, Value> parent,
            Value item,
            String path,
            int depth) {
        try {
            var env = new HashMap<>(parent);
            env.put(expansion.output(), item);
            if (expansion.output().equals("mmo_scene_operation")) {
                if (!validOperation(item))
                    return problem(
                            path, item, "Failed", "Expected [name, args] or [name, args, kwargs]");
            }
            var result = resolve(expansion.step(), env);
            var type = result.type();
            String name = MmoContext.text(MmoContext.at(item, 0));
            if (name == null || !expansion.output().equals("mmo_scene_operation")) {
                var step = catalog.step(expansion.step());
                name =
                        step != null && step.kind().equals("dispatch")
                                ? MmoContext.text(path(env, step.path()))
                                : expansion.name();
            }
            var arguments = new LinkedHashMap<String, JsonElement>();
            if (type != null) {
                Value input = input(env, type.input());
                GateDecoder.bind(catalog, type, input, arguments);
                // Receiver signatures can be supplied with keyword arguments rather than positions.
                Value kwargs = MmoContext.at(env.get("mmo_scene_operation"), 2);
                if (kwargs != null && kwargs.isMapValue())
                    for (String key : new ArrayList<>(arguments.keySet())) {
                        JsonElement value = arguments.get(key);
                        if (value.isJsonObject()
                                && value.getAsJsonObject().has("$type")
                                && value.getAsJsonObject()
                                        .get("$type")
                                        .getAsString()
                                        .equals("absent")) {
                            Value kw = PackedValues.member(kwargs, key);
                            if (kw != null) arguments.put(key, DecodedValues.encode(kw));
                        }
                    }
            }
            var nested = expand(type, env, path, depth + 1);
            return new MmoMessage(
                    path,
                    name,
                    type,
                    type != null
                            ? "Known"
                            : result.candidates().size() > 1 ? "Ambiguous" : "Unknown",
                    result.note(),
                    result.candidates(),
                    DecodedValues.encode(item),
                    Collections.unmodifiableMap(arguments),
                    nested);
        } catch (RuntimeException ex) {
            return problem(path, item, "Failed", ex.getMessage());
        }
    }

    private static MmoMessage problem(String path, Value item, String state, String note) {
        return new MmoMessage(
                path,
                "Unresolved MMO item",
                null,
                state,
                note,
                List.of(),
                DecodedValues.encode(item),
                Map.of(),
                List.of());
    }

    private static boolean validOperation(Value item) {
        return item != null
                && item.isArrayValue()
                && item.asArrayValue().size() >= 2
                && item.asArrayValue().size() <= 3
                && PackedValues.text(MmoContext.at(item, 0)) != null
                && MmoContext.at(item, 1).isArrayValue()
                && (item.asArrayValue().size() == 2 || MmoContext.at(item, 2).isMapValue());
    }

    private static Value input(Map<String, Value> env, List<String> path) {
        var keys = new ArrayList<JsonPrimitive>();
        for (String key : path)
            keys.add(
                    key.matches("[0-9]+")
                            ? new JsonPrimitive(Integer.parseInt(key))
                            : new JsonPrimitive(key));
        return path(env, keys);
    }

    private static Value path(Map<String, Value> env, List<JsonPrimitive> path) {
        if (path.isEmpty()) return null;
        Object value =
                GateDecoder.resolve(
                        env.get(path.getFirst().getAsString()), path.subList(1, path.size()));
        return value instanceof Value v ? v : null;
    }
}
