package org.magichound.session;

import org.magichound.gate.Direction;

import java.time.Instant;

public record MessageRow(
        long sequence,
        Instant time,
        String connection,
        Direction direction,
        Integer catalogId,
        String tag,
        String label,
        String summary,
        boolean recorded,
        boolean archived) {
    public MessageRow interpreted(org.magichound.gate.DecodedMessage result) {
        return new MessageRow(
                sequence,
                time,
                connection,
                direction,
                result.type() == null ? null : result.type().id(),
                result.tag(direction),
                result.label(),
                result.summary(),
                recorded,
                archived);
    }
}
