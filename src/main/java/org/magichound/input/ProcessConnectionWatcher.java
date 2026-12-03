package org.magichound.input;

import java.io.*;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Consumer;

/** Sample the Windows TCP and UDP owner tables for processes running the selected executable. */
public final class ProcessConnectionWatcher implements Closeable {
    public record Endpoint(long pid, String local, String remote, String protocol) {
        public Endpoint(long pid, String local, String remote) {
            this(pid, local, remote, "TCP");
        }
    }

    public record Snapshot(
            List<Long> pids, List<Endpoint> current, List<Endpoint> seen, String error) {}

    private final Thread worker;
    private volatile boolean stopped;
    private Process query;

    public ProcessConnectionWatcher(Path executable, Consumer<Snapshot> listener) {
        worker = Thread.startVirtualThread(() -> observe(executable, listener));
    }

    private void observe(Path executable, Consumer<Snapshot> listener) {
        var seen = new LinkedHashSet<Endpoint>();
        Snapshot previous = null;
        try {
            while (!stopped) {
                List<ProcessHandle> owners;
                try (var processes = ProcessHandle.allProcesses()) {
                    owners =
                            processes
                                    .filter(
                                            p ->
                                                    p.info()
                                                            .command()
                                                            .map(
                                                                    name ->
                                                                            executable.equals(
                                                                                    Path.of(name)))
                                                            .orElse(false))
                                    .toList();
                }
                var current = new ArrayList<Endpoint>();
                if (!owners.isEmpty()) {
                    var lines = connections();
                    var pids = new HashSet<Long>();
                    owners.stream().filter(ProcessHandle::isAlive).forEach(p -> pids.add(p.pid()));
                    for (String line : lines) {
                        var endpoint = parse(line, pids);
                        if (endpoint == null) continue;
                        current.add(endpoint);
                        if (seen.add(endpoint) && seen.size() > 128) seen.removeFirst();
                    }
                }
                var snapshot =
                        new Snapshot(
                                owners.stream().map(ProcessHandle::pid).sorted().toList(),
                                List.copyOf(current),
                                List.copyOf(seen),
                                null);
                if (!snapshot.equals(previous) && !stopped) listener.accept(snapshot);
                previous = snapshot;
                Thread.sleep(500);
            }
        } catch (IOException | RuntimeException error) {
            if (!stopped)
                listener.accept(
                        new Snapshot(List.of(), List.of(), List.copyOf(seen), error.toString()));
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private List<String> connections() throws IOException, InterruptedException {
        Process running;
        synchronized (this) {
            if (stopped) throw new InterruptedException();
            var netstat = Path.of(System.getenv("SystemRoot"), "System32", "netstat.exe");
            query =
                    running =
                            new ProcessBuilder(netstat.toString(), "-ano")
                                    .redirectErrorStream(true)
                                    .start();
        }
        try (var reader = running.inputReader(Charset.defaultCharset())) {
            var lines = reader.lines().toList();
            if (running.waitFor() != 0) throw new IOException("Windows connection query failed");
            return lines;
        } finally {
            running.destroy();
            synchronized (this) {
                query = null;
            }
        }
    }

    static Endpoint parse(String line, Set<Long> owners) {
        var fields = line.strip().split("\\s+");
        boolean tcp = fields.length == 5 && fields[0].equals("TCP");
        boolean udp = fields.length == 4 && fields[0].equals("UDP");
        if ((!tcp && !udp) || (tcp && fields[2].endsWith(":0"))) return null;
        try {
            long pid = Long.parseLong(fields[tcp ? 4 : 3]);
            return owners.contains(pid)
                    ? new Endpoint(pid, fields[1], fields[2], tcp ? "TCP" : "UDP")
                    : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public synchronized void close() {
        stopped = true;
        if (query != null) query.destroy();
        worker.interrupt();
    }
}
