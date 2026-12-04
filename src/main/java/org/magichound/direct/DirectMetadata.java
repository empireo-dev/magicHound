package org.magichound.direct;

/** Immutable decoding context and provenance. Secret key material stays in TrafficContext. */
public record DirectMetadata(
        long index,
        boolean reliable,
        boolean encrypted,
        boolean compressed,
        String seed,
        String directType,
        Integer channel,
        String instance,
        String avatar,
        String serverEntity,
        String replyTo,
        DirectWire.Evidence evidence,
        java.util.List<Long> foldedRecords) {
    public java.util.List<Long> displaySources() {
        return foldedRecords == null ? evidence.records() : foldedRecords;
    }

    public DirectMetadata folded(java.util.Set<Long> pending) {
        return new DirectMetadata(
                index,
                reliable,
                encrypted,
                compressed,
                seed,
                directType,
                channel,
                instance,
                avatar,
                serverEntity,
                replyTo,
                evidence,
                evidence.records().stream().filter(id -> !pending.contains(id)).toList());
    }

    public boolean space() {
        return "SpaceDirect".equals(directType) || "SpaceDirectLinkProxy".equals(directType);
    }
}
