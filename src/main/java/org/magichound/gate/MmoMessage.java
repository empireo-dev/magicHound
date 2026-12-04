package org.magichound.gate;

import com.google.gson.JsonElement;

import org.magichound.catalog.MessageCatalog;

import java.util.*;

/** A classified child within an original frame, never a replacement for its raw evidence. */
public record MmoMessage(
        String path,
        String name,
        MessageCatalog.Type type,
        String classification,
        String note,
        List<Integer> candidates,
        JsonElement payload,
        Map<String, JsonElement> arguments,
        List<MmoMessage> children) {
    public List<MmoMessage> flattened() {
        var list = new ArrayList<MmoMessage>();
        list.add(this);
        children.forEach(child -> list.addAll(child.flattened()));
        return list;
    }
}
