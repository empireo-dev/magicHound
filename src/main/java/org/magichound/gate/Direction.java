package org.magichound.gate;

public enum Direction {
    C2S("client_to_server", "Client → Gate"),
    S2C("server_to_client", "Gate → Client");

    public final String catalogName;
    public final String label;

    Direction(String catalogName, String label) {
        this.catalogName = catalogName;
        this.label = label;
    }

    public String key() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }

    public Direction opposite() {
        return this == C2S ? S2C : C2S;
    }
}
