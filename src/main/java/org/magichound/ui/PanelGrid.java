package org.magichound.ui;

import javafx.scene.Cursor;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;

import org.magichound.session.DashboardPreset;

import java.util.*;
import java.util.function.Supplier;

/** Resizable columns containing continuously sized vertical stacks, with shared outer scrolling. */
final class PanelGrid extends Pane {
    private static final double GAP = 6, MIN_HEIGHT = 96, DEFAULT_HEIGHT = 180;
    final SplitPane columns = new SplitPane();
    private final List<MessagePanel> panels = new ArrayList<>();
    private final List<PanelColumn> stacks = new ArrayList<>();
    private Supplier<DashboardPreset> settings;
    private Runnable changed = () -> {};
    private double viewportWidth, viewportHeight;
    private int columnCount = 1;
    private boolean restoreColumns;
    private MessagePanel dragging, neighbor;
    private double dragHeight, neighborHeight, startY;
    private static final DataFormat VIEW = new DataFormat("application/x-magic-hound-view");
    private MessagePanel moving;
    private PanelColumn dropColumn;
    private int dropIndex;
    private ScrollPane scroll;
    private double scrollStep, pointerX, pointerY;
    private final javafx.animation.Timeline autoScroll =
            new javafx.animation.Timeline(
                    new javafx.animation.KeyFrame(
                            javafx.util.Duration.millis(40), e -> scrollDuringMove()));

    PanelGrid() {
        autoScroll.setCycleCount(javafx.animation.Animation.INDEFINITE);
        getStyleClass().add("panel-field");
        columns.getStyleClass().add("panel-columns");
        getChildren().add(columns);
        // Divider skins may consume release; save after their final layout update.
        columns.addEventFilter(
                MouseEvent.MOUSE_RELEASED,
                e -> javafx.application.Platform.runLater(this::saveColumns));
    }

    void scrollHost(ScrollPane host) {
        scroll = host;
        host.addEventHandler(
                DragEvent.DRAG_EXITED,
                e -> {
                    scrollStep = 0;
                    clearDrop();
                });
    }

    void configure(Supplier<DashboardPreset> settings, Runnable changed) {
        this.settings = settings;
        this.changed = changed;
    }

    void viewport(double width, double height) {
        viewportWidth = width;
        viewportHeight = height;
        int count = desiredColumns();
        if (count != columnCount) rebuildColumns();
        stacks.forEach(Pane::requestLayout);
        requestLayout();
    }

    private int desiredColumns() {
        int desired = Math.max(1, Math.min(panels.size(), (int) (viewportWidth / 360)));
        // A vertical scrollbar must not collapse a column halfway through a height drag.
        if (desired < columnCount
                && panels.size() >= columnCount
                && viewportWidth >= columnCount * 360 - 24) return columnCount;
        return desired;
    }

    void arrange(List<MessagePanel> next) {
        panels.clear();
        panels.addAll(next);
        rebuildColumns();
    }

    private void rebuildColumns() {
        dragging = null;
        finishMove();
        for (var stack : stacks) stack.getChildren().clear();
        stacks.clear();
        columns.getItems().clear();
        columnCount = desiredColumns();
        for (int c = 0; c < columnCount; c++) stacks.add(new PanelColumn());
        var available = new LinkedHashMap<String, MessagePanel>();
        panels.forEach(p -> available.put(p.key, p));
        var saved = settings.get().panelLayout.get(columnCount);
        if (saved != null && saved.size() == columnCount) {
            for (int c = 0; c < columnCount; c++) {
                if (saved.get(c) == null) continue;
                for (String key : saved.get(c)) {
                    if (key == null) continue;
                    var panel = available.remove(DashboardPreset.groupKey(key));
                    if (panel != null) stacks.get(c).add(panel);
                }
            }
        }
        for (var panel : available.values()) {
            var shortest =
                    stacks.stream().min(Comparator.comparingInt(c -> c.views.size())).orElseThrow();
            shortest.add(panel);
        }
        for (var panel : panels) enableMove(panel);
        updateOrderControls();
        columns.getItems().addAll(stacks);
        restoreColumns = true;
        requestLayout();
    }

