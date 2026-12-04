# MagicHound progress and milestones

## Explicit session files and continuous saving — 4 December 2026

Startup now has no session open. The Session menu provides New Session, Open, ten Recents, Save As and Close Session; Discard and Save are removed. Record is disabled without a file. Monitoring continues into a bounded 64 MiB memory buffer without a hidden disk database. New Session chooses an explicit filename and defaults to saving buffered traffic, with discard and cancel alternatives. Hidden/paused display traffic is included. Closing a session returns to an empty buffer; restarting never silently reopens a session.

Native `.mhs` files are now live SQLite databases containing messages, contexts, events and the dashboard preset. Recording commits directly to the selected file, and setup changes persist continuously. Save As makes a consistent backup and continues into that branch without stopping recording. Open pauses recording and forwarding for review. Switching files preserves live protocol context and partial assembly. The CLI reads a consistent private backup of native files; old ZIP captures remain readable and the GUI imports them only into an explicitly chosen editable file. Existing old captures and hidden working files are not rewritten or deleted automatically.

Regression coverage verifies no implicit session creation, the Record guard, buffer inclusion/discard and eviction, immediate visibility of committed writes, independent Save As branches, setup persistence, Close/restart behavior, ten unique recents and failed-open preservation. GUI coverage checks disabled/enabled Record and the revised menu; existing context tests verify partial Gate input survives a session switch.

Verification: `test installDist --offline` passed with **91 tests: 88 passed, 3 optional live Npcap checks skipped, zero failures**. The rebuilt distribution contains the new session lifecycle.

## Drag views between column stacks — 4 December 2026

View headers now initiate MOVE drags. A green insertion marker previews the target slot in the same column or another column, including empty-column drop targets. Views remain in ordered stacks; moving a view closes its previous gap without redistributing unrelated views. Edge scrolling supports destinations beyond the viewport. Escape/outside drops leave the stored arrangement unchanged, and drag state is cleaned up on completion and shutdown. Table selection/double-click behavior, height handles and column dividers remain independent.

Presets retain `panelLayout` per column count, in addition to heights and width dividers. Moves reuse the existing view/table objects and retain selected messages. Narrow/wide layouts restore their saved assignments; removed views cannot reappear through stale layout entries. Context-menu **Move view up/down** uses the same insertion logic.

Regression checks cover cross-column moves, upward/downward same-column insertion, no-op/invalid targets, empty columns, selection/height retention, preset serialization, responsive restoration and removed views. Native input verification was unavailable: the JavaFX mouse driver delivered no input and the Computer Use service returned `Transport closed`. This is a verification limitation, not a passing gesture test.

Verification: `test installDist --offline` passed with **87 tests: 84 passed, 3 optional live Npcap checks skipped, zero failures**. Rendered previews confirmed the insertion marker and cross-column result while retaining selected-message highlighting and view heights.

## Separate Master Inspector — 4 December 2026

Moved the shared inspector into a reusable **Master Inspector** window. The main toolbar opens/restores it, while selecting messages or using the scrubber continues updating it even when hidden. Closing it does not cause subsequent selections to reopen it automatically. Removing the embedded inspector and vertical split gives the message views the full main workspace height. Double-click and **Open window** still create independent inspectors that retain their own message and stage. The application closes owned inspector windows on shutdown.

Documentation and GUI regression coverage now distinguish the main dashboard, the selection-following master, and frozen comparison windows. Coverage checks close/select/reopen, singleton behavior, double-click comparisons and raw transport browsing from the detached master.

Verification: the JavaFX dashboard regression and `installDist --offline` passed. Rendered previews confirmed the full-height main message field and the separate Master Inspector layout.

## Compact message views and resizable columns — 4 December 2026

Removed table timestamps and panel Track checkboxes. Shorter headers show selected-message time, falling back to the latest visible message; hover shows the complete timestamp. The untitled narrow direction column uses green right arrows for incoming and red left arrows for outgoing traffic, with direction tooltips. Group eyes remain the visibility controls.

