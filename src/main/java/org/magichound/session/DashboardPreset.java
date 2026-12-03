package org.magichound.session;

import com.google.gson.Gson;

import java.util.*;

/** Disabled switches are sparse. Children keep their own selections when a parent is disabled. */
public final class DashboardPreset {
    public final Set<String> untracked = new HashSet<>();
    public final Set<String> unrecorded = new HashSet<>();
    public final List<String> panels = new ArrayList<>(List.of("", "Gate"));
    public final Map<String, Integer> heights = new HashMap<>();
    public boolean sync = true;
    public boolean follow = true;

    /** Direction is evidence in the catalog; it is not a separate dashboard selection. */
    public static String groupKey(String tag) {
        for (String direction : List.of("client_to_server", "server_to_client")) {
            if (tag.equals(direction)) return "Gate";
            if (tag.startsWith(direction + "::Gate")) return tag.substring(direction.length() + 2);
        }
        return tag;
    }

    public static boolean includes(String group, String tag) {
        group = groupKey(group);
        tag = groupKey(tag);
        return group.isEmpty() || tag.equals(group) || tag.startsWith(group + "::");
    }

    private static boolean enabled(String tag, Set<String> disabled) {
        tag = groupKey(tag);
        if (disabled.contains("")) return false;
        while (!tag.isEmpty()) {
            String path = tag;
            if (disabled.stream().anyMatch(key -> groupKey(key).equals(path))) return false;
            int split = tag.lastIndexOf("::");
            if (split < 0) break;
            tag = tag.substring(0, split);
        }
        return true;
    }

    public boolean tracked(String tag) {
        return enabled(tag, untracked);
    }

    public boolean recorded(String tag) {
        return tracked(tag) && enabled(tag, unrecorded);
    }

    public void select(String key, boolean recordSwitch, boolean on) {
        key = groupKey(key);
        var disabled = recordSwitch ? unrecorded : untracked;
        if (on) disabled.remove(key);
        else disabled.add(key);
        if (recordSwitch && on) untracked.remove(key);
        if (!recordSwitch && !on) unrecorded.add(key);
    }

    public String json() {
        return new Gson().toJson(this);
    }

    public static DashboardPreset parse(String text) {
        var p = new Gson().fromJson(text, DashboardPreset.class);
        if (p == null
                || p.panels == null
                || p.panels.contains(null)
                || p.untracked == null
                || p.unrecorded == null)
            throw new IllegalArgumentException("Invalid dashboard preset");
        migrate(p.untracked);
        migrate(p.unrecorded);
        var panels = p.panels.stream().map(DashboardPreset::groupKey).distinct().toList();
        p.panels.clear();
        p.panels.addAll(panels);
        var heights = new HashMap<String, Integer>();
        p.heights.forEach((key, value) -> heights.merge(groupKey(key), value, Math::max));
        p.heights.clear();
        p.heights.putAll(heights);
        return p;
    }

    private static void migrate(Set<String> keys) {
        var mapped = keys.stream().map(DashboardPreset::groupKey).toList();
        keys.clear();
        keys.addAll(mapped);
    }
}
