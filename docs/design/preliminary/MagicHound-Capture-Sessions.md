# MagicHound capture sessions

## Research runs

A capture session is a single research run. It can span multiple periods of recording, pauses, and game logins. Researchers can pause and resume recording all traffic repeatedly during the same run.

## Live input

The first live run uses the Windows client on the game's live service. MagicHound produces the recording during connection, login, and a short walk. Inspect what the client actually sends and receives, then use those observations to guide further classification. Gate is the initial decoding target.

Selecting the actual game executable starts persistent process monitoring, TCP/UDP capture, and a loopback UDP key listener on port 52000. MagicHound retains early packets while resolving process ownership, detects Gate from its plaintext handshake, and derives its endpoint and direction without a user-supplied gateway port. Connection contains the executable and interface settings; Gate Context contains the detected endpoint, transport, seed, key availability, and directional RPC salts. Start monitoring before the game's connection opens. Unknown TCP and UDP are retained before protocol recognition. The validated MH KCP direct path now assembles XOR FEC/KCP and decodes RC4/zlib MessagePack RPCs using independent direct keys. Original datagrams remain alongside derived frames. See [Direct-Link.md](../../Direct-Link.md) for supported variants, late-key handling and evidence provenance.

Synthetic streams, manual capture and PCAP import, and standard input live under **Diagnostic**. They do not replace persistent executable monitoring. [Live workflow and diagnostic instructions](../../../README.md#track-the-live-game) Â· [Current progress](MagicHound-Progress.md#progress)

## Tracking and recording

Recording and display are independent. The master **Record / Pause recording** button is the only recording control. While active, it saves every captured transport payload and every complete readable application frame supplied by the input, including unknowns, failures, Gate and MMO traffic. No group, type, panel or tracking setting can exclude traffic from recording.

The group selector’s **eye icons** are the Track display filters. They control which groups/types appear in live panels and saved-session views. Turning a group off hides its messages; turning it on can reveal previously hidden recorded history. Children retain their own selections when a parent is toggled. **Show all descendants** and **Hide all descendants** change those display selections recursively. They do not change the recording.

**Pause tracking** freezes forwarding of new messages into the live panels. Monitoring, context updates and any active recording continue. **Resume tracking** resumes live display. Starting or pausing recording does not toggle tracking. Changing a Track filter explicitly refreshes the view from available recorded history, even while live forwarding is paused.

There are no per-group Record checkboxes, per-message recording dots/archive icons, or panel recording borders. Recording state and saved-record count appear globally. A view filter never deletes recorded bytes. Traffic seen while recording is off in an open session is not retroactively recorded; unrecorded live history remains subject to memory eviction. With no session open, New Session can explicitly retain the memory buffer as described below.

## Tracking configuration

Track selections and panel layout persist in user data and continuously in the open session; standalone presets can also be shared. Applying a setup changes the displayed history without changing the recording state. Old `unrecorded` preset fields are simply ignored; no capture rewrite is required.

## Session events

Only global recording transitions produce recording-control events (`record` and `pause`). View-filter changes and tracking pauses do not create recording gaps or per-type enable/disable events. Historical selection events may still be read from old sessions.

## Session lifecycle

MagicHound starts with **no session open**. Selecting the game executable still starts persistent monitoring. Until a file is opened, all observed traffic and decoding context are retained in a rolling **64 MiB in-memory buffer**, independent of display filters. Oldest records are evicted when the buffer fills and the status reports that eviction. This buffer disappears on exit; it creates no hidden session database. Normal application preferences and the ten recent file paths remain in user data.

**Record** is disabled without an open session file. Use **Session → New Session…** to choose a new `.mhs` filename explicitly. If the memory buffer contains traffic, choose **Save buffered traffic** (the default), **Discard buffered traffic**, or Cancel. Saving includes all retained raw evidence, assembled messages and context, even when display was paused or groups hidden. Discarding starts an empty file while preserving the monitor's active decoding state. New Session does not start recording automatically.

The selected `.mhs` is a live SQLite database. Recording commits messages directly into that file; dashboard setup changes are also persisted there. There is no separate Save action or anonymous working copy. A recording pause stops new message retention in that file, not monitoring, context maintenance or live display. Traffic seen during a recording pause in an open session is not retroactively saved when Record resumes. The no-session memory buffer and New Session prompt are a separate case.

| Action | Result |
| --- | --- |
| New Session… | Choose a new file, optionally include buffered traffic, and leave Record off. |
| Open… | Open an existing file for review with recording and live forwarding paused. |
| Recents | Open one of the ten most recently created, opened or branched session files. |
| Record / Pause recording | Start or stop retaining all new traffic in the open file. Display selections are independent. |
| Save As… | Copy the current session to another file and continue in that copy, preserving recording state. The original remains available. |
| Close Session | Finish current writes, close the file and return to monitoring with an empty memory buffer. No file is deleted. |

Opening a different file with buffered traffic asks before discarding that buffer; create a new session first to save it. Opening or closing sessions preserves active network context and partial input assembly, so changing files does not require reconnecting the game. A partial assembly that began in another session can reference unavailable source evidence; the inspector reports missing sources rather than inventing packets.

## Review and exchange

Opening a session applies its saved display filters and panel layout. **Resume tracking** resumes live forwarding; **Record** starts appending traffic without changing the display pause. These explicit controls need no second continuation confirmation. All changes retained in the session are saved continuously. Use Save As before continuing in a separate research branch.

The filename is the session name. Native `.mhs` files can be shared directly after closing the file, or copied consistently with Save As while recording. The GUI offers an explicitly chosen editable-copy destination for older ZIP-based `.mhs` archives; it does not create a hidden extraction database. The CLI reads both formats. See [Session storage](MagicHound-Session-Storage.md).

## Session size

The status shows file size and retained record count, or memory usage and buffered record count when no session is open. The current disk recording limit is 1 GiB. At the limit MagicHound stops recording and leaves the session open for inspection; monitoring and live display continue. The memory buffer instead evicts its oldest records to stay bounded. Neither limit depends on which groups are displayed.
