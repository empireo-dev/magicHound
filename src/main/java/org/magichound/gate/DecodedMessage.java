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
        GateConnectionContext nextContext,
        com.google.gson.JsonElement payloadValue,
        Map<String, com.google.gson.JsonElement> argumentValues,
        List<MmoMessage> children) {
    public DecodedMessage(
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
            GateConnectionContext nextContext,
            com.google.gson.JsonElement payloadValue,
            Map<String, com.google.gson.JsonElement> argumentValues) {
        this(
                ordinal,
                operation,
                type,
                method,
                selector,
                target,
                protobuf,
                payload,
                arguments,
                failure,
                nextContext,
                payloadValue,
                argumentValues,
                List.of());
    }

    public DecodedMessage(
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
        this(
                ordinal,
                operation,
                type,
                method,
                selector,
                target,
                protobuf,
                payload,
                arguments,
                failure,
                nextContext,
                com.google.gson.JsonNull.INSTANCE,
                Map.of());
    }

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
            return direction.catalogName
                    + (operation.startsWith("Direct") ? "::Direct::" : "::Gate::")
                    + (failure != null ? "Failed" : "Unknowns");
        return type.tag();
    }

    public String summary() {
        if (failure != null) return failure;
        if (!children.isEmpty()) {
            String text =
                    children.stream()
                            .map(
                                    c ->
                                            c.name()
                                                    + (c.classification().equals("Known")
                                                            ? ""
                                                            : " [" + c.classification() + "]"))
                            .collect(java.util.stream.Collectors.joining(", "));
            return text.length() <= 160 ? text : text.substring(0, 157) + "…";
        }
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
