package org.magichound.gate;

import java.util.*;

/**
 * Immutable routing state immediately before a recorded frame. IDs use the original bytes in hex.
 */
public record GateConnectionContext(
        Map<String, String> entities,
        Map<Integer, String> aliases,
        Map<Direction, String> salts,
        MmoContext mmo) {
    public GateConnectionContext {
        entities = Map.copyOf(entities);
        aliases = Map.copyOf(aliases);
        salts = Map.copyOf(salts);
    }

    public GateConnectionContext(
            Map<String, String> entities,
            Map<Integer, String> aliases,
            Map<Direction, String> salts) {
        this(entities, aliases, salts, null);
    }

    public GateConnectionContext mmo(MmoContext value) {
        return new GateConnectionContext(entities, aliases, salts, value);
    }

    public static GateConnectionContext empty() {
        return new GateConnectionContext(Map.of(), Map.of(), Map.of());
    }

    public GateConnectionContext entity(String id, String type) {
        var next = new HashMap<>(entities);
        if (type == null) next.remove(id);
        else next.put(id, type);
        var remaining = new HashMap<>(aliases);
        if (type == null) remaining.values().removeIf(id::equals);
        return new GateConnectionContext(next, remaining, salts, mmo);
    }

    public GateConnectionContext alias(int number, String id) {
        if (id.equals(aliases.get(number))) return this;
        var next = new HashMap<>(aliases);
        next.put(number, id);
        return new GateConnectionContext(entities, next, salts, mmo);
    }

    public GateConnectionContext salt(Direction direction, String value) {
        var next = new EnumMap<Direction, String>(Direction.class);
        next.putAll(salts);
        next.put(direction, value);
        return new GateConnectionContext(entities, aliases, next, mmo);
    }
}
