package org.magichound.session;

import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

public final class InspectorText {
    public static Map<String, String> stages(CaptureSession.Inspection inspection) {
        var message = inspection.decoded();
        var stages = new LinkedHashMap<String, String>();
        if (!inspection.transportPackets().isEmpty())
            stages.put(
                    "Retained transport",
                    inspection.transportPackets().size()
                            + " raw packets retained for this connection.\n"
                            + "Use Raw transport to inspect original segments/datagrams, including"
                            + " transport control and retransmissions. This is connection-wide"
                            + " evidence."
                            + (inspection.direct() == null
                                    ? ""
                                    : "\n"
                                          + "Source datagrams below identifies the inputs used for"
                                          + " this specific direct message."));
        if (inspection.directStatus() != null)
            stages.put("Direct transport status", inspection.directStatus());
        if (inspection.direct() != null)
            stages.put(
                    "Direct frame provenance",
                    new com.google.gson.GsonBuilder()
                            .setPrettyPrinting()
                            .create()
                            .toJson(inspection.direct()));
        if (inspection.mmo() != null)
            stages.put(
                    "MMO Context",
                    new com.google.gson.GsonBuilder()
                            .setPrettyPrinting()
                            .create()
                            .toJson(inspection.mmo()));
        if (inspection.transport() != null) {
            var c = inspection.transport();
            var latest = inspection.latestTransport();
            if (latest != null && !latest.directKeys().isEmpty())
                stages.put(
                        "Direct link context",
                        new com.google.gson.GsonBuilder()
                                .setPrettyPrinting()
                                .create()
                                .toJson(latest.directKeys()));

            stages.put(
                    "Connection",
                    "ID   "
                            + c.connection()
                            + "\nTransport   "
                            + c.transport()
                            + "\nLocal   "
                            + c.local()
                            + "\nRemote   "
                            + c.remote()
                            + "\nProcess   "
                            + c.pid()
                            + " · "
                            + c.executable()
                            + "\nProtocol at capture   "
                            + c.protocol()
                            + (latest == null
                                    ? ""
                                    : "\nLatest protocol   "
                                            + latest.protocol()
                                            + "\nGate seed   "
                                            + latest.gateSeed()
                                            + "\nGate key   "
                                            + latest.gateKey()));
        }
        if (inspection.packet() != null) {
            var p = inspection.packet();
            String metadata =
                    "Captured transport payload · "
                            + inspection.frame().length
                            + " bytes"
                            + "\nInterface   "
                            + p.networkInterface();
            if (p.expectedLength() != null && p.expectedLength() != inspection.frame().length)
                metadata +=
                        "\nIncomplete or malformed payload: header declares "
                                + p.expectedLength()
                                + " bytes; captured bytes preserved as received.";
            if (inspection.transport().transport().equals("TCP"))
                metadata +=
                        "\nSequence   "
                                + p.sequence()
                                + "\nAcknowledgement   "
                                + p.acknowledgement()
                                + "\nFlags   0x"
                                + Integer.toHexString(p.flags())
                                + "\n"
                                + "Original segment; may be a partial message or a retransmission.";
            else
                metadata +=
                        "\n"
                            + "One original UDP datagram; assembled messages are separate evidence"
                            + " records.";
            stages.put(
                    "Raw payload",
                    metadata + "\n\n" + HexFormat.ofDelimiter(" ").formatHex(inspection.frame()));
            return stages;
        }
        if (!inspection.sourcePackets().isEmpty()) {
            var raw =
                    new StringBuilder(
                            "Original transport payloads retained as evidence; an input datagram"
                                    + " can contribute to more than one message.\n");
            for (var source : inspection.sourcePackets()) {
                raw.append("\n#")
                        .append(source.sequence())
                        .append(" · ")
                        .append(source.connection())
                        .append(" · ")
                        .append(source.direction())
                        .append('\n');
                if (source.unavailable() != null) {
                    raw.append(source.unavailable()).append('\n');
                    continue;
                }
                raw.append("Captured   ")
                        .append(source.time())
                        .append("\nBytes   ")
                        .append(source.bytes().length)
                        .append('\n');
                if (source.transport() != null)
                    raw.append("Local   ")
                            .append(source.transport().local())
                            .append("\nRemote   ")
                            .append(source.transport().remote())
                            .append('\n');
                raw.append("Packet metadata   ")
                        .append(new com.google.gson.Gson().toJson(source.packet()))
                        .append("\n\n");
                raw.append(HexFormat.ofDelimiter(" ").formatHex(source.bytes())).append('\n');
            }
            stages.put("Source datagrams", raw.toString());
        }
        stages.put(
                "Frame",
                message.operation()
                        + "   ·   "
                        + message.ordinal()
                        + "   ·   "
                        + inspection.frame().length
                        + " bytes\n"
                        + HexFormat.ofDelimiter(" ").formatHex(inspection.frame()));
        if (message.protobuf() != null)
            stages.put(
                    "Protobuf",
                    message.protobuf().getDescriptorForType().getFullName()
                            + "\n"
                            + message.protobuf());
        if (message.selector() != null
                || message.payload() != null
                || !message.arguments().isEmpty()) {
            var lines = new StringBuilder();
            if (message.target() != null)
                lines.append("Recipient   ").append(message.target()).append('\n');
            if (message.selector() != null)
                lines.append("Selector   ").append(message.selector()).append('\n');
            if (message.type() != null)
                lines.append("Catalog   #")
                        .append(message.type().id())
                        .append("   ")
                        .append(message.type().tag())
                        .append('\n');
            lines.append(message.method() == null ? message.label() : message.method())
                    .append('\n');
            message.arguments()
                    .forEach(
                            (k, v) ->
                                    lines.append("  ")
                                            .append(k)
                                            .append(" = ")
                                            .append(v)
                                            .append('\n'));
            if (message.payload() != null)
                lines.append("\nTransmitted payload\n").append(message.payload());
            stages.put(message.selector() != null ? "Function call" : "Payload", lines.toString());
        }
        if (!message.children().isEmpty())
            stages.put(
                    "MMO operations",
                    new com.google.gson.GsonBuilder()
                            .setPrettyPrinting()
                            .create()
                            .toJson(message.children()));
        if (message.failure() != null) stages.put("Decode failure", message.failure());
        return stages;
    }

    public static String format(CaptureSession.Inspection inspection) {
        var text = new StringBuilder();
        stages(inspection)
                .forEach(
                        (name, body) -> text.append(name).append('\n').append(body).append("\n\n"));
        return text.toString();
    }

    public static String formatPacket(SessionStore.SourcePacket packet) {
        var text =
                new StringBuilder("#")
                        .append(packet.sequence())
                        .append(" · ")
                        .append(packet.connection())
                        .append(" · ")
                        .append(packet.direction())
                        .append('\n');
        if (packet.unavailable() != null) return text.append(packet.unavailable()).toString();
        text.append("Captured   ")
                .append(packet.time())
                .append("\nBytes   ")
                .append(packet.bytes().length)
                .append('\n');
        if (packet.transport() != null)
            text.append("Local   ")
                    .append(packet.transport().local())
                    .append("\nRemote   ")
                    .append(packet.transport().remote())
                    .append('\n');
        return text.append("Packet metadata   ")
                .append(new com.google.gson.Gson().toJson(packet.packet()))
                .append("\n\n")
                .append(HexFormat.ofDelimiter(" ").formatHex(packet.bytes()))
                .toString();
    }
}
