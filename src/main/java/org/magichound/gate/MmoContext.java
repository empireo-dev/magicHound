package org.magichound.gate;

import com.google.gson.*;

import org.magichound.input.TrafficContext;
import org.msgpack.value.Value;

import java.util.*;

/** Evidence for the avatar's _bc_space, independent of Gate encryption and battle links. */
public record MmoContext(
        String gateConnection,
        Map<String, JsonElement> scene,
        Boolean useGateConnection,
        String routeEvidence,
        Map<String, JsonElement> direct,
        String linkState,
        Map<String, String> observedConnections) {
    public MmoContext {
        scene = Map.copyOf(scene);
        direct = Map.copyOf(direct);
        observedConnections = Map.copyOf(observedConnections);
    }

    public static MmoContext empty() {
        return new MmoContext(null, Map.of(), null, null, Map.of(), "Not observed", Map.of());
    }

    public MmoContext gate(String connection) {
        return new MmoContext(
                connection,
                scene,
                useGateConnection,
                routeEvidence,
                direct,
                linkState,
                observedConnections);
    }

    public MmoContext enter(Value args) {
        if (at(args, 2) == null) return this;
        var next = new LinkedHashMap<String, JsonElement>();
        String[] fields = {"area_oid", "area_type", "area_line"};
        for (int i = 0; i < fields.length; i++)
            next.put(fields[i], DecodedValues.encode(at(args, i)));
        boolean changed = !Objects.equals(next.get("area_oid"), scene.get("area_oid"));
        return new MmoContext(
                gateConnection,
                next,
                changed ? null : useGateConnection,
                changed ? "Waiting for sync_space_info" : routeEvidence,
                direct,
                linkState,
                observedConnections);
    }

    public MmoContext bind(Value args) {
        // A non-space instruction must never contaminate this purpose's context.
        if (!"2".equals(text(at(args, 5))) || truth(at(args, 8)) == null) return this;
        String[] fields = {
            "server_entity_id",
            "ip",
            "port",
            "fec_port",
            "token",
            "link_type",
            "instance_type",
            "instance_id",
            "use_tcp_direct"
        };
        var next = new LinkedHashMap<String, JsonElement>();
        for (int i = 0; i < fields.length; i++)
            next.put(fields[i], DecodedValues.encode(at(args, i)));
        return new MmoContext(
                gateConnection,
                scene,
                useGateConnection,
                routeEvidence,
                next,
                "Bind requested; success unobserved",
                Map.of());
    }

    public MmoContext failure() {
        return new MmoContext(
                gateConnection,
                scene,
                useGateConnection,
                routeEvidence,
                direct,
                "Bind failure reported",
                observedConnections);
    }

    /** Wire evidence updates only the currently advertised space binding. */
    public MmoContext directState(
            org.magichound.direct.DirectMetadata metadata, String status, Boolean bound) {
        if (!metadata.space()
                || !display(direct.get("instance_id")).equals(metadata.instance())
                || !display(direct.get("server_entity_id")).equals(metadata.serverEntity()))
            return this;
        var next = new LinkedHashMap<>(direct);
        next.put("wireStatus", new JsonPrimitive(status));
        return new MmoContext(
                gateConnection,
                scene,
                useGateConnection,
                routeEvidence,
                next,
                bound == null
                        ? linkState
                        : bound ? "Bound · direct bind reply" : "Direct bind rejected",
                observedConnections);
    }

    /** Carry learned wire state across raw snapshots without crossing a scene/link identity. */
    public MmoContext retainDirectEvidence(MmoContext previous) {
        if (previous == null
                || !previous.direct.containsKey("wireStatus")
                || !display(direct.get("instance_id"))
                        .equals(display(previous.direct.get("instance_id")))
                || !display(direct.get("server_entity_id"))
                        .equals(display(previous.direct.get("server_entity_id")))) return this;
        var merged = new LinkedHashMap<>(direct);
        merged.put("wireStatus", previous.direct.get("wireStatus"));
        boolean sameScene =
                display(scene.get("area_oid")).equals(display(previous.scene.get("area_oid")));
        return new MmoContext(
                gateConnection,
                scene,
                useGateConnection == null && sameScene
                        ? previous.useGateConnection
                        : useGateConnection,
                useGateConnection == null && sameScene ? previous.routeEvidence : routeEvidence,
                merged,
                previous.linkState,
                observedConnections);
    }

    public MmoContext sync(Value area, Value info) {
        if (info == null || !info.isMapValue()) return this;
        var encodedArea = DecodedValues.encode(area);
        if (scene.containsKey("area_oid")
                && !display(scene.get("area_oid")).equals(display(encodedArea))) return this;
        var flag = PackedValues.member(info, "use_gate_conn");
        Boolean gate = flag == null ? false : truth(flag);
        if (gate == null) return this;
        var next = new LinkedHashMap<>(scene);
        next.put("area_oid", encodedArea);
        return new MmoContext(
                gateConnection,
                next,
                gate,
                "sync_space_info.use_gate_conn" + (flag == null ? " (client default false)" : ""),
                direct,
                linkState,
                observedConnections);
    }

    public MmoContext observe(TrafficContext traffic) {
        for (var key : traffic.directKeys().reversed()) {
            if (!Set.of("SpaceDirect", "SpaceDirectLinkProxy").contains(key.direct_type()))
                continue;
            if (!direct.isEmpty()
                    && (!display(direct.get("server_entity_id")).equals(key.server_entity())
                            || !display(direct.get("instance_id")).equals(key.instance_uid())))
                continue;
            var data = new LinkedHashMap<>(direct);
            data.put("keyAvailable", new JsonPrimitive(true));
            data.put("server_entity_id", new JsonPrimitive(key.server_entity()));
            data.put("instance_id", new JsonPrimitive(key.instance_uid()));
            data.put("keyConnection", new JsonPrimitive(traffic.connection()));
            var observed = new LinkedHashMap<>(observedConnections);
            observed.put(
                    traffic.connection(),
                    key.remote() + " · " + key.transport() + " · client key received");
            return new MmoContext(
                    gateConnection,
                    scene,
                    useGateConnection,
                    routeEvidence,
                    data,
                    linkState,
                    observed);
        }

        if (direct.isEmpty() || "Gate".equals(traffic.protocol())) return this;
        String ip = display(direct.get("ip"));
        String endpoint = traffic.remote();
        boolean tcp =
                "true".equals(display(direct.get("use_tcp_direct")))
                        || "1".equals(display(direct.get("use_tcp_direct")));
        if (!traffic.transport().equals(tcp ? "TCP" : "UDP")) return this;
        String prefix = ip.contains(":") ? "[" + ip + "]:" : ip + ":";
        boolean regular = endpoint.equals(prefix + display(direct.get("port")));
        boolean fec = !tcp && endpoint.equals(prefix + display(direct.get("fec_port")));
        if (!regular && !fec) return this;
        String evidence =
                endpoint + " · " + (tcp ? "TCP" : fec ? "KCP/UDP FEC port" : "KCP/UDP port");
        if (evidence.equals(observedConnections.get(traffic.connection()))) return this;
        var next = new LinkedHashMap<>(observedConnections);
        next.put(traffic.connection(), evidence);
        return new MmoContext(
                gateConnection, scene, useGateConnection, routeEvidence, direct, linkState, next);
    }

    public String route() {
        return useGateConnection == null
                ? "Unknown · awaiting scene configuration"
                : useGateConnection ? "Gate" : "Direct · _bc_space";
    }

    static Value at(Value value, int index) {
        return value != null && value.isArrayValue() && value.asArrayValue().size() > index
                ? value.asArrayValue().get(index)
                : null;
    }

    static Boolean truth(Value value) {
        if (value == null) return null;
        if (value.isBooleanValue()) return value.asBooleanValue().getBoolean();
        if (value.isIntegerValue()) return value.asIntegerValue().asLong() != 0;
        return null;
    }

    static String text(Value value) {
        if (value == null) return null;
        var text = PackedValues.text(value);
        return text != null ? text : value.toString();
    }

    public static String display(JsonElement value) {
        if (value == null || value.isJsonNull()) return "—";
        if (value.isJsonPrimitive()) return value.getAsString();
        if (value.isJsonObject() && value.getAsJsonObject().has("base64")) {
            byte[] bytes =
                    Base64.getDecoder().decode(value.getAsJsonObject().get("base64").getAsString());
            var text = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            return text.chars().allMatch(c -> c >= 32 && c != 65533)
                    ? text
                    : HexFormat.of().formatHex(bytes);
        }
        return value.toString();
    }
}
