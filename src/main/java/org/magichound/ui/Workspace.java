package org.magichound.ui;

import com.google.gson.*;

import org.magichound.catalog.MessageCatalog;
import org.magichound.session.*;

import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;

/** Application preferences plus an explicitly opened, continuously saved session file. */
final class Workspace implements AutoCloseable {
    private final Path directory;
    private final FileChannel lockChannel;
    private final FileLock lock;
    private final MessageCatalog catalog;
    final List<Path> recents = new ArrayList<>();
    Path destination;
    String name;
    Path targetExecutable;
    String captureInterface = "Automatic", captureInterfaceName = "Automatic";
    CaptureSession run;

    Workspace(Path directory, MessageCatalog catalog) throws Exception {
        this.catalog = catalog;
        this.directory = Files.createDirectories(directory);
        lockChannel =
                FileChannel.open(
                        directory.resolve("workspace.lock"),
                        StandardOpenOption.CREATE,
                        StandardOpenOption.WRITE);
        lock = lockChannel.tryLock();
        if (lock == null) {
            lockChannel.close();
            throw new IOException("Magic Hound is already open");
        }
        try {
            var state =
                    Files.exists(stateFile())
                            ? JsonParser.parseString(Files.readString(stateFile()))
                                    .getAsJsonObject()
                            : new JsonObject();
            if (state.has("targetExecutable"))
                targetExecutable = Path.of(state.get("targetExecutable").getAsString());
            if (state.has("captureInterface"))
                captureInterface = state.get("captureInterface").getAsString();
            if (state.has("captureInterfaceName"))
                captureInterfaceName = state.get("captureInterfaceName").getAsString();
            if (state.has("recents"))
                for (var entry : state.getAsJsonArray("recents")) {
                    var path = Path.of(entry.getAsString()).toAbsolutePath().normalize();
                    if (!recents.contains(path) && recents.size() < 10) recents.add(path);
                }
            var preset =
                    state.has("preset")
                            ? DashboardPreset.parse(state.get("preset").toString())
                            : new DashboardPreset();
            // Never restore a hidden working database or reopen the last project implicitly.
            run = new CaptureSession(catalog, SessionStore.memory(), preset);
            persist();
        } catch (Exception ex) {
            if (run != null) run.close();
            lock.release();
            lockChannel.close();
            throw ex;
        }
    }

    private Path stateFile() {
        return directory.resolve("workspace.json");
    }

    void persist() throws IOException {
        try {
            run.persistPreset();
        } catch (java.sql.SQLException ex) {
            throw new IOException(ex);
        }
        var state = new JsonObject();
        if (targetExecutable != null)
            state.addProperty("targetExecutable", targetExecutable.toString());
        state.add("preset", JsonParser.parseString(run.preset.json()));
        state.addProperty("captureInterface", captureInterface);
        state.addProperty("captureInterfaceName", captureInterfaceName);
        var recent = new JsonArray();
        recents.forEach(path -> recent.add(path.toString()));
        state.add("recents", recent);
        var temp = directory.resolve("workspace.tmp");
        Files.writeString(temp, state.toString());
        Files.move(
                temp,
                stateFile(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
    }

    private void selected(Path file) throws IOException {
        destination = file.toAbsolutePath().normalize();
        name = destination.getFileName().toString();
        recents.remove(destination);
        recents.addFirst(destination);
        while (recents.size() > 10) recents.removeLast();
        persist();
    }

    void create(Path file, boolean includeBuffer) throws Exception {
        var target = file.toAbsolutePath().normalize();
        if (Files.exists(target))
            throw new IOException("Choose a new filename; a session already exists there");
        if (destination == null && includeBuffer) {
            run.save(target);
            var opened = SessionStore.openWritable(target);
            run.attach(opened.store());
            selected(target);
            return;
        }
        try (var empty = SessionStore.memory()) {
            empty.save(target, run.preset);
        }
        switchTo(SessionStore.openWritable(target), true);
        selected(target);
    }

    /** Save As branches the current file and continues writing into the chosen copy. */
    void save(Path file) throws IOException {
        if (destination == null) throw new IOException("Create or open a session first");
        var target = file.toAbsolutePath().normalize();
        if (Files.exists(target) && Files.isSameFile(destination, target)) {
            persist();
            return;
        }
        run.save(target);
        try {
            var opened = SessionStore.openWritable(target);
            run.attach(opened.store());
        } catch (java.sql.SQLException ex) {
            throw new IOException(ex);
        }
        selected(target);
    }

    void replace(Path file) throws Exception {
        var target = file.toAbsolutePath().normalize();
        if (destination != null && Files.isSameFile(destination, target)) return;
        var opened = SessionStore.openWritable(target);
        try {
            opened.store().reprocess(catalog);
        } catch (Exception ex) {
            opened.store().close();
            throw ex;
        }
        switchTo(opened, false);
        selected(target);
    }

    void closeSession() throws Exception {
        if (destination == null) return;
        persist();
        switchTo(new SessionStore.Opened(SessionStore.memory(), run.preset), true);
        destination = null;
        name = null;
        persist();
    }

    private void switchTo(SessionStore.Opened opened, boolean live) throws Exception {
        CaptureSession next;
        try {
            next = new CaptureSession(catalog, opened.store(), opened.preset());
            next.recordedRows();
        } catch (Exception ex) {
            opened.store().close();
            throw ex;
        }
        var old = run;
        try {
            old.persistPreset();
            old.recording(false);
            next.tracking(live);
        } catch (Exception ex) {
            try {
                next.close();
            } catch (Exception close) {
                ex.addSuppressed(close);
            }
            throw ex;
        }
        next.inheritInput(old);
        run = next;
        old.close();
    }

    public void close() throws Exception {
        try {
            persist();
        } finally {
            try {
                run.close();
            } finally {
                lock.release();
                lockChannel.close();
            }
        }
    }
}
