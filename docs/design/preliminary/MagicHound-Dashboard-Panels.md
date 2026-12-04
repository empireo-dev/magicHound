# MagicHound dashboard panels and message rows

## Dashboard and message tree

Drag message types, groups or subgroups from the selector into the dashboard to create views. Each view lists matching visible messages. Overlapping views can show the same message; recording still stores it once. The selector’s eye icons are the group visibility controls. Panel headers no longer contain Track checkboxes. Removing a view changes the layout, not capture or recording.

## Columns and continuous resizing

Views initially fill left to right into vertical column stacks. Drag a view’s header to insert it above or below another view, or to move it into another column. A green insertion line previews the position; empty columns show a drop target. The close button and message table are not view drag handles. Holding a dragged view near the field’s top or bottom edge scrolls the outer field. Escape or dropping outside the field cancels the move. Other views retain their column/order; the list closes the source gap and opens the destination slot. The number of columns adapts to the field width (roughly one per 360 logical pixels, bounded by the number of views). Drag a vertical column divider to change the width of every view in the adjacent columns. These are JavaFX split-pane dividers, with a minimum usable column width. Divider positions are remembered separately for each column count.

Drag the narrow horizontal divider below a view to change its height continuously; heights no longer snap to rows or line multiples. A view has a minimum height of 96 logical pixels so its header and message list remain usable.

- When the entire field fits without scrolling, moving a boundary grows one view and shrinks the next view in that column. The rest of the layout stays in place. There is no bottom resize handle on the last fitted view; the stack fills the available field height. Resize the main window to change that space.
- When the field scrolls, resizing changes only the dragged view’s height and moves the views below it. Other views retain their heights. A bottom handle is available for the last view too. The scrollable content grows or shrinks with the stack.

Resizing updates immediately during dragging and saves the setup on release. Explicit heights use logical pixels in `panelHeights`; column widths use `columnDividers`, and ordered lists of view keys in `panelLayout` retain placement separately for each column count. The former grid-row `heights` field is ignored. Views keep their order and column assignment while their heights change. Right-click a view title for **Move view up/down** within its column. Moves retain the view’s selected message, existing table and current heights, and save the updated setup immediately. Narrowing and widening the field restores the saved placement for each column count. Removed views are ignored in older saved placements; new views without a saved position append to the shortest column. Scrolling inside a view navigates its message list; the outer scrollbar moves the field of views.

## Compact headers and message rows

The header contains the view title, message time and close button. It uses reduced padding and spacing. Time is no longer a table column: the header shows the selected message’s local time with milliseconds, or the last displayed message’s time when nothing is selected. Empty views show a dash. Hovering the time distinguishes Selected/Latest and gives the full timestamp. New arrivals do not replace the displayed time while a message remains selected.

| Column | Meaning |
| --- | --- |
| Untitled direction column | Small green right arrow for incoming server-to-game messages; red left arrow for outgoing game-to-server messages. Hover for the direction description. |
| Message | Classified name, or the unknown/failed transport or message label. |
| Summary | Useful decoded arguments or transport details. |

## Recording state

Recording is global and captures all supplied traffic. Views have no recording borders, Record or Track controls. Rows have no recording dots or archive icons. The global status reports recording and saved-record count separately from displayed-message count. The selector’s visibility filters apply to recorded history and live arrivals; the master tracking switch pauses live forwarding without stopping monitoring.

See the [Dashboard overview](MagicHound-Live-Dashboard.md).
