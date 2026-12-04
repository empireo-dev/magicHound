package org.magichound.input;

/** Immutable connection snapshot; transport keys are retained for future offline research. */
public record TrafficContext(
        String connection,
        String transport,
        String local,
        String remote,
        long pid,
        String executable,
        String protocol,
        Long gateSeed,
        String gateKey,
        java.util.List<DirectLinkKey> directKeys) {
    public TrafficContext {
        directKeys = directKeys == null ? java.util.List.of() : java.util.List.copyOf(directKeys);
    }

    public TrafficContext(
            String connection,
            String transport,
            String local,
            String remote,
            long pid,
            String executable,
            String protocol,
            Long gateSeed,
            String gateKey) {
        this(
                connection,
                transport,
                local,
                remote,
                pid,
                executable,
                protocol,
                gateSeed,
                gateKey,
                java.util.List.of());
    }

    public TrafficContext direct(java.util.List<DirectLinkKey> keys) {
        return new TrafficContext(
                connection,
                transport,
                local,
                remote,
                pid,
                executable,
                protocol,
                gateSeed,
                gateKey,
                keys);
    }

    public TrafficContext gate(Long seed, String key) {
        return new TrafficContext(
                connection,
                transport,
                local,
                remote,
                pid,
                executable,
                "Gate",
                seed,
                key,
                java.util.List.of());
    }
}
