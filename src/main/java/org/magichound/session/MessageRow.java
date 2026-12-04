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
        boolean archived,
        java.util.List<Child> children) {
    public record Child(
            String path, Integer catalogId, String tag, String name, String classification) {}

    public MessageRow {
        children = children == null ? java.util.List.of() : java.util.List.copyOf(children);
    }

    public MessageRow(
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
        this(
                sequence,
                time,
                connection,
                direction,
                catalogId,
                tag,
                label,
                summary,
                recorded,
                archived,
                java.util.List.of());
    }

    public boolean matches(String group) {
        return DashboardPreset.includes(group, tag)
                || children.stream().anyMatch(c -> DashboardPreset.includes(group, c.tag()));
    }

    public static java.util.List<Child> children(org.magichound.gate.DecodedMessage result) {
        return result.children().stream()
                .flatMap(c -> c.flattened().stream())
                .map(
                        c ->
                                new Child(
                                        c.path(),
                                        c.type() == null ? null : c.type().id(),
                                        c.type() == null
                                                ? "MMO::" + c.classification()
                                                : c.type().tag(),
                                        c.name(),
                                        c.classification()))
                .toList();
    }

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
                archived,
                children(result));
    }
}
