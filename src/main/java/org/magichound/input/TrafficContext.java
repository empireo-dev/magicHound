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
        String gateKey) {
    public TrafficContext gate(Long seed, String key) {
        return new TrafficContext(
                connection, transport, local, remote, pid, executable, "Gate", seed, key);
    }
}
