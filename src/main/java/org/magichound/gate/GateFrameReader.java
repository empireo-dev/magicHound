package org.magichound.gate;

import java.io.*;
import java.nio.*;

/** One reader per connection and direction. Input starts at a readable frame boundary. */
public final class GateFrameReader {
    public static final int MAX_BODY = 16 * 1024 * 1024;
    private final ByteBuffer length = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
    private ByteBuffer frame;

    @FunctionalInterface
    public interface Sink<E extends Exception> {
        void accept(byte[] frame) throws E;
    }

    public <E extends Exception> void accept(byte[] bytes, Sink<E> receive) throws IOException, E {
        int offset = 0;
        while (offset < bytes.length) {
            var target = frame == null ? length : frame;
            int take = Math.min(target.remaining(), bytes.length - offset);
            target.put(bytes, offset, take);
            offset += take;
            if (target.hasRemaining()) continue;
            if (frame == null) {
                int size = length.getInt(0);
                length.clear();
                if (size < 2 || size > MAX_BODY)
                    throw new IOException("Invalid Gate body length " + size);
                frame = ByteBuffer.allocate(4 + size).order(ByteOrder.LITTLE_ENDIAN);
                frame.putInt(size);
            } else {
                byte[] complete = frame.array();
                frame = null;
                receive.accept(complete);
            }
        }
    }

    public boolean incomplete() {
        return frame != null || length.position() != 0;
    }

    public void finish() throws EOFException {
        if (frame != null || length.position() != 0)
            throw new EOFException("Incomplete Gate frame");
    }
}
