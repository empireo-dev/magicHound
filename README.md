# Magic Hound

Magic Hound is a Windows desktop and command-line research tool for Harry Potter: Magic Awakened. The desktop monitors the selected game's TCP and UDP traffic, retains unknown protocols, and decodes Gate and MH KCP direct-link application frames and their MMO scene operations using the imported message library. The desktop and CLI inspect saved sessions.

## Run the dashboard

Use a 64-bit JDK 21. From the project directory, run:

```powershell
.\gradlew.bat run
```

The Gradle Wrapper fetches the build tools and dependencies on the first build. NetBeans can open this directory as a Gradle project. In Eclipse, use **Import → Gradle → Existing Gradle Project**.

For normal use, follow [Track the live game](#track-the-live-game). The example below exercises the dashboard without the game.

1. Choose **Session → New Session…**, select an `.mhs` filename, then click **Record** and choose **Diagnostic → Synthetic run**. The built-in example produces 19 messages in both directions, including an account login, avatar creation, inventory update, space RPC, and two deliberately unknown messages.
2. Select **update_item**. Its envelope uses a numeric method selector and a local entity alias. The function-call view resolves the avatar and shows `item_id = 42` and `count = 8`. Use the stage selector to see the Protobuf fields or original frame bytes.
3. Drag a catalog group into the dashboard to create another view. Drag a view’s header to move it above/below another view or into another column; the green insertion line previews the drop. Right-click a title for **Move view up/down**. The group visibility eyes filter displayed messages; recording saves all traffic. Drag the dividers between columns to resize all views in a column; drag below a view to resize its height freely. Headers show the selected message’s time (otherwise the latest message’s time), and untitled direction arrows replace the Time/Flow columns. Scroll back to inspect earlier messages or enable **Autoscroll** to follow new arrivals.
4. The chosen `.mhs` is saved continuously. **Session → Open** restores its layout and messages; **Save As** branches into a copy. **Close Session** returns to live monitoring without a file. **Recents** lists ten files. Startup always has no session open. Double-click a row to keep a separate inspector open while browsing.

## MMO Space

The **MMO** catalog group includes scene entry, space binding, scene-routing RPCs, inner scene operations, and nested manager commands. Gate and MMO describe the logical message system; an MMO message can still arrive through Gate. Incoming and outgoing selections share the same MMO group.

**MMO Context** shows the configured gameplay route, scene type/instance, advertised direct endpoint and FEC port, observed endpoint matches, and `_bc_space` bind state/server entity. A `to_bind_space` request is not proof of a successful bind or of the selected gameplay route. `sync_space_info.use_gate_conn` establishes the route; until observed, the route stays unknown. Direct keys are independent of Gate keys.

Select a routing message and open **MMO operations** in the inspector to see each operation's catalog ID, arguments, nested commands, and unresolved candidates. Selecting an inner operation for tracking displays its containing frame. Recording always retains every complete frame once, including sibling operations and original bytes. The live preview lists operation names. Hidden MMO context messages still update the panel and future recording snapshots.

MH KCP direct links now assemble FEC/KCP, apply the independently keyed RC4/zlib streams and decode length-framed MessagePack RPCs. Existing keyed recordings can be reopened or read through the CLI to recover their direct messages. The log shows assembled messages instead of their recognized transport traffic, including ACKs, retransmissions, control and FEC. Original UDP remains in the recording: the inspector has **Source datagrams** for direct inputs and a **Raw transport** browser for the connection. Unassembled or unknown traffic stays visible. The transport is shared across direct-link purposes; MMO is one catalog handler. Direct TCP, legacy KCP, OpenFEC repair, Zstd and native AOI/beast payload codecs remain outside the validated path. See [direct-link decoding, evidence and limits](docs/Direct-Link.md).

Opening old recordings reclassifies them with the current catalog and reconstructs MMO context where the retained traffic permits it. See [MMO implementation and evidence](docs/MMO.md) and the [agent CLI](docs/Agent-CLI.md).

## Recording and display

**Master Inspector** is a separate window that follows the selected message. Close it to hide it and use the main toolbar’s **Master Inspector** button to reopen it on the latest selection. Double-clicking a row still opens an independent inspector for comparison. The main workspace is dedicated to message views.

The master **Record / Pause recording** button records all captured traffic. Group **eye icons** are the view filters: they hide or reveal message groups in live and saved views without affecting saved bytes. Turning a group back on reloads its available recorded history. **Pause tracking** freezes new arrivals in the live panels while recording and protocol monitoring continue. Recording does not automatically resume tracking.

There are no group Record checkboxes, row recording/archive icons, or panel recording borders. Global status shows recording state, saved-record count and displayed-message count. In an open session, recording applies from the time it is enabled; it cannot recover traffic missed by capture or traffic received during a recording pause. Opening another recording pauses writing and live forwarding for review. Old preset recording exclusions are ignored.

## Session files

Magic Hound starts with no session open. Monitoring still runs, retaining observed traffic and context in a rolling 64 MiB memory buffer. **Record** requires an open file. **New Session…** chooses a filename and asks whether to include buffered traffic; **Save buffered traffic** is the default. Discard starts an empty file. Neither choice starts recording automatically. Buffer overflow discards the oldest evidence and is reported in the status; exiting loses unsaved buffered traffic.

The current `.mhs` is a live SQLite database: retained messages and setup changes go directly into that file, so there is no Save action. **Save As…** copies and switches to the chosen file, preserving recording state. Opening a session pauses recording and live forwarding for review; **Record** and **Resume tracking** resume them independently. **Close Session** closes the file and starts a fresh memory buffer. The GUI offers an explicitly chosen editable copy when opening an older ZIP-format `.mhs`; the CLI reads both formats. See [session lifecycle](docs/design/preliminary/MagicHound-Capture-Sessions.md).

## Run from the command line

```powershell
.\gradlew.bat installDist
$hound = '.\build\install\magic-hound\bin\magic-hound.bat'
& $hound demo sample.mhs
& $hound list sample.mhs
& $hound inspect sample.mhs 16
# Rebuild cached classification and context into a new file; the original is unchanged.
& $hound reprocess sample.mhs sample-reclassified.mhs
& $hound gui sample.mhs
```

To generate a distributable ZIP, run `.\gradlew.bat distZip`. The Windows launcher and runtime libraries are under `build/distributions` in that ZIP. The launcher uses the installed JDK.

## Input

### Track the live game

1. In **Connection**, click **Select game…** and select the actual game executable (the process that owns its game connections, rather than a separate launcher). The selection is saved and watched automatically, including on the next Magic Hound launch.
2. Wait for Connection to report **TCP + UDP capture running**. The default **Automatic** interface setting uses active Windows interfaces and Npcap loopback, including interfaces without a default route. **Interface…** allows an explicit adapter if needed. TShark and Npcap must be installed for live capture; failures appear in Connection with a **Retry** action.
3. Launch the patched game and connect normally. The client must send its gate-keylog JSON to **127.0.0.1:52000 UDP**. Magic Hound starts this listener automatically; no key-file or port prompt is needed. See the [client patch](../gate-keylog-patch/README.md).
4. Magic Hound associates TCP connections and UDP socket bindings with the selected executable. It retains unknown TCP segments and UDP datagrams and recognizes Gate's plaintext handshake. **Gate Context** shows the detected remote IP/port, TCP transport, gateway seed, session-key status, and observed RPC salts. The gateway port is discovered automatically.
5. Selected messages and raw traffic appear in the live panels. **TCP → Unknowns** and **UDP → Unknowns** hold unclassified traffic; **Gate** combines both directions, including **Transport** for original TCP segments after Gate is identified. Create a file with **Session → New Session…**, then click **Record** to save all captured traffic, including groups hidden by Track filters. Opening an `.mhs` pauses the live panels and recording for review; monitoring and context updates continue. Resume tracking to display new arrivals.

**Pause tracking** and the catalog's **eye icons** filter the live panels. They do not stop packet capture, Gate detection, decryption, or essential protocol-context updates. Hidden entity lifecycle messages, aliases, and RPC salts still establish the context needed by later messages. While recording, frames are decoded and saved regardless of visibility. When recording is off in an open session, hidden ordinary payloads need not be fully decoded. Without a session, the memory buffer retains all traffic for the New Session choice. Pausing UI tracking does not pause recording. The master Record button controls new message writes to an open session; it does not change tracking.

Start Magic Hound before the game establishes its connection to decode Gate. Already-open connections are still captured as raw TCP, but Gate decoding requires its handshake. **Connections…** lists current and previously observed TCP peers and UDP bindings. UDP peers are identified from captured datagrams and shown in the inspector.

For a broad research recording, create a session file, choose **Setup → Discovery setup**, then **Record**. The log shows assembled Gate and direct-link messages in place of their verified raw TCP/UDP transport. Unassembled and unknown traffic stays visible. Recording includes every raw segment/datagram and readable frame with any setup. Unknown TCP rows are segments, which may contain partial messages or retransmissions; unknown UDP rows preserve datagram boundaries, including empty datagrams.

Double-click an assembled message and choose **Raw transport** to browse its connection's retained original packets, including TCP segments, acknowledgements, setup and retransmissions. Selecting a packet shows its original payload bytes and capture metadata. Direct messages additionally expose per-message **Source datagrams**. The Gate browser is connection-wide; it does not invent one-to-one segment/message boundaries across encryption and continuous compression.

Recording retains original transport **payload bytes**, timestamps, endpoints, process identity, interface ID, and TCP sequence/acknowledgement numbers and flags. Gate ciphertext is stored separately from readable Gate frames. Both reference immutable connection-context snapshots; later-discovered Gate seeds and keys remain available through the connection's latest context. Gate raw rows fold only after the existing transport decoder verifies a complete range and its frames match the session's actual assembled messages. Missing keys, gaps, truncated payloads, incomplete transforms/frames and unverified streams remain visible. Early handshake packets may initially appear under TCP Unknowns, then fold when verified. Track controls the remaining view; all evidence stays recorded. This behavior also applies when reopening a recording. See [storage details](docs/design/preliminary/MagicHound-Session-Storage.md).

Capture is bounded by what Npcap observes and Windows can attribute to the selected executable. A short-lived socket that closes between owner-table polls may never be attributed; unrelated traffic is not admitted to the research session. Early ownership buffers are bounded and overflow is reported. A manual interface override captures only that interface. The retained data is transport payload with metadata, not a complete Ethernet/IP packet capture.

### Diagnostic inputs

The **Diagnostic** menu contains the synthetic run, manual readable/protected TCP capture and PCAP import, Gate stream files, standard input, and **Stop diagnostic input**. These are development inputs; the normal live workflow above does not require them. Stopping a diagnostic input leaves automatic game monitoring running.

The Context row contains protocol state. Capture configuration and process status live in Connection, and the recording ID is shown in the bottom status line. The recording ID persists with a saved session.

### TCP or packet capture

For a manual diagnostic capture, choose **Diagnostic → Capture readable TCP…**. Select the adapter and enter the server's TCP port before the client connects. For a saved PCAP or PCAPNG, use **Open readable TCP capture…** and the same server port. The port identifies direction. TCP segments are reordered and duplicate bytes discarded independently for each stream and direction. A missing beginning, unresolved gap, or truncated payload is reported.

```powershell
& $hound interfaces
# Use the adapter number from the list and the port of your readable Gate source.
& $hound sniff walk.mhs $adapter $port 60
& $hound pcap review.mhs traffic.pcapng $port
```

### Protected traffic from the live client

The live client's gateway stream is zlib-compressed and then RC4-encrypted. To read
it, capture the raw TCP and supply the per-connection RC4 session key from a
**gate keylog** produced by the [gate-keylog patch](../gate-keylog-patch) to the
client. Magic Hound keys each connection to its record by the plaintext gateway
seed, then decrypts and inflates the stream before the frames reach the decoder.
Everything else — RPC salts, entities, aliases — is still learned in-band. The
Context panel's **Session key** field reports the keylog source. See the
[format and decode spec](../gate-keylog-patch/SPEC.md).

```powershell
# Offline: a pcap plus the keylog file the patched client wrote.
& $hound pcap session.mhs traffic.pcapng $port path\to\gate_keylog.ndjson

# Live: receive keys over UDP while sniffing (set the same address in the game).
$env:HPMA_GATE_KEYLOG_ADDR = "127.0.0.1:8787"
& $hound sniff session.mhs $adapter $port 120
```

For manual capture or PCAP import, use **Diagnostic → Open protected TCP capture…** or
**Capture protected TCP…**; both prompt for a keylog file and/or a UDP port. The
keylog file path may also be given with `HPMA_GATE_KEYLOG`.

### File or standard input

Each UTF-8 JSON line contains a connection identifier, `C2S` or `S2C`, an ISO-8601 timestamp, and a Base64 byte chunk. Use a distinct connection ID for each connection. A frame may cross chunks and a chunk may contain multiple frames. A frame receives the timestamp of the chunk that completes it. For example, this line carries one empty outbound seed request.

```json
{"connection":"demo-1","direction":"C2S","time":"2026-11-30T12:00:00Z","bytes":"AgAAAAAA"}
```

```powershell
& $hound sample | & $hound capture piped.mhs
& $hound capture captured.mhs path\to\readable.ndjson
```

The CLI prints rows as frames arrive and finalizes the bundle at EOF. If the producer ends mid-frame, the CLI reports the error and preserves complete recorded frames. For a dashboard run with an external producer, pipe its output to `magic-hound.bat gui`, start recording, then choose **Diagnostic → Read standard input**.

## Project layout

| Package or tool | Responsibility |
| --- | --- |
| [catalog](src/main/java/org/magichound/catalog) | Loads stable message IDs, tags, argument bindings, and Protobuf descriptors. The generated Gate operation table selects body types by direction and ordinal. |
| [direct](src/main/java/org/magichound/direct) | Shared MH KCP/FEC assembly, RC4/zlib streams, direct RPC correlation and catalog dispatch, independent of subsystem. |
| [gate](src/main/java/org/magichound/gate) | Reassembles frames, resolves entities and directional RPC indexes, and interprets MessagePack arguments. |
| [input](src/main/java/org/magichound/input) | Supplies synthetic and external chunks, runs TShark, and reassembles TCP payloads. |
| [session](src/main/java/org/magichound/session) | Applies tracking and recording selections, retains live history, stores connection context and original frames in SQLite, and saves and opens bundles. |
| [ui](src/main/java/org/magichound/ui) | JavaFX catalog tree, dashboard panels, scrubber, inspector, and working session. |
| [Main](src/main/java/org/magichound/Main.java) | Desktop launcher and CLI commands. |

A maintainer refreshes the checked-in catalog with `.\gradlew.bat importCatalog` using Python 3 and the sibling message library. Supply `-Pcatalog=PATH` to read a different catalog file. The importer reads SQLite in read-only mode. Generated code and resources ship with the app, so a normal build needs only the Magic Hound checkout. [Importer](tools/import_catalog.py)

## Agent analysis CLI

Use `magic-hound read SESSION.mhs COMMAND` for structured, read-only recording analysis. Commands include `summary`, `connections`, filtered `messages`, `inspect`, `window`, `stats`, `context`, `events`, `export`, and TCP/UDP `stream` export. Gate classification and typed argument decoding use the same implementation as the GUI, with context replay before filtering. Source recordings remain unchanged. JSON/NDJSON output, stable IDs, pagination and decoder/catalog fingerprints support automated analysis.

See the [agent CLI reference](docs/Agent-CLI.md) for commands, output schema, examples, and transport reassembly behavior. Start with `magic-hound read --help`.

## Reclassifying older recordings

`reprocess SOURCE.mhs OUTPUT.mhs` replays the saved readable frames with the current catalog and decoder. It rebuilds cached labels and fills missing RPC salts from recorded entity initialization and salt announcements. Existing nonempty saved salts take precedence, since they may come from unrecorded traffic. It preserves frame and raw-transport bytes, sequence numbers, timestamps, connection IDs, recording identity, and control events. Raw transport rows are left intact; this command does not yet replay encrypted TCP or decode UDP. Legacy dashboard presets migrate to the unified Gate group. The output must be a new filename.

The 3 December live run exposed two missing salt paths: Python byte strings in MessagePack `set_send_rpc_salt` arguments, and the outgoing salt in `ClientAccount`/`ClientAvatar` initialization (default `"0"` when its `salt` field is absent). Both are now handled even when those messages are hidden. Older recordings with empty salt contexts can be recovered when they contain the relevant setup frames. Open the reclassified copy to see the rebuilt labels; merely opening an old file does not perform a full replay.

## Verification

Run `.\gradlew.bat test` on Windows. The tests exercise framing, recording independent of display filters, unknown and failed messages, saved context, reopening, and the real JavaFX dashboard. The dashboard test opens and closes a temporary window with an isolated working session. [Design and milestones](docs/design/preliminary/MagicHound-Progress.md)

After `installDist`, run `python tools/check_loopback.py --output build/loopback.mhs` for a live adapter check. It sends the synthetic exchange between two local sockets and checks the saved frame bytes, directions, and inventory RPC classification. This check requires Wireshark's TShark and the Npcap loopback adapter.

To check automatic discovery on Windows with Npcap, run the opt-in integration test:

```powershell
$env:JAVA_TOOL_OPTIONS = '-Dmagichound.integration=true'
.\gradlew.bat test --tests org.magichound.input.GameMonitorIntegrationTest
Remove-Item Env:JAVA_TOOL_OPTIONS
```

These checks use **Automatic** across the active adapters, with the test Java process as the selected executable. A separate multi-interface regression check verifies that all 12 datagrams in a burst reach the live feed. They exercise a synthetic protected exchange on an arbitrary TCP port, keys delivered over UDP 52000, an already-open unknown TCP connection, and unknown UDP datagrams, including an empty datagram. Close other listeners on that UDP port before running the check. It does not contact the game's service.

### Direct-link client keys

The same localhost UDP 52000 listener accepts v1 `hpma-direct` JSON alongside Gate key records. Direct keys stay separate from Gate keys. For uniquely matched captured connections, `TrafficContext.directKeys` preserves the full client record, including exact decimal seed, key, purpose (`direct_type`), channel, instance/avatar/server entity identifiers, PID and timestamp. The inspector exposes Direct link context; CLI contexts include the key only with `--keys`. Late keys update the latest connection snapshot and survive saving even without another packet.

Matching requires the selected process PID, remote endpoint and TCP versus KCP/UDP transport. The client timestamp must fall within the captured flow interval (with two seconds of tolerance). Duplicate records are deduplicated; separate channels/session records are retained. Ambiguous endpoint matches and keys for uncaptured connections remain pending in the running key listener rather than being assigned by guess. The supplied format has no local endpoint, so simultaneous same-peer connections may require additional identifying evidence. Pending unmatched keys are not yet archived. No existing capture is rewritten. Direct payload decryption remains separate work.
