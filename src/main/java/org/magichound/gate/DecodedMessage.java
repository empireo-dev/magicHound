package org.magichound.gate;

import com.google.protobuf.DynamicMessage;

import org.magichound.catalog.MessageCatalog.Type;

import java.util.*;

public record DecodedMessage(
        int ordinal,
        String operation,
        Type type,
        String method,
        String selector,
        String target,
        DynamicMessage protobuf,
        String payload,
        Map<String, String> arguments,
        String failure,
        GateConnectionContext nextContext) {
    public String classification() {
        if (failure != null) return "Failed";
        return type == null ? "Unknown" : "Known";
    }

    public String label() {
        if (type != null) return method == null ? operation : method;
        return classification() + " · " + (selector == null ? operation : selector);
    }

    public String tag(Direction direction) {
        if (failure != null || type == null)
            return direction.catalogName + "::Gate::" + (failure != null ? "Failed" : "Unknowns");
        return type.tag();
    }

    public String summary() {
        if (failure != null) return failure;
        if (type == null) return operation;
        var values = new ArrayList<>(arguments.values());
        var result = new StringJoiner("   ");
        for (var key : type.previews()) {
            if (key.position() < values.size())
                result.add(key.label() + " " + values.get(key.position()));
        }
        String text = result.toString();
        return text.length() <= 160 ? text : text.substring(0, 157) + "…";
    }
}
