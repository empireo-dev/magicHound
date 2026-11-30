# MagicHound message processing

## Live interpretation

MagicHound processes each readable message far enough to identify its type or classify it as Unknowns or Failed. It discards untracked messages at that point. For tracked messages, it interprets their contents through every available stage. The dashboard uses the resulting type and summary, and the inspector can show the available stages.

MagicHound interprets each message's contents independently of gameplay state. The operator tracks or records surrounding messages to investigate where state is established and what the exchange means.

Each message system has an **Unknowns** group for messages whose type cannot be identified and a separate **Failed** group for messages that encounter a decoding failure. Rows show a numeric identifier when one is available and the type name is unknown. Both groups support the usual Track and Record controls. A failure can still expose the stages that succeeded.

## Live history and retention

Unrecorded live messages use two memory tiers. Recorded messages are counted separately.

| Tier | Preliminary budget | What stays available |
| --- | --- | --- |
| Detailed unrecorded messages | 2 GB | Original readable frame, dashboard row, and detailed interpretation. |
| Unrecorded messages without detail | 2 GB | Original readable frame and dashboard row. The inspector can rebuild the interpretation on demand. |
| Recorded messages | 1 GB | Original frames and browsing data in the session log. The inspector can read frames from disk on demand. |

When the detailed tier fills, drop detail from its oldest messages and move them to the frame-only tier. When the frame-only tier fills, remove its oldest messages entirely, including their rows in the dashboard and scrubber. The two unrecorded tiers have a combined budget of 4 GB.

When an inspector is displaying an unrecorded message, defer the applicable eviction. If both steps become due, apply the full removal as soon as the last inspector showing the message closes or switches to another message.

Recording stops at the separate recorded-log size limit. Live tracking continues.

## Recording priority

Preserving selected recordings takes priority over dashboard refreshes and animations. If visual updates interfere with recording in practice, simplify the panel presentation based on measurements.

## Schema archive

The schema archive is an independent project intended to serve MagicHound and a future server. It should support human browsing and automated use and may have its own small tools. The archive's organization, versioning, and treatment of app-specific labels and summaries are open.

See [Session Storage](MagicHound-Session-Storage.md) for what the log retains and [Message Inspector](MagicHound-Message-Inspector.md) for how stages are presented.
