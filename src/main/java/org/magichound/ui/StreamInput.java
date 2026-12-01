package org.magichound.ui;

import javafx.application.Platform;

import org.magichound.input.*;

import java.io.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Apply producer backpressure by waiting for the session thread to finish each chunk. */
final class StreamInput implements AutoCloseable {
    @FunctionalInterface
    interface Producer {
        void read(ReadableStream.Sink sink) throws Exception;
    }

    private final Closeable source;
    private final Thread worker;
    private volatile boolean closed;

    StreamInput(
            Producer producer,
            Closeable source,
            ReadableStream.Sink sink,
            Consumer<Exception> complete) {
        this.source = source;
        worker =
                Thread.startVirtualThread(
                        () -> {
                            Exception failure = null;
                            try {
                                producer.read(
                                        chunk -> {
                                            if (closed) throw new InterruptedException();
                                            var delivery =
                                                    new FutureTask<Void>(
                                                            () -> {
                                                                if (!closed) sink.accept(chunk);
                                                                return null;
                                                            });
                                            Platform.runLater(delivery);
                                            delivery.get();
                                        });
                            } catch (Exception ex) {
                                if (!closed)
                                    failure =
                                            ex instanceof ExecutionException
                                                            && ex.getCause()
                                                                    instanceof Exception cause
                                                    ? cause
                                                    : ex;
                            } finally {
                                try {
                                    source.close();
                                } catch (IOException ignored) {
                                }
                                Exception report = failure;
                                Platform.runLater(
                                        () -> {
                                            if (!closed) complete.accept(report);
                                        });
                            }
                        });
    }

    public void close() throws IOException {
        closed = true;
        source.close();
        worker.interrupt();
    }
}
