# MagicHound message processing

## Live interpretation

MagicHound processes each readable message far enough to identify its type or classify it as Unknowns or Failed. It discards untracked messages at that point. For tracked messages, it interprets their contents through every available stage. The dashboard uses the resulting type and summary, and the inspector can show the available stages.

For the first build, show the operation, resolved RPC name, and full decoded arguments when available. Show a batch within its parent message. Individual classifications for nested commands or selectors can be added as research establishes them.

MagicHound captures the protocol context needed to interpret the message flow. The researcher uses that flow to investigate what each message does in the game.

Each message system has an **Unknowns** group for messages whose type cannot be identified and a separate **Failed** group for messages that encounter a decoding failure. Use an **Unknown** label and show the raw selector when available. Both groups support the usual Track and Record controls. The inspector shows the stages that succeeded.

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

The independent message library supplies the classifiers, argument mappings, and groupings used by MagicHound. [Schema archive](MagicHound-Schema-Archive.md#magic-hound-import)

See [Session Storage](MagicHound-Session-Storage.md) for what the log retains and [Message Inspector](MagicHound-Message-Inspector.md) for how stages are presented.
