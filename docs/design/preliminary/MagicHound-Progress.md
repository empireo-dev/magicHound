# MagicHound progress and milestones

This is the source for development order, milestones, tasks, and progress for MagicHound and Afterlife. Design documents describe how the tools work and link here for sequencing and status.

Last reviewed: 3 December 2026. This status includes the current working-tree implementation.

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

### Next work

1. Continue hands-on UI refinement using the live sample, including making it obvious when the master Record control is enabled but all message types are excluded from recording.
2. Review the now-classified travel and duel setup flows. Record a new broad sample to inspect the now-retained unknown UDP/TCP alongside Gate. KCP/battle message decoding remains future work.
3. Broaden catalog coverage as research establishes additional operations and nested commands. Revisit Afterlife once the capture/review workflow is robust in repeated runs.
