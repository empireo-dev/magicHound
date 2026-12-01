package org.magichound.session;

import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

public final class InspectorText {
    public static Map<String, String> stages(CaptureSession.Inspection inspection) {
        var message = inspection.decoded();
        var stages = new LinkedHashMap<String, String>();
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
}
