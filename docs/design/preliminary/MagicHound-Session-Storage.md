# MagicHound session storage

## Saved message

The automatic monitor records two kinds of evidence, under the same Track/Record controls:

- **Transport records:** original TCP segment payloads or UDP datagram payloads, before reassembly, decryption, decompression, or protocol decoding. Unknown protocols, TCP retransmissions, partial segments, empty datagrams, and TCP control segments are retained when selected. TCP sequence and acknowledgement numbers, flags, interface ID, and declared payload length accompany the bytes. Incomplete or malformed payload lengths are marked for inspection without discarding the captured bytes.
- **Gate frames:** complete readable application frames, retaining the length prefix, operation ordinal and serialized body. These supplement the raw TCP evidence after Gate transport decoding. Unknown and decode-failed Gate frames are stored in the same way as known frames.

Every row retains its timestamp, connection ID and direction. Cached labels and summaries are derived data; original payload/frame bytes are the evidence. This is not a full PCAP: Ethernet/IP headers, TCP options and checksums are not retained. Diagnostic Gate stream/manual PCAP inputs still produce readable Gate frames only.

The selector exposes **TCP → Unknowns**, **UDP → Unknowns**, and **Gate → Transport**. Once the handshake identifies Gate, subsequent segments use Gate Transport; earlier segments retain their classification at capture time. Keep all three selected when a full transport sequence is required. Application message boundaries are unknown for generic TCP and are not invented by the recorder.

## Browsing and inspection

Cache the message type and the small set of arguments used in dashboard rows so sessions can open and scroll without decoding each frame. These values are display data derived from the frame. When MagicHound opens a session, the dashboard uses the cached values. When the application processes a frame, it refreshes that row's cached type and summary from the result. Opening a session does not trigger a full reprocessing pass. The application owns the schemas and decoding logic. The session contains no bundled schemas.

When a researcher inspects a row, MagicHound uses the stored frame, its saved connection context, and the application's current definitions to reconstruct the stages it can display. Transport records expose their original payload and capture metadata without attempting Gate decoding. Readable Gate rows expose the existing frame/Protobuf/RPC stages. Rows on the same connection share a connection ID; no one-to-one packet-to-message boundary is implied. The app shows the interpretation it can determine and marks unknown stages or fields accordingly.

New classifiers can resolve messages that were unknown when recorded, provided the saved context is sufficient. Older recordings can remain partly interpretable when context is missing. The recording format can evolve with the app.

## Connection context

Each messaging system defines the connection data needed to interpret a readable frame and represents it in a system-specific in-memory class. The working session saves these contexts in their own SQLite tables. Each recorded message references the applicable context by ID. When a message is reopened, the decoder loads that context so it can interpret the frame without replaying earlier messages. `GateConnectionContext` represents the same logical entity in Java and in its corresponding SQLite table. Its initial fields include the RPC method-index salt. Gate's context follows the protocol state used by the actual connection. When Gate resets that state on reconnect, MagicHound creates a new context with a new ID. Previously recorded messages keep their original context IDs.

### Implemented SQLite layout

`message.frame` stores the exact retained bytes. A non-null `message.packet` JSON value identifies a transport record and stores its TCP metadata/interface/declared length; null identifies a readable Gate frame. `message.transport_context` references an immutable JSON snapshot in `connection_context`. This snapshot contains the transport, concrete local/remote endpoints, selected executable and owner PID, recognized protocol, and Gate seed/key when available. `connection_latest` references the most recently learned snapshot for each recorded connection. This keeps keys delivered after the last recorded packet available without rewriting earlier snapshots.

`message.context` continues to reference the pre-message entity/alias/RPC-salt snapshot in `gate_context`. Raw transport rows also retain the then-known Gate context, where applicable. Catalog IDs and directional catalog tags are unchanged by the unified Gate selector.

Older Gate-only bundles open through additive schema migration in an extracted working copy. They cannot acquire transport bytes that were never captured. Reprocessing skips raw transport rows and rebuilds readable Gate classification as before. The saved bundle itself is changed only by Save/Save As.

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
