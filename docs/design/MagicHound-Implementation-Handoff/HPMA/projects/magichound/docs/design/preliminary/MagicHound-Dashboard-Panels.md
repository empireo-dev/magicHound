# MagicHound dashboard panels and message rows

## Dashboard and message tree

The message tree shows the complete hierarchy of message groups and types. The researcher builds a live dashboard by dragging any combination of message types, groups, or subgroups from the tree into the dashboard. Each dropped item becomes a panel with a running list of matching tracked messages. When panels overlap, a matching message appears in each panel and is recorded once per session.

Each panel shows the same **Track** and **Record** controls for its source item as the tree. Changes made in either place appear in both. A panel stays in the dashboard when tracking is disabled and indicates that it is inactive. Removing and arranging panels are dashboard actions. The message categories are open.

## Grid layout and resizing

Panels sit in a grid that fills left to right and wraps into rows. Drag a panel's height to resize it vertically. Its height snaps to whole grid rows. A panel can span one, two, or three rows in a three-row layout. It can also span more rows than the grid currently uses. Any cells alongside the taller panel stay empty until there are panels to fill them.

When a panel grows downward into a cell occupied by another panel, the displaced panel and those after it shift to the right in their existing order. A panel that runs out of room horizontally wraps into the next available row. For example, in a three-column grid, expanding the top-left panel into the second row moves that row's left panel to the middle, the middle panel to the right, and the right panel to the next row. The dashboard reflows automatically as the height snaps.

The grid itself scrolls vertically when the panels exceed the available height. This outer scroll moves the panels together. Scrolling within a panel navigates its message list.

## Message rows

| Element | Meaning |
| --- | --- |
| Direction arrow | Incoming or outgoing relative to the game client. |
| Message name | The type name when known. The label for an unidentified type is open. |
| Optional summary | A small set of useful arguments, such as coordinates for a Walk message or the room name for Load Room. The source and format of these summaries are open. |
| Red dot | A live message that was recorded to the working session. |
| Light green page | A message loaded from a saved session file. The page uses the same column as the red dot. |

## Panel recording indicator

A red frame indicates that recording is active for at least one message type included in the panel. The frame is visible while the selected types can be recorded, including between arrivals. A global recording pause removes the frame. A red dot reflects an individual row's recording outcome and stays with that row when recording is paused later.

See the [Dashboard overview](MagicHound-Live-Dashboard.md).
