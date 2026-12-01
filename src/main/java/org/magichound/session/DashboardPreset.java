package org.magichound.session;

import com.google.gson.Gson;

import java.util.*;

/** Disabled switches are sparse. Children keep their own selections when a parent is disabled. */
public final class DashboardPreset {
    public final Set<String> untracked = new HashSet<>();
    public final Set<String> unrecorded = new HashSet<>();
    public final List<String> panels = new ArrayList<>(List.of("", "server_to_client::Gate"));
    public final Map<String, Integer> heights = new HashMap<>();
    public boolean sync = true;
    public boolean follow = true;

    public static boolean includes(String group, String tag) {
        return group.isEmpty() || tag.equals(group) || tag.startsWith(group + "::");
    }

    private static boolean enabled(String tag, Set<String> disabled) {
        if (disabled.contains("")) return false;
        while (!tag.isEmpty()) {
            if (disabled.contains(tag)) return false;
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
        return p;
    }
}
