package org.magichound.input;

import org.magichound.gate.Direction;

/** A retained raw record whose transport bytes have been accounted for by assembled messages. */
public record TransportEvidence(
        long sequence, String connection, Direction direction, String role) {}
