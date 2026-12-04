# MagicHound message processing

Direct-link transport is reusable across messaging systems: MH control/FEC, KCP, reliable transforms and application framing live in `org.magichound.direct`; the resulting MessagePack RPC selects a catalog handler. MMO is one handler and shares its nested-operation decoder with Gate. Both live and offline session processing use this pipeline. See [Direct-Link.md](../../Direct-Link.md) for the supported wire path, provenance and explicit unsupported variants.

## Live interpretation

MagicHound processes each readable message far enough to identify its type or classify it as Unknowns or Failed. When recording is active, all complete frames are classified/interpreted and saved with original bytes and context, regardless of tracking. Track checkboxes only filter the displayed rows. When recording is off, hidden ordinary messages may stop processing after classification; essential context still advances. The dashboard uses the resulting type and summary, and the inspector can show the available stages.

For the first build, show the operation, resolved RPC name, and full decoded arguments when available. Show a batch within its original parent frame. MMO expansions classify nested operations and manager commands, preserving unresolved or malformed children.

MagicHound captures the protocol context needed to interpret the message flow. The researcher uses that flow to investigate what each message does in the game.

Each message system has an **Unknowns** group for messages whose type cannot be identified and a separate **Failed** group for messages that encounter a decoding failure. Use an **Unknown** label and show the raw selector when available. Both groups support Track display filters and are always included during recording. The inspector shows the stages that succeeded.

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

Preserving all recorded traffic takes priority over dashboard refreshes and animations. If visual updates interfere with recording in practice, simplify the panel presentation based on measurements.

## Schema archive

The independent message library supplies the classifiers, argument mappings, and groupings used by MagicHound. [Schema archive](MagicHound-Schema-Archive.md#magic-hound-import)

See [Session Storage](MagicHound-Session-Storage.md) for what the log retains and [Message Inspector](MagicHound-Message-Inspector.md) for how stages are presented.
