package org.magichound.input;

import org.magichound.gate.Direction;

import java.time.Instant;
import java.util.Objects;

public record InputChunk(String connection, Direction direction, Instant time, byte[] bytes) {
    public InputChunk {
        if (connection == null || connection.isBlank())
            throw new IllegalArgumentException("Missing connection ID");
        Objects.requireNonNull(direction);
        Objects.requireNonNull(time);
        Objects.requireNonNull(bytes);
    }
}
