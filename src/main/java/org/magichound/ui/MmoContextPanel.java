package org.magichound.ui;

import javafx.geometry.*;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import org.magichound.gate.MmoContext;

/** Scene route and direct-link evidence; an endpoint match does not prove a successful bind. */
final class MmoContextPanel extends FlowPane {
    private final Label route = value("route"),
            scene = value("scene"),
            endpoint = value("endpoint"),
            observed = value("observed"),
            state = value("state"),
            binding = value("binding");

    MmoContextPanel() {
        setHgap(18);
        setVgap(6);
        setPadding(new Insets(6, 14, 8, 14));
        setAlignment(Pos.CENTER_LEFT);
        getStyleClass().add("context-panel");
        var title = new Label("MMO Context");
        title.getStyleClass().add("section-title");
        getChildren()
                .addAll(
                        title,
                        field("Gameplay route", route),
                        field("Scene / instance", scene),
                        field("Advertised direct endpoint", endpoint),
                        field("Observed endpoint match", observed),
                        field("Direct link · _bc_space", state),
                        field("Server entity / link instance", binding));
        show(null);
    }

    private static Label value(String name) {
        var value = new Label();
        value.setId("mmo-" + name);
        value.setMaxWidth(320);
        var tooltip = new Tooltip();
        tooltip.textProperty().bind(value.textProperty());
        value.setTooltip(tooltip);
        return value;
    }

    private static VBox field(String name, Label value) {
        var label = new Label(name);
        label.getStyleClass().add("context-heading");
        return new VBox(3, label, value);
    }

    void show(MmoContext context) {
        if (context == null) context = MmoContext.empty();
        route.setText(context.route());
        scene.setText(
                MmoContext.display(context.scene().get("area_type"))
                        + " / "
                        + MmoContext.display(context.scene().get("area_oid")));
        var d = context.direct();
        binding.setText(
                d.isEmpty()
                        ? "—"
                        : MmoContext.display(d.get("server_entity_id"))
                                + " / "
                                + MmoContext.display(d.get("instance_id")));
        endpoint.setText(
                d.isEmpty()
                        ? "—"
                        : MmoContext.display(d.get("ip"))
                                + ":"
                                + MmoContext.display(d.get("port"))
                                + ("true".equals(MmoContext.display(d.get("use_tcp_direct")))
                                        ? " · TCP"
                                        : " · KCP/UDP · FEC "
                                                + MmoContext.display(d.get("fec_port"))));
        observed.setText(
                context.observedConnections().isEmpty()
                        ? "Not observed"
                        : String.join(", ", context.observedConnections().values()));
        state.setText(
                context.linkState()
                        + (d.isEmpty()
                                ? ""
                                : d.containsKey("wireStatus")
                                        ? " · " + MmoContext.display(d.get("wireStatus"))
                                        : d.containsKey("keyAvailable")
                                                ? " · key received · awaiting complete direct"
                                                      + " handshake"
                                                : " · awaiting direct key/handshake"));
    }
}
