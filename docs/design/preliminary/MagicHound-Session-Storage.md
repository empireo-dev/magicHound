# MagicHound session storage

## Saved message

A recorded message stores its direction and the complete original readable application frame extracted from the reassembled traffic. The same rule applies to incoming, outgoing, and unknown messages selected for recording. The frame is the source of truth for inspection. Transport packets and intermediate or decoded representations are outside the saved-message payload.

## Browsing and inspection

Cache the message type and the small set of arguments used in dashboard rows so sessions can open and scroll without decoding each frame. These values are display data derived from the frame. When MagicHound opens a session, the dashboard uses the cached values. When the application processes a frame, it refreshes that row's cached type and summary from the result. Opening a session does not trigger a full reprocessing pass. The application owns the schemas and decoding logic. The session contains no bundled schemas.

When a researcher inspects a row, MagicHound uses the stored frame, its saved connection context, and the application's current definitions to reconstruct the stages it can display. Stages before the retained frame are unavailable for saved messages. The app shows the interpretation it can determine and marks unknown stages or fields accordingly.

New classifiers can resolve messages that were unknown when recorded, provided the saved context is sufficient. Older recordings can remain partly interpretable when context is missing. The recording format can evolve with the app.

## Connection context

Each messaging system defines the connection data needed to interpret a readable frame and represents it in a system-specific in-memory class. The working session saves these contexts in their own SQLite tables. Each recorded message references the applicable context by ID. When a message is reopened, the decoder loads that context so it can interpret the frame without replaying earlier messages. `GateConnectionContext` represents the same logical entity in Java and in its corresponding SQLite table. Its initial fields include the RPC method-index salt. Gate's context follows the protocol state used by the actual connection. When Gate resets that state on reconnect, MagicHound creates a new context with a new ID. Previously recorded messages keep their original context IDs.

## Sequences and gameplay state

The operator uses the recording controls to capture the sequence needed for research, including earlier messages that may explain later ones. MagicHound saves the selected frames and their order. The operator uses the recorded sequence to investigate how the messages relate to gameplay state.

## Outgoing messages

The outgoing RPC report documents one saved PC Gate session with names resolved for all 278 outgoing entity RPC messages and validated argument lists. This is reference-session evidence. The completeness of outgoing interpretation in other sessions and flows and the availability of meaningful argument names remain open.

## Working storage and shareable copies

The working session keeps an ordinary `.sqlite` log and separate files for the dashboard preset and any session metadata. SQLite holds the ordered message rows and recording events, including start, stop, pause, resume, and per-type recording changes.

The shareable **MagicHound Session** file uses the `.mhs` extension and is a ZIP bundle containing a consistent copy of the SQLite log and the dashboard preset. The preset uses the same standalone format as a separately saved or shared preset. MagicHound displays the `.mhs` filename as the session name. The bundle has no manifest or separate bundle format version. First and last recorded timestamps and message counts can be derived from the log. Light to medium compression is preferred, with the exact setting based on measured save time and size savings.

The first build uses the full `.mhs` bundle for exchange.

Opening an `.mhs` bundle sets it as the destination for subsequent Saves. Save writes a complete bundle and replaces the current shareable file on success. The working session stays open and can continue recording. After a successful Save As, future Saves update the new destination. The previous shareable copy remains available.

## Open questions

- The exact SQLite schema, preset format, and ZIP compression level.
- The preliminary uncompressed recorded-log limit is 1 GB. Confirm the limit with representative captures.

See [Capture sessions](MagicHound-Capture-Sessions.md) for the session lifecycle and the [outgoing RPC report](https://chatgpt.com/library?file_id=libfile_8938f628bb94819180e35f1227666878&account_id=personal) for reference-session evidence.
