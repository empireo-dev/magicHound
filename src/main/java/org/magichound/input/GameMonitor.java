package org.magichound.input;

import java.nio.file.Path;
import java.util.concurrent.*;
import java.util.function.Consumer;

/**
 * Independent of UI tracking/recording; owns capture, executable discovery and UDP key delivery.
 */
public final class GameMonitor implements AutoCloseable {
    private final BlockingQueue<WiresharkCapture.Packet> packets = new ArrayBlockingQueue<>(4096);
    private volatile ProcessConnectionWatcher.Snapshot snapshot;
    private volatile Exception captureFailure;
    private volatile boolean closed;
    private volatile WiresharkCapture capture;
    private volatile GateKeyLog keys;
    private volatile ProcessConnectionWatcher watcher;
    private final Thread worker;

    public GameMonitor(
            Path executable,
            String adapter,
            ReadableStream.Sink sink,
            Consumer<ProcessConnectionWatcher.Snapshot> processStatus,
            Consumer<String> captureStatus,
            Consumer<GateDiscovery.Status> gateStatus) {
        this(executable, adapter, sink, traffic -> {}, processStatus, captureStatus, gateStatus);
    }

    public GameMonitor(
            Path executable,
            String adapter,
            ReadableStream.Sink sink,
            RawTraffic.Sink raw,
            Consumer<ProcessConnectionWatcher.Snapshot> processStatus,
            Consumer<String> captureStatus,
            Consumer<GateDiscovery.Status> gateStatus) {
        watcher =
                new ProcessConnectionWatcher(
                        executable,
                        next -> {
                            snapshot = next;
                            if (!closed) processStatus.accept(next);
                        });
        worker =
                Thread.startVirtualThread(
                        () -> {
                            Thread reader = null;
                            TrafficCapture discovery = null;
                            try {
                                captureStatus.accept("Preparing capture and UDP key listener…");
                                keys = GateKeyLog.open(null, 52000);
                                if (closed) return;
                                capture = WiresharkCapture.automatic(adapter);
                                if (closed) return;
                                discovery =
                                        new TrafficCapture(
                                                executable,
                                                keys,
                                                sink,
                                                raw,
                                                gateStatus,
                                                captureStatus);
                                reader =
                                        Thread.startVirtualThread(
                                                () -> {
                                                    try {
                                                        capture.packets(packets::put);
                                                    } catch (Exception ex) {
                                                        if (!closed) captureFailure = ex;
                                                    }
                                                });
                                capture.awaitReady();
                                captureStatus.accept(
                                        "TCP + UDP capture running · keys: 127.0.0.1:52000 UDP");
                                ProcessConnectionWatcher.Snapshot previous = null;
                                long lastTick = 0;
                                while (!closed) {
                                    if (captureFailure != null) throw captureFailure;
                                    var next = snapshot;
                                    if (next != null && next != previous) {
                                        discovery.owners(next);
                                        previous = next;
                                        if (next.error() != null)
                                            throw new java.io.IOException(next.error());
                                    }
                                    var packet = packets.poll(100, TimeUnit.MILLISECONDS);
                                    if (packet != null) discovery.accept(packet);
                                    if (System.nanoTime() - lastTick > 250_000_000L) {
                                        discovery.tick();
                                        lastTick = System.nanoTime();
                                    }
                                }
                            } catch (Exception ex) {
                                if (!closed)
                                    captureStatus.accept(
                                            "Monitoring unavailable: "
                                                    + ex.getMessage()
                                                    + " · use Retry");
                            } finally {
                                if (discovery != null) discovery.close();
                                if (closed && watcher != null) watcher.close();
                                if (capture != null) capture.close();
                                if (keys != null) keys.close();
                                if (reader != null) reader.interrupt();
                            }
                        });
    }

    @Override
    public void close() {
        closed = true;
        if (watcher != null) watcher.close();
        if (capture != null) capture.close();
        if (keys != null) keys.close();
        worker.interrupt();
    }
}
