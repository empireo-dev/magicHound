package org.magichound.gate;

import org.magichound.catalog.MessageCatalog;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

final class RpcNames {
    private record Index(String salt, Map<Integer, String> names) {}

    private final MessageCatalog catalog;
    private final EnumMap<Direction, Index> cache = new EnumMap<>(Direction.class);

    RpcNames(MessageCatalog catalog) {
        this.catalog = catalog;
    }

    String resolve(Direction direction, String salt, int index) {
        if (salt == null) return null;
        Index active = cache.get(direction);
        if (active == null || !salt.equals(active.salt)) {
            var names = new HashMap<Integer, String>();
            var digest = digest();
            for (String name : catalog.names(direction)) {
                int id = index(name, salt, digest);
                names.merge(id, name, (a, b) -> ""); // An ambiguous index has no resolved name.
            }
            active = new Index(salt, names);
            cache.put(direction, active);
        }
        String result = active.names.get(index);
        return "".equals(result) ? null : result;
    }

    static int index(String name, String salt, MessageDigest digest) {
        var bytes = digest.digest((name + salt).getBytes(StandardCharsets.UTF_8));
        return ByteBuffer.wrap(bytes, 12, 4).getInt() & Integer.MAX_VALUE;
    }

    static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("MD5");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