Replaced occupied-grid-row placement and row-span sizing with column stacks. Standard vertical split-pane dividers resize all views in a column together. Vertical panel dividers resize continuously in logical pixels: fitted stacks exchange height with the next panel, while an overflowing field moves lower panels without changing their heights. Size changes render during dragging and persist on release. Presets save pixel heights and divider positions per column count; obsolete row-span sizes are ignored. The removed All Traffic filter cannot leave a loaded preset globally locked off.

Regression coverage checks selected/latest header times, direction tooltips, fitted neighbor resizing, scrolling-mode height preservation, shared column widths and preset persistence. Rendered fitted and scrolling previews confirm the compact layout. See [view layout](MagicHound-Dashboard-Panels.md) for the current behavior.

Verification: `test installDist --offline` passed with **87 tests: 84 passed, 3 optional live Npcap checks skipped, zero failures**. Both fitted and scrolling JavaFX previews were visually checked. The runnable distribution includes the new layout.

## Compact group selector — 4 December 2026

Replaced left-hand group checkboxes with compact right-aligned eye toggles: no outline, green fill when visible, dull red fill when hidden. Row separators keep names associated with their controls; framed larger top-level headings and contrasting second-level category backgrounds clarify the hierarchy. The redundant All Traffic selector row and extra Track legend are removed. Long names truncate with path tooltips, and the eye column stays aligned across indentation levels and narrow panel widths.

Filtering and recording still use the existing selection model. Parent-off state preserves descendants’ selections; children display dim red eyes until the parent is restored. Context menus, drag-to-panel, double-click-to-panel and keyboard toggling remain available. The All traffic message view and master tracking control remain separate from the group selector.

Verification: the existing JavaFX dashboard regression passed; rendered previews at 320 px and 220 px confirmed right-edge alignment, distinct hierarchy styling, readable on/off eye states and name truncation. The runnable distribution was rebuilt.

## Gate TCP uses the assembled-message log — 4 December 2026

Gate now follows the same presentation rule as direct links: complete messages replace verified transport rows in the log, while original segments stay recorded and accessible through **Raw transport** in the message inspector. The shared packet browser includes connection control and retransmissions, with original bytes, IDs, endpoints, direction and TCP metadata. Gate evidence is connection-wide; no exact message-parent association is claimed for compressed stream segments.

The verification pass reuses Gate discovery/reassembly/decryption and matches its readable frames against actual session messages before folding a complete range. Unknown protocols, midstream captures, key waits, gaps, incomplete payloads/transforms/frames and mismatched output stay visible. Classification success is not required for a structurally complete Gate message. Track remains the sole display filter and Record still saves all evidence. Startup and archive replay apply the same rule; CLI raw-evidence queries remain unchanged.

The latest 14:58 capture retains all **855 Gate messages**, folds **1,664 Gate TCP segments** into the inspector, and keeps **1,769 other TCP segments** visible. All **171 direct RPCs**, **651 retained direct datagrams** and **425 unrelated unknown UDP records** retain their previous behavior. The source recording still contains **5,535 records**.

Verification: `test installDist --offline` passed with **87 tests: 84 passed, 3 optional live Npcap checks skipped, zero failures**. Regression checks cover live/reopened Gate inspection, byte preservation, late keys, gaps, midstream captures, output mismatches, partial ciphertext and split continuous-zlib flush markers, hidden unrecorded raw evidence, and JavaFX log/filter/packet-browser behavior.

## Transport folding correction — 4 December 2026

The initial folding implementation hid only 211 of the latest capture’s 651 MMO datagrams; 440 ACKs, retransmissions, controls and FEC shards remained visible. This was insufficient for the intended message log. The corrected decoder accounts for validated transport ranges and folds their transport records once there are no outstanding gaps, key waits, fragments or partial frames. Failed/unrecognized inputs remain visible. Original bytes and record IDs stay unchanged.

The inspector retains exact per-message source references and adds **Transport datagrams**, a packet browser for the complete retained transport of that direct connection. Ancillary packets are labeled by transport role without fabricating message-parent links. Both archive opening and workspace startup reprocess saved evidence, so restoring the previous working session also applies the correction. Regression coverage includes ACKs, retransmissions, late FEC parity, the packet browser and the real 14:58 capture.

