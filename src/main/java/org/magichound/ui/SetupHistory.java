package org.magichound.ui;

import com.google.gson.*;

import org.magichound.session.DashboardPreset;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** History entries hold both the panel layout and its selection switches. */
final class SetupHistory {
    private static final int LIMIT = 32;
    private final Path file;
    private final List<String> entries = new ArrayList<>();
    private int at = -1;

    SetupHistory(Path file) throws IOException {
        this.file = file;
        if (Files.exists(file)) {
            var data = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            for (var e : data.getAsJsonArray("entries")) entries.add(e.toString());
            at = data.get("at").getAsInt();
        }
    }

    void remember(DashboardPreset preset) throws IOException {
        String json = preset.json();
        if (at >= 0 && JsonParser.parseString(entries.get(at)).equals(JsonParser.parseString(json)))
            return;
        while (entries.size() > at + 1) entries.removeLast();
        entries.add(json);
        if (entries.size() > LIMIT) entries.removeFirst();
        at = entries.size() - 1;
        save();
    }

    boolean canMove(int delta) {
        return at + delta >= 0 && at + delta < entries.size();
    }

    DashboardPreset move(int delta) throws IOException {
        if (!canMove(delta)) throw new IOException("No more setups in this direction");
        at += delta;
        save();
        return DashboardPreset.parse(entries.get(at));
    }

    private void save() throws IOException {
        var data = new JsonObject();
        var all = new JsonArray();
        entries.forEach(json -> all.add(JsonParser.parseString(json)));
        data.add("entries", all);
        data.addProperty("at", at);
        var temp = Files.createTempFile(file.getParent(), "setup-", ".tmp");
        try {
            Files.writeString(temp, data.toString());
            Files.move(
                    temp,
                    file,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
