# MagicHound dashboard

## Overview

MagicHound uses one dashboard to watch live traffic and review saved messages. Its message tree defines what to track and record. Researchers drag groups or individual types into panels, then navigate their messages with a shared scrubber.

The first desktop GUI supports multiple message views in that dashboard. The CLI exposes output from the same tracking and recording core for test runs and inspection.

## Dashboard elements

| Element | Purpose |
| --- | --- |
| Message tree and panels | Choose message groups and types, arrange live feeds, and see message details and recording indicators. |
| Record scrubber | Select a message across the combined set shown in the dashboard and align every panel to its timestamp. |
| Sync scroll and Autoscroll | Link manual scrolling between panels or follow arriving messages across the dashboard. |
| Message Inspector | Inspect a selected message across its available processing stages and open separate windows for comparison. |
| Dashboard setup | Persist layout and selections, load session setups, and save and navigate presets. |

## How it comes together

Opening a saved session applies its setup, displays its recorded rows, and pauses global tracking. The dashboard works the same while paused. **Unpause** and **Record** each ask once before continuing the session. Once confirmed, Unpause resumes tracking and Record also begins recording. Archived rows retain their page icons alongside newly tracked rows.

The scrubber covers the single ordered list of messages shown across the panels, including archived and live rows. With Autoscroll on, the panels and scrubber follow the live edge. Scrolling back disables following across the dashboard. The Autoscroll toggle jumps back to the live edge and resumes following.

## Detailed design

- [Panels and message rows](MagicHound-Dashboard-Panels.md)
- [Scrubber and scrolling](MagicHound-Dashboard-Navigation.md)
- [Dashboard setup and presets](MagicHound-Dashboard-Setup.md)
- [Message Inspector](MagicHound-Message-Inspector.md)

See [Capture sessions](MagicHound-Capture-Sessions.md) for recording controls and the session lifecycle.