    private void enableMove(MessagePanel panel) {
        panel.header.setCursor(Cursor.OPEN_HAND);
        Tooltip.install(
                panel.header, new Tooltip("Drag to move this view within or between columns"));
        panel.header.setOnDragDetected(
                e -> {
                    if (!e.isPrimaryButtonDown()) return;
                    // The close button remains a button, not a drag handle.
                    for (javafx.scene.Node n = (javafx.scene.Node) e.getTarget();
                            n != null && n != panel.header;
                            n = n.getParent()) if (n instanceof ButtonBase) return;
                    moving = panel;
                    var board = panel.header.startDragAndDrop(TransferMode.MOVE);
                    var content = new ClipboardContent();
                    content.put(VIEW, panel.key);
                    board.setContent(content);
                    board.setDragView(panel.header.snapshot(null, null));
                    panel.pseudoClassStateChanged(
                            javafx.css.PseudoClass.getPseudoClass("moving"), true);
                    autoScroll.play();
                    e.consume();
                });
        panel.header.setOnDragDone(e -> finishMove());
    }

    private boolean accepts(DragEvent e) {
        return moving != null
                && panels.contains(moving)
                && e.getDragboard().hasContent(VIEW)
                && moving.key.equals(e.getDragboard().getContent(VIEW));
    }

    private void clearDrop() {
        for (var stack : stacks) stack.marker.setVisible(false);
        dropColumn = null;
    }

    void finishMove() {
        if (moving != null)
            moving.pseudoClassStateChanged(javafx.css.PseudoClass.getPseudoClass("moving"), false);
        moving = null;
        scrollStep = 0;
        autoScroll.stop();
        clearDrop();
    }

    private void scrollDuringMove() {
        if (scroll == null || moving == null || scrollStep == 0) return;
        double excess = getHeight() - scroll.getViewportBounds().getHeight();
        if (excess <= 0) return;
        double range = scroll.getVmax() - scroll.getVmin();
        scroll.setVvalue(
                Math.clamp(
                        scroll.getVvalue() + scrollStep * range / excess,
                        scroll.getVmin(),
                        scroll.getVmax()));
        if (dropColumn != null) dropColumn.showDrop(pointerY);
    }

    private void updateScroll(DragEvent e) {
        pointerX = e.getSceneX();
        pointerY = e.getSceneY();
        scrollStep = 0;
        if (scroll == null) return;
        var viewport = scroll.lookup(".viewport");
        if (viewport == null) return;
        var bounds = viewport.localToScene(viewport.getBoundsInLocal());
        if (pointerX < bounds.getMinX()
                || pointerX > bounds.getMaxX()
                || pointerY < bounds.getMinY()
                || pointerY > bounds.getMaxY()) return;
        if (pointerY < bounds.getMinY() + 36) scrollStep = -14;
        else if (pointerY > bounds.getMaxY() - 36) scrollStep = 14;
    }

    /**
     * Insert before the given slot in the original target list (which still contains the source).
     */
    boolean moveView(String key, int targetColumn, int slot) {
        if (targetColumn < 0 || targetColumn >= stacks.size()) return false;
        PanelColumn source = null;
        MessagePanel view = null;
        for (var stack : stacks)
            for (var panel : stack.views)
                if (panel.key.equals(key)) {
                    source = stack;
                    view = panel;
                }
        if (source == null) return false;
        var target = stacks.get(targetColumn);
        int old = source.views.indexOf(view);
        slot = Math.clamp(slot, 0, target.views.size());
        if (source == target && slot > old) slot--;
        if (source == target && slot == old) return false;
        // Moving does not reset selection, scroll state, or the displayed heights of other views.
        for (var panel : panels)
            settings.get().panelHeights.put(panel.key, Math.max(MIN_HEIGHT, panel.getHeight()));
        var layout = stacks.stream().map(c -> new ArrayList<>(c.views)).toList();
        layout.get(stacks.indexOf(source)).remove(view);
        layout.get(targetColumn).add(slot, view);
        // Detach all nodes before reparenting, without replacing tables or column dividers.
        for (var stack : stacks) stack.clear();
        for (int c = 0; c < stacks.size(); c++)
            for (var panel : layout.get(c)) stacks.get(c).add(panel);
        settings.get()
                .panelLayout
                .put(
                        columnCount,
                        layout.stream()
                                .map(list -> list.stream().map(p -> p.key).toList())
                                .toList());
        var order = settings.get().panels;
        order.clear();
        for (int row = 0; ; row++) {
            boolean found = false;
            for (var stack : stacks)
                if (row < stack.views.size()) {
                    order.add(stack.views.get(row).key);
                    found = true;
                }
            if (!found) break;
        }
        panels.sort(Comparator.comparingInt(panel -> order.indexOf(panel.key)));
        updateOrderControls();
        clearDrop();
        stacks.forEach(Pane::requestLayout);
        requestLayout();
        changed.run();
        return true;
    }

