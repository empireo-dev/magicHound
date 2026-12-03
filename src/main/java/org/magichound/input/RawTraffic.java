package org.magichound.input;

import org.magichound.gate.Direction;

import java.time.Instant;

/** One observed TCP segment or UDP datagram, before reassembly, decryption or decoding. */
public record RawTraffic(
        TrafficContext context,
        Direction direction,
        Instant time,
        byte[] bytes,
        long sequence,
        long acknowledgement,
        int flags,
        String networkInterface,
        int expectedLength) {
    public RawTraffic(
            TrafficContext context,
            Direction direction,
            Instant time,
            byte[] bytes,
            long sequence,
            long acknowledgement,
            int flags,
            String networkInterface) {
        this(
                context,
                direction,
                time,
                bytes,
                sequence,
                acknowledgement,
                flags,
                networkInterface,
                bytes.length);
    }

    public String tag() {
        return context.protocol().equals("Gate")
                ? "Gate::Transport"
                : context.transport() + "::Unknowns";
    }

    public String label() {
        return context.transport().equals("TCP") ? "TCP segment" : "UDP datagram";
    }

    public String summary() {
        return bytes.length
                + (expectedLength != bytes.length
                        ? "/" + expectedLength + " captured bytes · "
                        : " bytes · ")
                + context.remote()
                + (context.transport().equals("TCP")
                        ? " · flags 0x" + Integer.toHexString(flags)
                        : "");
    }

    @FunctionalInterface
    public interface Sink {
        void accept(RawTraffic traffic) throws Exception;

        default void context(TrafficContext context) throws Exception {}
    }
}
