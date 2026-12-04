package org.magichound.input;

import java.time.Instant;

/** Client-exported direct session material. Seed is decimal text to preserve its full precision. */
public record DirectLinkKey(
        int v,
        String protocol,
        String seed,
        String key,
        String remote,
        String transport,
        String direct_type,
        int channel,
        String instance_uid,
        String avatar_id,
        String server_entity,
        long pid,
        String time) {
    public Instant timestamp() {
        return Instant.parse(time);
    }

    public boolean matches(TrafficContext context) {
        return pid == context.pid()
                && !"Gate".equals(context.protocol())
                && context.transport().equals(transport.equals("TCP") ? "TCP" : "UDP")
                && TrafficCapture.endpoint(remote, context.remote(), false);
    }
}
