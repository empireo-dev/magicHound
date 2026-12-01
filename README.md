# Magic Hound

Magic Hound is a Windows desktop and command-line research tool for Harry Potter: Magic Awakened. Both interfaces read Gate application frames, classify them with the imported message library, and record sessions for later inspection.

## Run the dashboard

Use a 64-bit JDK 21. From the project directory, run:

```powershell
.\gradlew.bat run
```

The Gradle Wrapper fetches the build tools and dependencies on the first build. NetBeans can open this directory as a Gradle project. In Eclipse, use **Import → Gradle → Existing Gradle Project**.

1. Click **Record**, name the run, and click **Synthetic run**. The built-in example produces 19 messages in both directions, including an account login, avatar creation, inventory update, space RPC, and two deliberately unknown messages.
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
& $hound gui sample.mhs
```

To generate a distributable ZIP, run `.\gradlew.bat distZip`. The Windows launcher and runtime libraries are under `build/distributions` in that ZIP. The launcher uses the installed JDK.

## Input

The decoder takes an ordered stream of **readable Gate bytes** for each connection and direction. The GUI and CLI can capture TCP on a selected adapter, read a packet capture, or accept chunks from a diagnostic producer. The first two options use TShark, with Npcap required for live capture on Windows. The sample and the chunk input work with Java alone. Decoding protected traffic from the live HPMA client still requires a source of readable Gate bytes.

### TCP or packet capture

In the dashboard, start recording and choose **Input → Capture readable TCP…**. Select the adapter and enter the server's TCP port before the client connects. For a saved PCAP or PCAPNG, use **Open readable TCP capture…** and the same server port. The port identifies direction. TCP segments are reordered and duplicate bytes discarded independently for each stream and direction. A missing beginning, unresolved gap, or truncated payload is reported.

```powershell
& $hound interfaces
# Use the adapter number from the list and the port of your readable Gate source.
& $hound sniff walk.mhs $adapter $port 60
& $hound pcap review.mhs traffic.pcapng $port
```

### File or standard input

Each UTF-8 JSON line contains a connection identifier, `C2S` or `S2C`, an ISO-8601 timestamp, and a Base64 byte chunk. Use a distinct connection ID for each connection. A frame may cross chunks and a chunk may contain multiple frames. A frame receives the timestamp of the chunk that completes it. For example, this line carries one empty outbound seed request.

```json
{"connection":"demo-1","direction":"C2S","time":"2026-11-30T12:00:00Z","bytes":"AgAAAAAA"}
```

```powershell
& $hound sample | & $hound capture piped.mhs
& $hound capture captured.mhs path\to\readable.ndjson
```

The CLI prints rows as frames arrive and finalizes the bundle at EOF. If the producer ends mid-frame, the CLI reports the error and preserves complete recorded frames. For a dashboard run with an external producer, pipe its output to `magic-hound.bat gui`, start recording, then choose **Input → Read standard input**.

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

## Verification

Run `.\gradlew.bat test` on Windows. The tests exercise framing, selective recording, unknown and failed messages, saved context, reopening, and the real JavaFX dashboard. The dashboard test opens and closes a temporary window with an isolated working session. [Design and milestones](docs/design/preliminary/MagicHound-Progress.md)

After `installDist`, run `python tools/check_loopback.py --output build/loopback.mhs` for a live adapter check. It sends the synthetic exchange between two local sockets and checks the saved frame bytes, directions, and inventory RPC classification. This check requires Wireshark's TShark and the Npcap loopback adapter.
