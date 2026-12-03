package org.magichound.ui;

import com.google.gson.*;

import org.magichound.catalog.MessageCatalog;
import org.magichound.session.*;

import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;

/** A local working database survives pauses, saves, and application restarts. */
final class Workspace implements AutoCloseable {
    private final Path directory;
    private final FileChannel lockChannel;
    private final FileLock lock;
    private final MessageCatalog catalog;
    private Path database;
    Path destination;
    String name;
    Path targetExecutable;
    String captureInterface = "Automatic";
    String captureInterfaceName = "Automatic";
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
            throw new IOException("The working session is already open");
        }
        var state =
                Files.exists(stateFile())
                        ? JsonParser.parseString(Files.readString(stateFile())).getAsJsonObject()
                        : new JsonObject();
        String filename =
                state.has("database")
                        ? state.get("database").getAsString()
                        : UUID.randomUUID() + ".sqlite";
        database = directory.resolve(filename).normalize();
        if (!directory.equals(database.getParent()))
            throw new IOException("Invalid working database path");
        destination =
                state.has("destination") ? Path.of(state.get("destination").getAsString()) : null;
        name = state.has("name") ? state.get("name").getAsString() : null;
        if (state.has("targetExecutable"))
            targetExecutable = Path.of(state.get("targetExecutable").getAsString());
        if (state.has("captureInterface"))
            captureInterface = state.get("captureInterface").getAsString();
        if (state.has("captureInterfaceName"))
            captureInterfaceName = state.get("captureInterfaceName").getAsString();
        var preset =
                state.has("preset")
                        ? DashboardPreset.parse(state.get("preset").toString())
                        : new DashboardPreset();
        run = new CaptureSession(catalog, new SessionStore(database), preset);
        persist();
    }

    private Path stateFile() {
        return directory.resolve("workspace.json");
    }

    void persist() throws IOException {
        var state = new JsonObject();
        state.addProperty("database", database.getFileName().toString());
        if (name != null) state.addProperty("name", name);
        if (targetExecutable != null)
            state.addProperty("targetExecutable", targetExecutable.toString());
        if (destination != null) state.addProperty("destination", destination.toString());
        state.add("preset", JsonParser.parseString(run.preset.json()));
        state.addProperty("captureInterface", captureInterface);
        state.addProperty("captureInterfaceName", captureInterfaceName);
        var temp = directory.resolve("workspace.tmp");
        Files.writeString(temp, state.toString());
        Files.move(
                temp,
                stateFile(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING);
    }

    void save(Path file) throws IOException {
        run.save(file);
        destination = file.toAbsolutePath();
        name = file.getFileName().toString();
        persist();
    }

    void replace(Path file) throws Exception {
        var path = directory.resolve(UUID.randomUUID() + ".sqlite");
        var opened =
                file == null
                        ? new SessionStore.Opened(new SessionStore(path), run.preset)
                        : SessionStore.open(file, path);
        var next = new CaptureSession(catalog, opened.store(), opened.preset());
        var old = run;
        var previous = database;
        var oldName = name;
        var oldDestination = destination;
        try {
            next.recordedRows(); // Validate browsing data before replacing a recoverable session.
            next.tracking(file == null);
            next.inheritInput(old);
            run = next;
            database = path;
            destination = file;
            name = file == null ? null : file.getFileName().toString();
            persist();
        } catch (Exception ex) {
            run = old;
            database = previous;
            destination = oldDestination;
            name = oldName;
            next.close();
            Files.deleteIfExists(path);
            throw ex;
        }
        old.close();
        Files.deleteIfExists(previous);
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
