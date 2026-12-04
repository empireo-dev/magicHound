# MagicHound session storage

## Saved message

The automatic monitor records these kinds of evidence, whenever the master recording control is active, independently of Track filters. With no file open, the same evidence is retained in a bounded memory buffer:

- **Transport records:** original TCP segment payloads or UDP datagram payloads, before reassembly, decryption, decompression, or protocol decoding. Unknown protocols, TCP retransmissions, partial segments, empty datagrams, and TCP control segments are retained while recording. TCP sequence and acknowledgement numbers, flags, interface ID, and declared payload length accompany the bytes. Incomplete or malformed payload lengths are marked for inspection without discarding the captured bytes.
- **Direct frames:** assembled four-byte-length-prefixed MessagePack RPCs from the shared MH KCP decoder. Original UDP datagrams remain separate. Per-frame direct metadata carries source record/KCP sequence references, transform flags, seed, binding/channel and reply correlation; keys remain in transport context.
- **Gate frames:** complete readable application frames, retaining the length prefix, operation ordinal and serialized body. These supplement the raw TCP evidence after Gate transport decoding. Unknown and decode-failed Gate frames are stored in the same way as known frames.

Every row retains its timestamp, connection ID and direction. Cached labels and summaries are derived data; original payload/frame bytes are the evidence. This is not a full PCAP: Ethernet/IP headers, TCP options and checksums are not retained. Diagnostic Gate stream/manual PCAP inputs still produce readable Gate frames only.

The selector exposes **TCP â†’ Unknowns**, **UDP â†’ Unknowns**, and **Gate â†’ Transport**. Once the handshake identifies Gate, subsequent segments use Gate Transport; earlier segments retain their classification at capture time. Track selections only affect display; all these groups are recorded while recording is active. Application message boundaries are unknown for generic TCP and are not invented by the recorder.

## Browsing and inspection

The GUI folds verified Gate TCP and recognized direct-link transport into the assembled-message view, including ACK/control packets, retransmissions and FEC shards once the decoder has accounted for the range. This is derived presentation state: all raw rows and bytes remain in SQLite, available through the message inspector's **Raw transport** connection browser and the CLI; direct messages also expose per-message **Source datagrams**. The session reconstructs folding by replay when opening a session. `message.direct` retains per-message source evidence; the derived `direct_packet(seq,role)` table (its historical name) marks validated Gate TCP and direct-link transport packets and supplies the inspectorâ€™s connection packet browser. It does not alter raw message rows or imply a causal parent for ACK/control packets. New metadata includes `foldedRecords`, restricted to source records no longer involved in pending assembly. Unassembled/unknown traffic is not suppressed just because its connection has other decoded messages. Track selections apply after this presentation step and never restore constituent duplicates or change recording.


Gate folding reuses the SYN/handshake, TCP reassembly, RC4 and continuous zlib decoder. Readable frame fingerprints must match the session's actual assembled Gate frames in direction order. A range folds only with no queued key-dependent bytes, TCP gaps, partial frames, or partial compressed flush. A Gate endpoint/tag alone is insufficient. Complete application frames can fold even when their operation is unknown to the catalog. Later incomplete or invalid traffic remains in the log. The inspector's Gate packet list is explicitly connection-wide evidence, not a per-message provenance claim. Replay verifies existing Gate frames against raw TCP; it does not manufacture missing Gate message records. Replay preserves original transport bytes. Derived classification and folding metadata can change in the open file.

Cache the message type and the small set of arguments used in dashboard rows so sessions can open and scroll without decoding each frame. These values are display data derived from the frame. When MagicHound opens a session, the dashboard uses the cached values. When the application processes a frame, it refreshes that row's cached type and summary from the result. Opening a native session reprocesses that file, including direct-link assembly from original UDP, before browsing. Derived labels and assembly metadata are updated directly; retained raw bytes remain unchanged. The CLI instead processes a consistent private copy and leaves its source file untouched. The application owns the schemas and decoding logic. The session contains no bundled schemas.

When a researcher inspects a row, MagicHound uses the stored frame, its saved connection context, and the application's current definitions to reconstruct the stages it can display. Transport records expose their original payload and capture metadata without attempting Gate decoding. Readable Gate rows expose the existing frame/Protobuf/RPC stages. Rows on the same connection share a connection ID; no one-to-one packet-to-message boundary is implied. The app shows the interpretation it can determine and marks unknown stages or fields accordingly.

New classifiers can resolve messages that were unknown when recorded, provided the saved context is sufficient. Older recordings can remain partly interpretable when context is missing. The recording format can evolve with the app.