    private void updateOrderControls() {
        for (int c = 0; c < stacks.size(); c++) {
            var views = stacks.get(c).views;
            for (int i = 0; i < views.size(); i++) {
                var panel = views.get(i);
                int column = c, row = i;
                panel.orderControls(
                        () -> moveView(panel.key, column, row - 1),
                        () -> moveView(panel.key, column, row + 2),
                        row > 0,
                        row + 1 < views.size());
            }
        }
    }

    private double requested(MessagePanel panel) {
        return Math.max(
                MIN_HEIGHT, settings.get().panelHeights.getOrDefault(panel.key, DEFAULT_HEIGHT));
    }

    private double contentHeight() {
        double maximum = 0;
        for (var stack : stacks) {
            double height = stack.views.stream().mapToDouble(this::requested).sum();
            if (!stack.views.isEmpty()) height += GAP * stack.views.size();
            maximum = Math.max(maximum, height);
        }
        return maximum;
    }

    boolean overflowing() {
        return viewportHeight > 0 && contentHeight() > viewportHeight + .5;
    }

    @Override
    protected double computeMinWidth(double height) {
        return 0;
    }

    @Override
    protected double computePrefWidth(double height) {
        return 720;
    }

    @Override
    protected double computeMinHeight(double width) {
        return contentHeight();
    }

    @Override
    protected double computePrefHeight(double width) {
        return contentHeight();
    }

    @Override
    protected void layoutChildren() {
        columns.resizeRelocate(0, 0, getWidth(), getHeight());
        if (restoreColumns && settings != null) {
            restoreColumns = false;
            var saved = settings.get().columnDividers.get(columnCount);
            if (saved != null
                    && saved.size() == columnCount - 1
                    && saved.stream()
                            .allMatch(p -> p != null && Double.isFinite(p) && p > 0 && p < 1))
                columns.setDividerPositions(
                        saved.stream().mapToDouble(Double::doubleValue).toArray());
            else {
                double[] positions = new double[Math.max(0, columnCount - 1)];
                for (int i = 0; i < positions.length; i++) positions[i] = (i + 1.0) / columnCount;
                columns.setDividerPositions(positions);
            }
        }
        columns.layout();
        stacks.forEach(Pane::layout);
    }

    void saveColumns() {
        if (settings == null || restoreColumns || columnCount <= 1) return;
        var positions = Arrays.stream(columns.getDividerPositions()).boxed().toList();
        if (!positions.equals(settings.get().columnDividers.put(columnCount, positions)))
            changed.run();
    }

    void beginResize(MessagePanel panel) {
        boolean fit = !overflowing();
        dragging = panel;
        neighbor = null;
        // Preserve currently displayed sizes when a resize changes scrolling mode.
        for (var p : panels)
            settings.get().panelHeights.put(p.key, Math.max(MIN_HEIGHT, p.getHeight()));
        for (var stack : stacks) {
            int index = stack.views.indexOf(panel);
            if (fit && index >= 0 && index + 1 < stack.views.size())
                neighbor = stack.views.get(index + 1);
        }
        dragHeight = requested(panel);
        neighborHeight = neighbor == null ? 0 : requested(neighbor);
    }

    void resizeBy(double delta) {
        if (dragging == null) return;
        double change = Math.max(MIN_HEIGHT - dragHeight, delta);
        if (neighbor != null) change = Math.min(change, neighborHeight - MIN_HEIGHT);
        settings.get().panelHeights.put(dragging.key, dragHeight + change);
        if (neighbor != null)
            settings.get().panelHeights.put(neighbor.key, neighborHeight - change);
        stacks.forEach(Pane::requestLayout);
        requestLayout();
    }