Verification: `test installDist --offline` passed with **81 tests: 78 passed, 3 optional live Npcap checks skipped, zero failures**. On the latest capture, all 651 MMO transport datagrams fold out of the log, all 171 assembled RPCs remain, and all 425 unrelated unknown UDP records stay visible. All 651 transport records remain available in the inspector’s connection packet browser.


## Assembled messages replace constituent log rows — 4 December 2026

The dashboard now folds linked raw datagrams into assembled direct-message rows, both live and when opening a saved capture. All original packet records remain unchanged in the recording. The inspector's **Source datagrams** section exposes their exact payloads and capture metadata. Unassembled/unknown traffic stays visible; packets with pending frame data are folded only after that assembly completes. Track filters continue to control the resulting message view, without additional filter controls or per-message recording rules. Agent CLI evidence queries/exports retain the raw records and stable references.

Hidden source packets are also retained within bounded unrecorded live history for inspecting a selected assembled message. Missing/expired evidence is explicitly marked. Coverage includes five-fragment replacement, persistence and exact raw-byte inspection, hidden unrecorded sources, partially assembled packets, the latest capture and JavaFX log/inspector behavior. See [presentation contract](../../Direct-Link.md#log-presentation-and-raw-evidence).

Verification: `test installDist --offline` passed with **79 tests: 76 passed, 3 optional live Npcap tests skipped, zero failures**. The JavaFX test verifies that five arriving datagrams become one message row, their original bytes appear in the inspector, and toggling Track does not restore duplicate rows. The latest saved capture keeps all 171 assembled RPCs and all 425 unrelated unknown UDP records visible while retaining every source packet in storage.


## New live-capture audit — 4 December 2026

The 14:58 recording already contains 171 assembled direct RPCs from 651 MMO UDP datagrams on four links. Independent reassembly/decryption matches every body byte for byte, with no retained gaps, unfinished fragments or failed parity. Raw datagrams remain visible as preserved transport evidence. Found a stale Unknown label on one early `request_seed` and false-positive KCP diagnostics on separate timestamp-echo probes; neither loses MMO messages. There are also 26 ambiguous nested receiver references and 99 other-protocol UDP datagrams requiring separate classification research. See [capture audit](../../Direct-Link-Capture-2026-12-04.md). This investigation made no code or recording changes.


## Shared direct-link wire decoding — 4 December 2026

Implemented the [wire handoff](../../../../network-research/direct-link-wire.md) as reusable `org.magichound.direct` transport/RPC layers, independent of MMO purpose. MH control/FEC negotiation, XOR recovery/parity, command-aware KCP bundles, reliable ordering/fragments/deduplication, independent RC4/zlib states and framed MessagePack now feed live capture and saved-session replay. Late keys resume queued deliveries; decoded seed/instance/avatar plus binding/channel checks verify key association. MMO expansion reuses the Gate catalog path; battle and other direct purposes retain generic direct context without inheriting MMO service IDs.

Original datagrams and derived application frames remain separate evidence, with source-record/KCP references and immutable direct metadata. Track remains the sole display filter and does not affect recording or transport state. GUI opening and CLI replay rebuild derived frames without duplicates; CLI adds `--kind direct`, direct context/provenance and transport diagnostics. MMO Context reflects decoded bind replies and direct scene configuration.

Acceptance: the 22:10 saved session yields all **134 RPCs, including 128 encrypted**, from its two keyed links. All plaintext bodies match the independent research decoder byte for byte. Details and remaining direct TCP/legacy KCP/OpenFEC/Zstd/AOI boundaries are documented in [Direct-Link.md](../../Direct-Link.md). Earlier entries below describe historical limitations superseded by this implementation.

Verification: `test installDist --offline` passed with **75 tests: 72 passed, 3 optional live Npcap checks skipped, zero failures**. The installed CLI returned 134 `kind: direct` records with provenance; the original archive SHA-256 remained `eac7fe7a20557b4ff6053dd7b16203356bca95c4c2597fdaefd61efe1648109c`.


## Direct-key display correction — 3 December 2026

The 22:10 session saved both direct-link keys on their correct UDP connections, but MMO Context did not report availability: the producer uses `SpaceDirectLinkProxy` while the consumer checked only the example name `SpaceDirect`. Both names now identify the space purpose; battle keys remain excluded. Raw producer type strings and stored key records are unchanged. Regression coverage exercises the actual producer name and battle isolation. This was an MMO context/display mismatch, not failed key capture or decryption.


## Direct-link key ingestion — 3 December 2026

UDP 52000 accepts `hpma-direct` v1 records in a store isolated from Gate keys. Unique PID/remote/transport/time matches attach complete key records to immutable transport contexts. Latest connection snapshots retain late keys. SpaceDirect availability feeds MMO Context; all purposes/channels retain their own metadata. Inspector and CLI context views expose the records (`--keys` required for CLI key values). Same-endpoint ambiguity is left pending; unmatched keys currently remain in memory. Native payload framing/cipher decoding is unchanged. See the README's Direct-link client keys section for association limits.


## Record everything; Track filters the view — 3 December 2026

This supersedes the selective-recording behavior described in earlier progress entries. The master Record control now saves every captured raw TCP/UDP payload and readable frame, including hidden, unknown, failed and MMO traffic. Pausing live tracking does not pause recording; starting recording does not force tracking on. Existing Track checkboxes filter live and saved history, and enabling a group can reveal its previously hidden saved messages.

Removed per-group Record checkboxes, recording-selection events, message dots/archive icons and panel recording borders. Status reports the global recording state and saved/displayed counts. Presets contain view selections only; obsolete recording exclusions are ignored. No old captures are rewritten. The raw/context storage model and global recording size limit remain unchanged.

Verification: `test installDist --offline` passed with **58 tests: 55 passed, 3 optional live Npcap tests skipped, zero failures**. Tests cover all-hidden recording with the live display paused, failed/unknown frames, TCP/UDP (including empty datagrams), exact-byte/context preservation on reopen, view filter changes, and removal of recording controls/indicators from JavaFX. The rendered dashboard was visually checked and the runnable distribution rebuilt.

Earlier entries below describe implementation history, including the now-replaced selective-recording design.


## MMO Space classification and context — 3 December 2026

Magic Hound now imports all 672 MMO catalog types as well as Gate types, retaining existing IDs that moved from Gate to MMO. Shared GUI/CLI decoding expands routing batches and nested manager operations, keeps unknown/malformed children, and reports ambiguous receiver candidates. Inner-type tracking and recording preserve the complete containing frame and its context once.

The new **MMO Context** row separates configured Gate/direct routing from `_bc_space` bind instructions and observed endpoints. Hidden context traffic continues to update state. Saved snapshots include scene/routing/bind metadata independently of Gate keys; old recordings reconstruct available context on replay. Matching owned raw traffic appears under MMO Transport and remains unframed. Direct cipher/framing, native AOI/beast decoding and active-component resolution remain explicit research boundaries.

The existing 3 December recording yields 56 MMO Gate frames (including two `op_enter_shop` operations) and 631 UDP datagrams matching advertised space endpoints. Its configured route stays unknown because no readable `sync_space_info` is available. [Implementation, context definition and limitations](../../MMO.md).

Verification: `test installDist --offline` completed with **57 tests: 54 passed, 3 optional Npcap integration tests skipped, zero failures**. The populated MMO Context panel was rendered and visually checked at 1280×800. The installed launcher was rebuilt. A final CLI replay still returns 687 MMO-tagged records, and the source archive's SHA-256 remains unchanged.


This is the source for development order, milestones, tasks, and progress for MagicHound and Afterlife. Design documents describe how the tools work and link here for sequencing and status.

Last reviewed: 4 December 2026. This status includes the current working-tree implementation.

## Development sequence

1. **Build live tracking and session recording together.** Develop the desktop GUI around multiple views from the start. Provide a CLI view of the same core for inspecting test output and research runs.
2. **Use Gate for the first end-to-end run.** Start with the existing message library. Exercise the workflow with synthetic input before moving to a live Windows run against the game's service.
3. **Test and refine the first-draft research workflow.** Use synthetic and saved runs to improve the UI and the experience of tracking, inspecting, and reviewing messages now. Use the first live HPMA recording to validate and refine that workflow further.
4. **Broaden message coverage.** Once the first workflow has been refined, incorporate more message types as the research develops.
5. **Start Afterlife when capture and classification are robust enough.** Revisit readiness once MagicHound has demonstrated both in research runs.

## First milestone for Gate

1. **Verify with synthetic input first.** Exercise the path from readable Gate frames through interpretation, display, recording, and reopening. Include a known avatar RPC and an unknown message.
2. **Make the first live recording with MagicHound.** Follow connection and login into the avatar session, walk around, and see what traffic appears. Protected TCP capture now has an implemented [keylog input path](MagicHound-Capture-Sessions.md#live-input); the first live Gate recording has now been verified and reclassified (see below).
3. **Save and reopen the run.** Confirm that message order and directions match. Verify that the same available definitions recover a known RPC's method and decoded argument values from its readable frame and saved context. Unknown messages remain available with their original frames for later research.

### RPC recipient selection

Gate routes entity RPCs by the addressed entity ID or its connection-local alias. `ClientAccount` handles login and character selection. The reference run observed `ClientAvatar` creation before the account entity was destroyed, so both can be present during the transition. Record enough connection context to recover the addressed entity when inspecting a saved RPC. [Gateway flow](../../../../network-research/gateway-flow.md) · [Account login](../../../../network-research/account-login.md)

## Progress

### First-draft application

The Java 21 application now includes the catalog importer, Gate decoder, multi-panel JavaFX dashboard, CLI, and SQLite session recorder. The synthetic run covers connection setup, account login, avatar creation, inventory and space RPCs, and unknown traffic in both-direction capture. Automated checks exercise selective recording, connection-context recovery, and reopening. [Build and run Magic Hound](../../../README.md)

The dashboard includes catalog Track and Record controls, multiple message panels, synchronized navigation and autoscroll, a resident inspector and separate inspector windows, setup presets and history, and working-session recovery. Saved `.mhs` bundles retain original TCP/UDP payloads, readable Gate frames, connection context, and dashboard setup. These are implemented first-draft features; hands-on testing and refinement of their UI and use flow are the current focus.

The Connection panel now owns executable selection, interface selection, process status, observed endpoints, and capture errors/retry. Selecting a game starts monitoring automatically and restores it on app launch. Automatic interface selection uses active Windows interfaces and Npcap loopback, with an explicit override available. The UDP key listener starts on `127.0.0.1:52000`.

Gate discovery buffers the beginning of TCP connections until Windows identifies their owner, then verifies the Gate seed request/reply. Gate Context shows the detected endpoint, TCP transport, handshake/key state, seed, and directional RPC salts. The user no longer supplies a gateway port. Synthetic and manual inputs are under **Diagnostic**.

UI tracking controls filter forwarding to live panels; internal monitoring and essential context updates continue even when all message types are hidden. Hidden ordinary payloads skip deep interpretation. Opening a saved session pauses the panels and recording while preserving active live connection state, including partial frames. The recording ID is displayed in the bottom status line.

### Capture inputs

The TCP adapter uses TShark on Windows to capture on a selected interface and server port, or to read a PCAP/PCAPNG. A Windows Npcap loopback run sent the synthetic exchange over two sockets, captured all 19 frames in order, and matched their bytes and directions after reopening. The inventory RPC resolved to library ID 2821. File and standard-input adapters also accept already-readable chunks. Tools and commands for reproducing these checks are in the [README](../../../README.md#verification).

Protected TCP input is implemented in both the GUI and CLI. The sibling gate-keylog patch supplies per-connection RC4 keys through an NDJSON file and/or loopback UDP. MagicHound correlates keys with the plaintext gateway seed, applies independent RC4 state per direction, and inflates the continuous zlib stream after the handshake transition. The resulting readable frames use the existing decoder and recorder; RPC salts, entity types, and aliases are learned in-band. Capture must include the connection handshake. KCP reassembly is outside the current input implementation. [Protected capture instructions](../../../README.md#protected-traffic-from-the-live-client) · [Keylog contract](../../../../gate-keylog-patch/SPEC.md)

### General TCP/UDP research capture — 3 December 2026

Capture is now independent of Gate recognition. The selected executable's TCP peers and UDP bindings authorize raw traffic before protocol parsing. The recorder retains unknown TCP segments (including midstream connections, retransmissions and control packets), UDP datagrams (including empty datagrams), and protected Gate TCP payloads alongside readable Gate frames. Unknown UDP includes possible battle/space KCP traffic; its application protocol is not yet decoded.

Raw rows preserve payload bytes, timestamp, direction, endpoints, PID/executable, interface ID, TCP sequence/acknowledgement/flags, and declared payload length. Connection context is stored as immutable referenced snapshots, with a latest-context link that retains late Gate seeds/keys even after recording pauses. Inspectors show raw bytes and context. Existing Gate-only sessions still open; `reprocess` preserves raw transport records without interpreting them as Gate frames.

The selector now has one **Gate** group for both directions, plus **TCP → Unknowns** and **UDP → Unknowns**. **Gate → Transport** exposes recognized Gate's raw segments. Catalog IDs, catalog direction tags, and recorded direction are unchanged. Old directional panels merge; old disabled selections are retained conservatively in the shared group. **Discovery setup** enables broad recording across all groups.

Live capture waits for TShark's Main startup notification, after adapter initialization, before reporting readiness. The earlier “Capturing on” line precedes adapter initialization and could lose traffic sent immediately after the ready indicator. Capture remains subject to Npcap/interface visibility, bounded ownership buffers, and Windows polling: sockets that disappear between owner-table samples can remain unattributed. The session contains transport payloads and metadata rather than full Ethernet/IP packets.

### Automatic-capture regression fixed — 3 December 2026

The first generalized-capture build passed tests using an explicitly selected loopback interface but stalled in real Automatic mode with five adapters. Enabling unrestricted TShark INFO logging to detect startup also enabled per-packet Capchild logging. A two-adapter reproduction reported a corrupted dumpcap control message (`Message d ... > buffer size`) and delivered only two of six probe datagrams; the single-adapter run delivered all six. Restricting INFO logs to the `Main` domain restored all six with five adapters. Readiness now uses Main's `Capture started.` notification. The capture filter and non-promiscuous setting are also specified before the interface list so they apply to every adapter.

The protected Gate and unknown TCP/UDP integration checks now use **Automatic**, and a new multi-interface regression check requires delivery of an entire 12-datagram burst. This covers the actual automatic capture path rather than merely checking that interface discovery returns a list.

### Verification evidence

After the Automatic-mode regression fix, `test installDist` passed with **43 tests, zero failures, and zero skipped tests**, including all three live Npcap checks across this machine's five automatically selected interfaces. The runnable distribution was rebuilt with the fix.

On 3 December 2026, the generalized-capture build passed `test installDist` with **42 tests, zero failures, and zero skipped tests**, including both real Windows/Npcap checks. The installed distribution was rebuilt. Tests cover unknown/midstream TCP, retransmissions, wildcard UDP ownership, unrelated-process exclusion, empty datagrams, late Gate keys, mixed raw/readable session round trips, legacy layout migration, unified Gate filtering, and raw-row inspection in the JavaFX dashboard.

On 2 December 2026, `test installDist` passed with **28 tests, zero failures, and zero skipped tests**, including the opt-in Windows/Npcap integration check. The runnable distribution was rebuilt under `build/install/magic-hound`. The JavaFX test's rendered dashboard was also visually inspected.

The automated suite covers Gate workflows, session behavior, TCP reassembly, process discovery, protected transport, and the JavaFX dashboard. New checks cover automatic Gate recognition on arbitrary ports, delayed process ownership, unrelated traffic, late key delivery without further TCP packets, hidden context-bearing messages, and opening a recording during a partially received live frame.

The opt-in Windows/Npcap integration test passed with the complete automatic monitor against a synthetic protected loopback connection. It uses the Java test process as the selected executable, discovers the TCP port, receives the key on UDP 52000, and compares recovered bytes in both directions. Automatic interface discovery also passed. The subsequent live-run verification is described below. [Verification commands](../../../README.md#verification)

### First live Gate recording — 3 December 2026

The live sample contains 1,397 original readable frames on one Gate connection, including login, travel between areas, and duel-related setup and completion. Two decoder bugs left both RPC salts absent from saved context: byte-string salt arguments were ignored, and the outgoing salt supplied in account/avatar initialization was not read. The fixed decoder handles both, including hidden setup messages and byte-string map keys. Both directional salts in this sample are `"0"`.

Reprocessing recovered 1,396 known messages with no decode failures. The remaining Unknown is `destroy_entity`, a recognized Gate operation without a dedicated message-library entry. A separate reclassified `.mhs` preserves all frame bytes, timestamps, sequence numbers, connection IDs, recording identity, control events, and dashboard setup. The original bundle was not modified. The CLI now provides `reprocess SOURCE.mhs OUTPUT.mhs` for this operation.

The sample includes `to_bind_battle`, `start_battle`, and `client_trig_battle_end`. The bind requests a direct link with `use_tcp_direct=false`, consistent with the client's KCP path. The direct battle stream is not present in this Gate-only recording. Five space binds also specify `use_tcp_direct=false`.

Regression tests cover byte-string and named-map salt announcements, initialization salts and defaults while UI tracking is disabled, saved-context reconstruction, and byte-for-byte preservation of both Unknown and decode-failed frames.

### Agent recording analysis CLI — 3 December 2026

Implemented `read SESSION.mhs COMMAND` with JSON/NDJSON summaries, connection listings, filtered/paginated records, detailed inspection, neighboring-message windows, grouped/time-bucket statistics, context lookup, recording events, decoded export, and TCP/UDP transport export. Agent commands use the shared Gate decoder and session inspector, replaying saved context before filtering in an extracted temporary copy. The source bundle and GUI workspace remain unchanged. Structured MessagePack/protobuf values are projected directly by the shared decoder, preserving binary values, extensions, non-string map keys, absent values, and integers beyond JavaScript's exact range. Machine-readable output is UTF-8 even under a legacy Windows console code page.

TCP reconstruction orders segments across sequence wrap, deduplicates matching overlaps, reports conflicting overlaps and missing ranges, and writes separate contiguous binary chunks with source-record references. UDP export preserves every datagram, including empty ones. This does not infer unknown application framing or regenerate readable Gate frames from encrypted raw transport. Commands expose versioned output, decoder/catalog fingerprints, stable recording/sequence IDs, explicit byte output, and optional transport keys. See the [agent CLI reference](../../Agent-CLI.md).

`test installDist` passed: **47 tests passed, zero failures, three opt-in live-capture tests skipped** (50 total). Seven new tests cover typed decoding, legacy context repair before filtering, source preservation, pagination/queries, NDJSON export, TCP wrap/reordering/gaps/conflicts, UDP boundaries, unsigned protobuf numbers, and UTF-8 stdout. The installed launcher was also exercised against the latest 15,374-record / 242-connection capture: summary and RPC inspection succeeded, 54 UDP datagrams and 1,156 directional TCP records exported successfully, and the source bundle's SHA-256 remained unchanged.

### Next work

1. Continue hands-on UI refinement using the live sample, including making it obvious when the master Record control is enabled but all message types are excluded from recording.
2. Review the now-classified travel and duel setup flows. Record a new broad sample to inspect the now-retained unknown UDP/TCP alongside Gate. KCP/battle message decoding remains future work.
3. Broaden catalog coverage as research establishes additional operations and nested commands. Revisit Afterlife once the capture/review workflow is robust in repeated runs.
