# MagicHound dashboard navigation

## Record scrubber

The dashboard has one horizontal scrubber with a draggable knob. Its ordered list contains every message displayed in the dashboard, combining previously archived messages and live tracked messages, including live messages that have not been saved. A message shown in overlapping panels gets one position. The knob selects a message by its position in that list. The first, selected, and last messages supply the timestamps shown on the line. Time gaps consume no extra space. A dot marks a recording pause between the recorded messages on either side.

Dragging the knob aligns every panel to the row whose timestamp is closest to the selected message's timestamp. Each panel aims to place that row fourth from the top, with three preceding rows visible. Clamp the scroll position to the panel's available range. Short lists that fit are left top-aligned. At the ends of longer lists, show as much context as fits. As the knob moves forward, each panel stays put or moves forward.

## Synchronized scrolling

**Sync scroll** controls whether scrolling a panel directly also moves the knob and the other panels. When enabled, the fourth visible row in the source panel sets the global selection, and the other panels align to its timestamp. With sync off, manual scrolling affects only the scrolled panel. Moving the knob aligns all panels either way.

## Autoscroll

Panels append new messages at the bottom. **Autoscroll** is a single dashboard-wide toggle. With it enabled, panels follow new messages and the knob stays at the end of the scrubber. Scrolling away from the live edge in any panel disables autoscroll for the whole dashboard, including panels that happen to be at the bottom. Browsing backward with the scrubber also leaves the live edge. Autoscroll resumes through the toggle, which jumps the panels and knob to the current live position. While autoscroll is off, new messages do not move the panels or change the knob's selected record. The knob's position on the line can shift as the range grows, since it continues to point to the same record.

During live tracking, the scrubber range grows as messages arrive. Refresh its range in batches approximately every 5–10 seconds.

## Open questions

- The anchor fallback for panels with fewer than four visible rows and the tie-break for equally close timestamps.
- The exact live scrubber refresh interval.

See the [Dashboard overview](MagicHound-Live-Dashboard.md).
