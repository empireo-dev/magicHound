# Magic Hound

Magic Hound is a Windows desktop and command-line research tool for Harry Potter: Magic Awakened. The desktop monitors the selected game's TCP and UDP traffic, retains unknown protocols, and decodes Gate application frames using the imported message library. The desktop and CLI inspect saved sessions.

## Run the dashboard

Use a 64-bit JDK 21. From the project directory, run:

```powershell
.\gradlew.bat run
```

The Gradle Wrapper fetches the build tools and dependencies on the first build. NetBeans can open this directory as a Gradle project. In Eclipse, use **Import → Gradle → Existing Gradle Project**.

For normal use, follow [Track the live game](#track-the-live-game). The example below exercises the dashboard without the game.

1. Click **Record**, name the run, and choose **Diagnostic → Synthetic run**. The built-in example produces 19 messages in both directions, including an account login, avatar creation, inventory update, space RPC, and two deliberately unknown messages.
2. Select **update_item**. Its envelope uses a numeric method selector and a local entity alias. The function-call view resolves the avatar and shows `item_id = 42` and `count = 8`. Use the stage selector to see the Protobuf fields or original frame bytes.
3. Drag a catalog group into the dashboard to create another view. Right-click a panel title to move it earlier or later in the grid. The checkboxes control tracking and recording. Scroll back to inspect earlier messages or enable **Autoscroll** to follow new arrivals.
4. Choose **Session → Save** to write an `.mhs`. **Session → Open** restores the panel layout and recorded messages. Double-click a row to keep a separate inspector open while browsing. An unfinished working session is recovered from `%USERPROFILE%\.magic-hound` on the next launch.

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
5. Selected messages and raw traffic appear in the live panels. **TCP → Unknowns** and **UDP → Unknowns** hold unclassified traffic; **Gate** combines both directions, including **Transport** for original TCP segments after Gate is identified. Click **Record** when you want to save the selected rows. Opening an `.mhs` pauses the live panels and recording for review; monitoring and context updates continue. Resume tracking to display new arrivals.

**Pause tracking** and the catalog's **Track** switches filter the live panels. They do not stop packet capture, Gate detection, decryption, or essential protocol-context updates. Hidden entity lifecycle messages, aliases, and RPC salts still establish the context needed by later messages. Hidden ordinary payloads are not fully decoded. As before, pausing UI tracking also pauses recording, and resuming tracking does not restart recording.

Start Magic Hound before the game establishes its connection to decode Gate. Already-open connections are still captured as raw TCP, but Gate decoding requires its handshake. **Connections…** lists current and previously observed TCP peers and UDP bindings. UDP peers are identified from captured datagrams and shown in the inspector.

For a broad research recording, choose **Setup → Discovery setup**, then **Record**. This enables the unknown TCP/UDP groups and Gate transport alongside decoded Gate messages. Double-click any row to inspect its payload and context. Unknown TCP rows are segments, which may contain partial messages or retransmissions; UDP rows preserve datagram boundaries, including empty datagrams. KCP/battle payloads are retained as unknown UDP; KCP reassembly and message decoding remain future work.

Recording retains original transport **payload bytes**, timestamps, endpoints, process identity, interface ID, and TCP sequence/acknowledgement numbers and flags. Gate ciphertext is stored separately from readable Gate frames. Both reference immutable connection-context snapshots; later-discovered Gate seeds and keys remain available through the connection's latest context, even when no more messages are recorded. See [storage details](docs/design/preliminary/MagicHound-Session-Storage.md). Raw transport groups follow the same Track/Record selections as other rows: deselecting **Gate → Transport** excludes subsequent raw Gate segments from recording. Early handshake packets may appear under TCP Unknowns before Gate is confirmed.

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
| [gate](src/main/java/org/magichound/gate) | Reassembles frames, resolves entities and directional RPC indexes, and interprets MessagePack arguments. |
| [input](src/main/java/org/magichound/input) | Supplies synthetic and external chunks, runs TShark, and reassembles TCP payloads. |
| [session](src/main/java/org/magichound/session) | Applies tracking and recording selections, retains live history, stores connection context and original frames in SQLite, and saves and opens bundles. |
| [ui](src/main/java/org/magichound/ui) | JavaFX catalog tree, dashboard panels, scrubber, inspector, and working session. |
| [Main](src/main/java/org/magichound/Main.java) | Desktop launcher and CLI commands. |

A maintainer refreshes the checked-in catalog with `.\gradlew.bat importCatalog` using Python 3 and the sibling message library. Supply `-Pcatalog=PATH` to read a different catalog file. The importer reads SQLite in read-only mode. Generated code and resources ship with the app, so a normal build needs only the Magic Hound checkout. [Importer](tools/import_catalog.py)

## Reclassifying older recordings

`reprocess SOURCE.mhs OUTPUT.mhs` replays the saved readable frames with the current catalog and decoder. It rebuilds cached labels and fills missing RPC salts from recorded entity initialization and salt announcements. Existing nonempty saved salts take precedence, since they may come from unrecorded traffic. It preserves frame and raw-transport bytes, sequence numbers, timestamps, connection IDs, recording identity, and control events. Raw transport rows are left intact; this command does not yet replay encrypted TCP or decode UDP. Legacy dashboard presets migrate to the unified Gate group. The output must be a new filename.

The 3 December live run exposed two missing salt paths: Python byte strings in MessagePack `set_send_rpc_salt` arguments, and the outgoing salt in `ClientAccount`/`ClientAvatar` initialization (default `"0"` when its `salt` field is absent). Both are now handled even when those messages are hidden. Older recordings with empty salt contexts can be recovered when they contain the relevant setup frames. Open the reclassified copy to see the rebuilt labels; merely opening an old file does not perform a full replay.

## Verification

Run `.\gradlew.bat test` on Windows. The tests exercise framing, selective recording, unknown and failed messages, saved context, reopening, and the real JavaFX dashboard. The dashboard test opens and closes a temporary window with an isolated working session. [Design and milestones](docs/design/preliminary/MagicHound-Progress.md)

After `installDist`, run `python tools/check_loopback.py --output build/loopback.mhs` for a live adapter check. It sends the synthetic exchange between two local sockets and checks the saved frame bytes, directions, and inventory RPC classification. This check requires Wireshark's TShark and the Npcap loopback adapter.

To check automatic discovery on Windows with Npcap, run the opt-in integration test:

```powershell
$env:JAVA_TOOL_OPTIONS = '-Dmagichound.integration=true'
.\gradlew.bat test --tests org.magichound.input.GameMonitorIntegrationTest
Remove-Item Env:JAVA_TOOL_OPTIONS
```

These checks use **Automatic** across the active adapters, with the test Java process as the selected executable. A separate multi-interface regression check verifies that all 12 datagrams in a burst reach the live feed. They exercise a synthetic protected exchange on an arbitrary TCP port, keys delivered over UDP 52000, an already-open unknown TCP connection, and unknown UDP datagrams, including an empty datagram. Close other listeners on that UDP port before running the check. It does not contact the game's service.
