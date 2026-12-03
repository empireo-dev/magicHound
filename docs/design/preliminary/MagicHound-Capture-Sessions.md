# MagicHound capture sessions

## Research runs

A capture session is a single research run. It can span multiple periods of recording, pauses, and game logins. Researchers can turn recording on or off for a message type repeatedly during the same run.

## Live input

The first live run uses the Windows client on the game's live service. MagicHound produces the recording during connection, login, and a short walk. Inspect what the client actually sends and receives, then use those observations to guide further classification. Gate is the initial decoding target.

Selecting the actual game executable starts persistent process monitoring, TCP/UDP capture, and a loopback UDP key listener on port 52000. MagicHound retains early packets while resolving process ownership, detects Gate from its plaintext handshake, and derives its endpoint and direction without a user-supplied gateway port. Connection contains the executable and interface settings; Gate Context contains the detected endpoint, transport, seed, key availability, and directional RPC salts. Start monitoring before the game's connection opens. Unknown TCP and UDP are retained before protocol recognition. KCP datagrams can be recorded as unknown UDP; KCP reassembly and message decoding are not implemented.

Synthetic streams, manual capture and PCAP import, and standard input live under **Diagnostic**. They do not replace persistent executable monitoring. [Live workflow and diagnostic instructions](../../../README.md#track-the-live-game) · [Current progress](MagicHound-Progress.md#progress)

## Tracking and recording

The sidebar groups message types hierarchically. Gate combines incoming and outgoing selections; the catalog and saved message directions remain unchanged. TCP Unknowns, UDP Unknowns, and Gate Transport expose original transport payloads using the same controls. Legacy directional Gate panels merge on load; disabled switches from either old direction remain disabled in the merged group until the user enables them. Each group, subgroup, and message type has **Track** and **Record** checkboxes. Track includes the selected messages in the live feed and defines what the researcher is watching. Record selects a subset of those messages to write to disk as they arrive.

For a message type or group, checking Record also checks Track on the same item. Turning Track off clears Record on that same item. Turning Track back on restores the live view for selected members. The researcher explicitly enables the group's Record switch to allow recording again.

A group checkbox controls whether the selected members of that group are active. Track gates live display, and Record gates eligibility to write to disk. Members keep their own checkbox settings when a group switch changes. Indicate inactive groups visually, for example by dimming them. The separate **Set all** and **Unset all** actions apply recursively to both subgroup switches and individual message types under the selected group.

A master **Start/Stop Recording** control pauses or resumes writing selected messages. The live feed continues during a pause. This lets a researcher watch a broader set of messages and record bursts of traffic using the same selection.

The [Live dashboard](MagicHound-Live-Dashboard.md) describes how researchers configure the live feed and how panels and individual rows indicate recording.

**Pause Tracking** pauses forwarding to the live panels and pauses recording. **Unpause** resumes the live panels only. Use **Record** to restart recording. Neither the master tracking control nor per-type selections stop internal traffic monitoring or classification. Handshakes, entity lifecycle, aliases, and RPC salt messages always update context, even when hidden. Ordinary untracked payloads can stop processing after classification.

## Tracking configuration

The active Track and Record selections and panel layout persist in user data. A saved session stores a snapshot of that setup. The [Live dashboard](MagicHound-Live-Dashboard.md) describes applying a session setup, navigating setup history, and saving and loading presets. Applying a setup does not start recording.

## Session events

The session records when recording is enabled or disabled for each message type. Group checkbox changes are recorded through the effective changes to each affected message type. Global pauses and resumes are separate events so reviewers can distinguish a pause across the run from changes to individual message selections.

## Working sessions

Researchers can watch the live feed without an active session. Starting recording in that state opens a new-session prompt with an editable name. The proposed name uses a timestamp and includes the active named preset's name when one is in use.

MagicHound persists the working session to disk during the run, including across recording pauses. The researcher can save a shareable copy without ending the run, or discard the working session. On the next launch, MagicHound restores an unfinished working session, including one that already has a saved copy. The live feed starts automatically with the previous tracking selection. Recording waits for the researcher to start it.

| Action | Result |
| --- | --- |
| Pause recording | Suspend writes of recorded messages and keep the live feed and current run open. |
| Save | Write a shareable copy for later review and keep the working run open. Subsequent saves replace the copy. |
| Save As | Save to a different filename or location and use it for subsequent Saves. |
| Discard | Delete the working session. Previously saved copies remain available. |

## Review and exchange

MagicHound can reopen a saved session for review using its saved Track and Record selections and panel layout. Opening it shows its recorded messages in the dashboard with live panel tracking paused. Background monitoring continues, and active connection context and partial frames survive the change of working session. Either **Unpause** or **Record** prompts once to resume the loaded session from that state. After confirmation, **Unpause** resumes tracking only. **Record** resumes tracking and immediately starts recording. Newly recorded messages are appended to the same run. Researchers can exchange saved sessions with one another. The single exchange file is an `.mhs` bundle. Opening it sets the destination for subsequent Saves. MagicHound uses its filename as the session name. See [Session storage](MagicHound-Session-Storage.md) for its contents.

## Session size

MagicHound displays the current log size before compression and enforces a recording size limit. The exact threshold will be chosen after measuring representative sessions. Sessions can be reopened and continued within the size limit. When the log reaches the limit, MagicHound stops recording and keeps live tracking running. The session stays open so the operator can review or save it before starting a new run.

## Open questions

- How the saved-session viewer displays per-type recording changes and interruptions is open. The scrubber marks recording pauses with a dot.
- The exact log event representation is open.
- The exact log size limit is open.
