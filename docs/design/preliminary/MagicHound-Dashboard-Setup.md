# MagicHound dashboard setup

## Layout, selections, and presets

The setup consists of the view order and column assignments, pixel heights, column divider positions and group visibility selections. Dragging a view by its header saves its new position; column assignments are remembered per column count. Views have no Track checkbox; group eyes are the filter controls. MagicHound persists the active setup in user data. The open session continuously saves its current setup; no Save action is required. Standalone presets remain explicit shareable snapshots.

The default discovery setup displays all messages the input makes available, including unknown messages. The operator chooses when to record all traffic and uses the group selector’s eye icons to focus each view. Recording has no per-group selections; presets cannot limit what is saved.

The group selector has no All Traffic row; the master tracking switch pauses live forwarding. Each row has a compact eye control in a fixed right-hand column: an outline-free green eye means shown, and a dull red eye means hidden. Thin horizontal dividers associate each label with its eye. Top-level groups have framed, larger headings; second-level category groups have a contrasting background. Long names truncate to fit the panel and reveal their full path in a tooltip.

Turning a parent off retains its descendants’ individual selections. Descendants show dim red eyes and cannot be toggled until their parent is enabled again. Right-click **Show/Hide all descendants** still changes the whole branch. Dragging a row, double-clicking its label, or choosing **Open in panel** still opens that group’s view. Eyes support keyboard focus and toggling; their tooltips describe their visibility function. The existing All traffic message view remains available independently of the removed selector row.

Opening a session applies its saved setup and persists it as the active setup. **Load from session** reapplies the setup from the currently open session.

Researchers can save and load named setup presets separately from sessions. MagicHound also includes built-in presets. Setup history replaces the single Revert action. Loading a preset or applying a session setup preserves the previous setup so the researcher can find it again. **Back** and **Forward** navigate the history, which is persisted in user data. Repeatedly loading the exact same preset adds no duplicate entry. The history limit is open, with 10–100 entries suggested.

See the [Dashboard overview](MagicHound-Live-Dashboard.md).