## Connection context

Each messaging system defines the connection data needed to interpret a readable frame and represents it in a system-specific in-memory class. The session saves these contexts in their own SQLite tables. Each recorded message references the applicable context by ID. When a message is reopened, the decoder loads that context so it can interpret the frame without replaying earlier messages. `GateConnectionContext` represents the same logical entity in Java and in its corresponding SQLite table. Its initial fields include the RPC method-index salt. Gate's context follows the protocol state used by the actual connection. When Gate resets that state on reconnect, MagicHound creates a new context with a new ID. Previously recorded messages keep their original context IDs.

### Implemented SQLite layout

`message.frame` stores the exact retained bytes. A non-null `message.packet` JSON value identifies a transport record and stores its TCP metadata/interface/declared length; null identifies an application frame. Non-null `message.direct` identifies a direct RPC and stores immutable direct decoding metadata/provenance; both fields null identifies Gate. `direct_status` stores per-connection decode diagnostics. `message.transport_context` references an immutable JSON snapshot in `connection_context`. This snapshot contains the transport, concrete local/remote endpoints, selected executable and owner PID, recognized protocol, and Gate seed/key when available. `connection_latest` references the most recently learned snapshot for each recorded connection. This keeps keys delivered after the last recorded packet available without rewriting earlier snapshots.

`message.context` continues to reference the pre-message entity/alias/RPC-salt snapshot in `gate_context`. Raw transport rows also retain the then-known Gate context, where applicable. Catalog IDs and directional catalog tags are unchanged by the unified Gate selector.

Older ZIP-based bundles open through additive schema migration into an explicitly chosen editable file in the GUI (a temporary private copy for CLI queries). They cannot acquire transport bytes that were never captured. Reprocessing preserves raw transport rows, rebuilds Gate classification, and feeds original UDP through the shared direct decoder. Derived direct rows are appended idempotently with their original delivery timestamps; existing sequence IDs are preserved. See [direct-link evidence layers](../../Direct-Link.md). Native session files retain derived updates continuously without a Save action.

## Sequences and gameplay state

The operator uses the recording controls to capture the sequence needed for research, including earlier messages that may explain later ones. MagicHound saves every supplied frame/packet and its order during recording. The operator uses the recorded sequence to investigate how the messages relate to gameplay state.

## Outgoing messages

The outgoing RPC report documents one saved PC Gate session with names resolved for all 278 outgoing entity RPC messages and validated argument lists. This is reference-session evidence. The completeness of outgoing interpretation in other sessions and flows and the availability of meaningful argument names remain open.

## Explicit session files and memory buffering

A current **MagicHound Session** (`.mhs`) is an ordinary SQLite database, not a ZIP snapshot. It holds message rows, immutable connection contexts, derived classification/provenance, recording events and the active dashboard preset in `session_state`. The preset JSON uses the same format as standalone dashboard setups. The filename is the session name; first/last timestamps and counts come from the log. Copies preserve the recording ID and existing sequence IDs.

There is no implicit on-disk working database. Startup creates an SQLite `:memory:` store with memory-only temporary storage. It holds up to approximately 64 MiB of retained database pages, pruning oldest rows and unused context while keeping the newest record; a single oversized record may exceed the target. References to evicted source packets are reported as unavailable. New Session explicitly backs up that buffer into the chosen file, or starts an empty file if the user discards buffered traffic. The buffer is never restored on startup.

While recording, each appended record and its context commit directly to the chosen file with SQLite `synchronous=FULL` and rollback journaling. Normal SQLite journal files can exist beside that file during transactions; they are not separate anonymous sessions. Setup changes are persisted in the same database. Pause recording stops message writes; essential context and setup updates can still be saved. A crash cannot recover traffic that existed only in the no-session memory buffer.

Save As uses SQLite's online backup into a temporary sibling of the explicitly chosen destination and replaces that destination only after a successful copy. The app then continues in the copy with its recording state intact. The temporary sibling is removed on failure. Close Session closes the named file and returns to an empty memory buffer; neither Close nor startup deletes previous session files.

Agent CLI queries take a consistent SQLite backup of native files before replay, including files currently open in the GUI. Older ZIP files containing `messages.sqlite` and `dashboard.json` are also readable. The GUI asks for an explicit destination when importing such an archive, leaving the original intact. No bulk migration of older captures is required.

The disk recording limit is currently 1 GiB. Reaching it stops recording rather than evicting evidence from a named file. See [Capture sessions](MagicHound-Capture-Sessions.md) for the lifecycle and [agent CLI](../../Agent-CLI.md) for inspection.
