package org.magichound.session;

import com.google.gson.Gson;

import java.util.*;

/** Disabled switches are sparse. Children keep their own selections when a parent is disabled. */
public final class DashboardPreset {
    public final Set<String> untracked = new HashSet<>();
    public final List<String> panels = new ArrayList<>(List.of("", "Gate"));
    public final Map<String, Double> panelHeights = new HashMap<>();
    public final Map<Integer, List<Double>> columnDividers = new HashMap<>();
    public final Map<Integer, List<List<String>>> panelLayout = new HashMap<>();
    public boolean sync = true;
    public boolean follow = true;

    /** Direction is evidence in the catalog; it is not a separate dashboard selection. */
    public static String groupKey(String tag) {
        for (String direction : List.of("client_to_server", "server_to_client")) {
            if (tag.equals(direction)) return "Gate";
            if (tag.startsWith(direction + "::")) return tag.substring(direction.length() + 2);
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

    public boolean tracked(MessageRow row) {
        return tracked(row.tag()) || row.children().stream().anyMatch(c -> tracked(c.tag()));
    }

    public void select(String key, boolean on) {
        key = groupKey(key);
        if (on) untracked.remove(key);
        else untracked.add(key);
    }

    public String json() {
        return new Gson().toJson(this);
    }

    public static DashboardPreset parse(String text) {
        var p = new Gson().fromJson(text, DashboardPreset.class);
        if (p == null || p.panels == null || p.panels.contains(null) || p.untracked == null)
            throw new IllegalArgumentException("Invalid dashboard preset");
        migrate(p.untracked);
        p.untracked.remove(""); // Removed All Traffic filter must not leave every group locked off.
        // Gson ignores the removed legacy unrecorded field: it cannot restrict recording.
        var panels = p.panels.stream().map(DashboardPreset::groupKey).distinct().toList();
        p.panels.clear();
        p.panels.addAll(panels);
        // Old row-span heights are intentionally ignored; current sizes are logical pixels.
        p.panelHeights
                .entrySet()
                .removeIf(
                        e ->
                                e.getValue() == null
                                        || !Double.isFinite(e.getValue())
                                        || e.getValue() < 96);
        return p;
    }

    private static void migrate(Set<String> keys) {
        var mapped = keys.stream().map(DashboardPreset::groupKey).toList();
        keys.clear();
        keys.addAll(mapped);
    }
}
