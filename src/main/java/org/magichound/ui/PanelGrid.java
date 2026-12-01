package org.magichound.ui;

import javafx.scene.layout.*;

import org.magichound.session.DashboardPreset;

import java.util.*;

/** Left-to-right placement. A tall panel reserves the cells underneath it. */
final class PanelGrid extends GridPane {
    private static final int ROW_HEIGHT = 185;
    private int maxColumns = 2;

    boolean fitWidth(double viewport) {
        if (viewport <= 0) return false;
        int columns = Math.max(1, (int) ((viewport + getHgap()) / (420 + getHgap())));
        if (columns == maxColumns) return false;
        maxColumns = columns;
        return true;
    }

    PanelGrid() {
        setHgap(8);
        setVgap(8);
    }

    void arrange(List<MessagePanel> panels, DashboardPreset preset) {
        getChildren().clear();
        getColumnConstraints().clear();
        getRowConstraints().clear();
        if (panels.isEmpty()) {
            setMinHeight(0);
            return;
        }
        int columns = Math.min(maxColumns, panels.size());
        for (int c = 0; c < columns; c++) {
            var column = new ColumnConstraints();
            column.setPercentWidth(100.0 / columns);
            getColumnConstraints().add(column);
        }
        var occupied = new BitSet();
        int cursor = 0, rowCount = 0;
        for (var panel : panels) {
            cursor = occupied.nextClearBit(cursor);
            int row = cursor / columns;
            int span = Math.clamp(preset.heights.getOrDefault(panel.key, 1), 1, 16);
            for (int i = 0; i < span; i++) occupied.set(cursor + i * columns);
            add(panel, cursor % columns, row, 1, span);
            rowCount = Math.max(rowCount, row + span);
        }
        for (int r = 0; r < rowCount; r++) {
            var size = new RowConstraints(ROW_HEIGHT, ROW_HEIGHT, Double.MAX_VALUE);
            size.setVgrow(Priority.ALWAYS);
            getRowConstraints().add(size);
        }
        setMinHeight(rowCount * ROW_HEIGHT + (rowCount - 1) * getVgap());
    }
}
