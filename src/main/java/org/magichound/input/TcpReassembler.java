package org.magichound.input;

import java.io.*;
import java.util.*;

/** Tracks one direction of a TCP flow, including overlapping retransmits and sequence wrap. */
final class TcpReassembler {
    private final TreeMap<Long, byte[]> waiting = new TreeMap<>();
    private long next;
    private int buffered;
    private boolean started;

    @FunctionalInterface
    interface Deliver {
        void bytes(byte[] data) throws Exception;
    }

    void segment(long seq, boolean syn, byte[] data, Deliver deliver) throws Exception {
        if (!started) {
            if (!syn) {
                if (data.length != 0)
                    throw new IOException(
                            "TCP capture starts midstream. Start tracking before the connection"
                                    + " opens.");
                return;
            }
            next = (seq + 1) & 0xffffffffL;
            started = true;
        }
        if (data.length == 0) return;
        // Select the congruent sequence closest to the next expected byte.
        long start = next + (int) (seq + (syn ? 1 : 0) - next);
        if (start > next) {
            var old = waiting.get(start);
            if (old == null || data.length > old.length) {
                buffered += data.length - (old == null ? 0 : old.length);
                waiting.put(start, data);
                if (buffered > 16 * 1024 * 1024 || waiting.size() > 32768)
                    throw new IOException("Unresolved gap in TCP capture");
            }
            return;
        }
        consume(start, data, deliver);
        while (!waiting.isEmpty() && waiting.firstKey() <= next) {
            var pending = waiting.pollFirstEntry();
            buffered -= pending.getValue().length;
            consume(pending.getKey(), pending.getValue(), deliver);
        }
    }

    private void consume(long start, byte[] data, Deliver deliver) throws Exception {
        long already = next - start;
        if (already >= data.length) return;
        var chunk = already == 0 ? data : Arrays.copyOfRange(data, (int) already, data.length);
        deliver.bytes(chunk);
        next += chunk.length;
    }

    boolean incomplete() {
        return !waiting.isEmpty();
    }

    void finish() throws EOFException {
        if (!waiting.isEmpty()) throw new EOFException("Missing TCP segment before end of capture");
    }
}