    void endResize() {
        if (dragging == null) return;
        dragging = null;
        neighbor = null;
        changed.run();
    }

    private final class PanelColumn extends Pane {
        final List<MessagePanel> views = new ArrayList<>();
        final List<Region> handles = new ArrayList<>();
        final Region marker = new Region();
        final Label empty = new Label("Drop a view here");

        PanelColumn() {
            setMinWidth(180);
            marker.getStyleClass().add("panel-drop-marker");
            marker.setManaged(false);
            marker.setMouseTransparent(true);
            marker.setVisible(false);
            empty.getStyleClass().add("panel-drop-empty");
            empty.setMouseTransparent(true);
            getChildren().addAll(empty, marker);
            addEventFilter(
                    DragEvent.DRAG_OVER,
                    e -> {
                        if (!accepts(e)) return;
                        e.acceptTransferModes(TransferMode.MOVE);
                        updateScroll(e);
                        showDrop(e.getSceneY());
                        e.consume();
                    });
            addEventFilter(
                    DragEvent.DRAG_DROPPED,
                    e -> {
                        if (!accepts(e)) return;
                        showDrop(e.getSceneY());
                        moveView(moving.key, stacks.indexOf(this), dropIndex);
                        e.setDropCompleted(true);
                        finishMove();
                        e.consume();
                    });
            setOnDragExited(
                    e -> {
                        if (dropColumn == this) {
                            clearDrop();
                            scrollStep = 0;
                        }
                    });
        }

        void clear() {
            getChildren().setAll(empty, marker);
            views.clear();
            handles.clear();
        }

        void showDrop(double sceneY) {
            double localY = sceneToLocal(0, sceneY).getY();
            int index = 0;
            while (index < views.size()
                    && localY > views.get(index).getLayoutY() + views.get(index).getHeight() / 2)
                index++;
            clearDrop();
            dropColumn = this;
            dropIndex = index;
            double y =
                    index < views.size()
                            ? views.get(index).getLayoutY()
                            : views.isEmpty()
                                    ? 4
                                    : views.getLast().getLayoutY()
                                            + views.getLast().getHeight()
                                            + GAP / 2;
            marker.resizeRelocate(
                    3,
                    Math.clamp(y - 1, 0, Math.max(0, getHeight() - 3)),
                    Math.max(0, getWidth() - 6),
                    3);
            marker.setVisible(true);
            marker.toFront();
        }

        void add(MessagePanel panel) {
            views.add(panel);
            var handle = new Region();
            handle.getStyleClass().add("panel-height-divider");
            handle.setCursor(Cursor.V_RESIZE);
            Tooltip.install(handle, new Tooltip("Drag to resize panel height"));
            handle.setOnMousePressed(
                    e -> {
                        startY = e.getScreenY();
                        beginResize(panel);
                        e.consume();
                    });
            handle.setOnMouseDragged(
                    e -> {
                        resizeBy(e.getScreenY() - startY);
                        e.consume();
                    });
            handle.setOnMouseReleased(
                    e -> {
                        endResize();
                        e.consume();
                    });
            handles.add(handle);
            getChildren().addAll(panel, handle);
        }

        @Override
        protected double computeMinHeight(double width) {
            return 0;
        }

        @Override
        protected double computePrefHeight(double width) {
            return contentHeight();
        }

        @Override
        protected void layoutChildren() {
            empty.setVisible(views.isEmpty());
            if (views.isEmpty()) {
                empty.resizeRelocate(12, 12, Math.max(0, getWidth() - 24), 40);
                return;
            }
            boolean overflow = overflowing();
            double requested =
                    views.stream().mapToDouble(PanelGrid.this::requested).sum()
                            + GAP * views.size();
            double extra = overflow ? 0 : Math.max(0, getHeight() - requested) / views.size();
            double y = 0;
            for (int i = 0; i < views.size(); i++) {
                var panel = views.get(i);
                double height = requested(panel) + extra;
                panel.resizeRelocate(0, y, getWidth(), height);
                var handle = handles.get(i);
                handle.resizeRelocate(0, y + height, getWidth(), GAP);
                handle.setVisible(overflow || i + 1 < views.size());
                y += height + GAP;
            }
        }
    }
}
