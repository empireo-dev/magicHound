# Agent session-reading CLI

Magic Hound exposes recording analysis without a GUI or direct SQLite access. Use the installed launcher after `gradlew.bat installDist`:

```powershell
$hound = '.\build\install\magic-hound\bin\magic-hound.bat'
$session = 'E:\Projects\HPMA\mhsessions\Gate 2026-12-03T07-09-56.mhs'
& $hound read --help
& $hound read $session summary
& $hound read $session connections
& $hound read $session messages --name update_item --details --limit 10
```

## Interpretation and evidence

Each command takes a consistent SQLite backup of a native `.mhs` into a private temporary database and removes it afterward. Older ZIP bundles are extracted into that private copy. The source file and GUI session remain unchanged, including when the GUI is recording into that file. Commands other than `stream` and `events` first replay saved Gate frames and raw MH KCP traffic through `SessionStore.reprocess` and the same decoders used by the GUI. This reconstructs missing salts from recorded context-bearing messages, retains saved entity/alias state, and refreshes cached labels before filters run. Inspection uses `CaptureSession.inspect`, also shared with the GUI. Typed arguments and payloads come directly from that decoder, alongside its existing display strings; the CLI never reparses GUI text.

Raw transport records remain separate evidence. `kind` is `gate` (readable Gate frame), `direct` (assembled direct RPC), `tcp` or `udp` (original transport payload). Their classification is `Unknown` until a protocol was identified at capture time, or `Transport` for recognized Gate's raw segments. A Gate operation without a library entry can still be `Unknown`. `Failed` denotes a readable frame that could not be decoded. Do not add raw-packet counts to Gate-frame counts as an application-message count.

This reader does not create new Gate frames by replaying encrypted raw TCP, or infer framing for unknown protocols. It does assemble and decode the validated MH KCP direct path. It exports the necessary original transport evidence for that investigation. Old Gate-only recordings cannot supply missing original wire bytes.

## Commands

All commands have the form `read SESSION.mhs COMMAND [options]`. `inspect` and `window` take a recorded sequence number after the command.

| Command | Result |
| --- | --- |
| `summary` | Counts by evidence kind/classification, retained bytes, time range, connection/context availability, and whole-recording event counts. |
| `connections` | Connection IDs, current endpoint/protocol context, key availability, per-kind/classification/direction counts, time ranges, and latest saved Gate-state summary. Endpoint context can be absent in legacy Gate-only recordings. |
| `messages` | A filtered page of record metadata; use `--details` for decoded fields. |
| `inspect SEQUENCE` | One full interpretation, protobuf fields, typed arguments/payload, and referenced context. |
| `window SEQUENCE` | The anchor and surrounding records, restricted to that connection by default. `--preceding N` and `--following N` default to 10 each. `--scope session` includes all connections. The anchor always appears; filters apply to neighbors. Order is recording sequence, including delayed delivery. |
| `stats` | Counts and byte totals grouped by `--group name|catalog|connection|direction|kind|classification|time`. Default is name, separated by evidence kind. Time buckets use `--bucket SECONDS` (default 60), aligned to the UTC epoch. |
| `context --connection ID` | Referenced Gate and transport context IDs plus the latest transport snapshot, including context learned after the last recorded packet. |
| `context --type gate|transport --id ID` | Retrieve one saved context snapshot by its numeric ID, scoped to this recording. |
| `events` | Recording, pause and selection events. `--since`, `--until`, `--after` and `--limit` are supported. Here `--after` is an **event ID**, not a message sequence. |
| `export --output NEW_FILE` | Filtered full decoded records. Defaults to NDJSON. The normal 100-record limit applies unless `--all` is supplied. |
| `stream --connection ID --direction in|out --output NEW_DIRECTORY` | Reconstruct the complete retained transport direction into files with a provenance/completeness manifest. No message filters or byte/time cuts are accepted. |

## Filtering and pagination

`summary`, `connections`, `messages`, `stats`, `export`, connection-context lookup and window neighbors accept these record filters:

- `--connection ID`, `--direction in|out` (also `s2c|c2s`).
- `--kind gate|direct|tcp|udp|transport`; `transport` includes TCP and UDP.
- `--classification known|unknown|failed|transport`.
- `--name TEXT`: case-insensitive substring of the currently classified label.
- `--catalog ID`: exact message-library ID; `--tag GROUP`: hierarchical selector, including unified `Gate`.
- `--since ISO_INSTANT` inclusive and `--until ISO_INSTANT` exclusive. Include an offset or `Z`.
- `--after SEQUENCE`: exclusive recording-sequence cursor.
- `--contains TEXT`: case-insensitive search over the structured detailed record. This decodes candidate payloads and costs more than metadata filtering.

Record pages use `--limit N` (default 100, maximum 10,000). Follow `page.next_after` with `--after`. NDJSON places the same cursor in its final `end` record. Filters and classifier fingerprints should remain the same between pages.

Connections and statistics are sorted by their group key and use `--after-key KEY`, with `page.next_after_key`. Their `matched_groups` counts all groups passing record filters. `window` is bounded by preceding/following counts instead of the page limit. `--all` is only available for export and cannot be combined with `--limit`.

```powershell
& $hound read $session messages --kind gate --classification unknown --limit 100
& $hound read $session messages --kind udp --since 2026-12-03T05:10:00Z --until 2026-12-03T05:11:00Z
& $hound read $session inspect 16 --raw hex
& $hound read $session window 16 --scope session --preceding 5 --following 5
& $hound read $session stats --group name --kind gate
& $hound read $session stats --group time --bucket 10
& $hound read $session export --kind gate --all --output gate-messages.ndjson
```

## JSON contract (schema version 1)

All machine-readable stdout, stderr and output files use UTF-8 regardless of the Windows console code page. Default output is JSON, except export defaults to NDJSON. `--format json|ndjson` overrides it. The JSON envelope contains `schema_version`, `command`, `recording_id`, `source`, catalog and decoder SHA-256 fingerprints, `interpretation`, `items`, and `page`. Interpretation is `current` after replay, or `retained` for events and stream export. Fingerprints identify the bundled catalog/schema and decoder classes; they are not the recording hash.

NDJSON has one object per line:

```json
{"type":"meta","data":{"schema_version":1,"command":"messages","recording_id":"..."}}
{"type":"item","data":{"sequence":16,"kind":"gate","name":"update_item"}}
{"type":"end","data":{"returned":1,"matched":1,"has_more":false,"next_after":null}}
```

The example omits additional fields for clarity. Require the final `end` record to consider a stream complete. Large exports should use NDJSON; JSON builds its result array in memory. The reader scans metadata and decodes individual frames, and replay finishes before output begins. Repeated invocations each replay a temporary copy; there is no persistent analysis cache yet.

Reconstructed Gate context IDs are resolved in the temporary replay; use the same catalog/decoder fingerprints when resolving them in subsequent commands. Message record IDs always refer to the original recording.

Message records contain stable `record_id` (`recording_id:sequence`), nanosecond-resolution timestamp, connection, direction, kind, classification, catalog ID, tag, name, summary, byte length, and context IDs. Packet metadata includes TCP sequence/acknowledgement/flags, interface and expected payload length. With `--details`, `decoded` adds operation/ordinal, resolved method, original selector, target, typed arguments/payload, protobuf fields and failure text. Raw transport inspection shows original datagrams separately from assembled direct messages and reports transport decoder status when recognized.

Typed JSON values preserve MessagePack distinctions:

| Value | JSON representation |
| --- | --- |
| Null, boolean, text, array | Native JSON values. |
| Integer within exact JavaScript range | JSON number. |
| Larger integer | `{"$type":"integer","decimal":"18446744073709551615"}`. |
| Finite floating point | JSON number. Nonfinite values use `{"$type":"float","value":"NaN"}` (or infinity). |
| Binary | `{"$type":"binary","base64":"..."}`. |
| Extension | `{"$type":"extension","tag":42,"base64":"..."}`; extension bytes are retained. |
| Map | `{"$type":"map","entries":[{"key":...,"value":...}]}` to preserve binary/non-text keys. |
| Missing argument binding | `{"$type":"absent"}`, distinct from transmitted null. |

Protobuf fields use field-name objects; bytes use the binary representation, enums use names, and unknown protobuf fields are retained as `$unknownFields` binary. Existing opaque argument payloads remain binary where the shared decoder intentionally does not unpack them.

Original frame/packet bytes are omitted unless `--raw hex|base64` is requested. Decoded binary fields remain available with details. Transport context exposes `gateKeyAvailable`; use `--keys` to include the actual stored Gate key. Gate RPC salts remain part of interpretation context.

`--output NEW_FILE` writes query results to a new file. Existing files/directories are refused, including the source recording. Errors are JSON on stderr (`type:error`, `code`, `message`) and return exit status 1. Success is 0. `read --help` is human-readable. An interrupted/failed file export may leave partial output; NDJSON consumers must check its final `end` record and process exit status.

## Transport reconstruction

```powershell
& $hound read $session stream --connection tcp-CAPTURE-42 --direction out --output outgoing-tcp
& $hound read $session stream --connection udp-CAPTURE-8 --direction in --output incoming-udp
```

Use actual connection IDs from `connections`. Each export directory contains `manifest.json`.

For UDP, each original datagram becomes `datagram-SEQUENCE.bin`, including zero-length datagrams. The manifest preserves sequence, timestamp, size, interface and context reference. No datagrams are combined or deduplicated.

For TCP, segments are ordered using their original 32-bit sequence numbers, including wrap-around. Matching retransmitted bytes are deduplicated. Each continuous captured range becomes `chunk-NNNN.bin`; gaps are listed explicitly, and missing bytes are **never** filled or silently concatenated. Conflicting overlaps are reported; the first segment in sequence order wins, with recording sequence breaking equal-start ties. The source recording still retains every original segment. The manifest links data ranges and control records to their recorded sequences and context IDs.

`complete` is true only when this direction includes SYN and FIN with no detectable gaps, conflicting overlaps or partial payloads. An otherwise continuous midstream capture is still marked incomplete. Resets, missing endpoints and recording selection can limit completeness. These are byte streams, not inferred application messages; stream offsets refer to the captured SYN origin or the earliest retained data when SYN is absent.

## MMO operations and context

The reader uses the same MMO expansions as the GUI. `messages --tag MMO` includes the MMO routing/lifecycle frames and raw transport records matched to advertised direct endpoints. `--name` and `--catalog` also search inner operations. A result still represents one original frame; `children` supplies compact child references (path, catalog ID, tag, name, classification), while `--details` adds the full tree at `decoded.children`. Nested records carry typed payloads/arguments, ambiguity candidates and decoder-unavailable notes. Counts and paging remain **frame counts**, not operation counts.

`inspect` and `--details` include `mmo_context` (after applying a readable frame; the captured snapshot for raw packets). The existing deduplicated protocol snapshot has an optional `mmo` object alongside Gate entities/aliases/salts. `context --type mmo --id ID` projects MMO state from a `gate_context_id`, **before** that frame. Old recordings reconstruct context chronologically; snapshots from new recordings take precedence because they can include unrecorded context messages. CLI queries never modify the source file; GUI opening can refresh derived metadata in the native file while preserving raw bytes.

```powershell
& $hound read $session messages --tag MMO --details
& $hound read $session messages --name op_enter_shop --details
& $hound read $session messages --catalog 5019 --details
& $hound read $session context --type mmo --id 12
```

Direct MH KCP decoding is shared with live capture. `--kind direct` selects assembled RPCs; `--kind udp` selects their original datagrams. Detailed output includes `direct_context` with source-record and KCP sequence provenance, transform flags, seed/binding/channel and correlated reply method, plus `direct_status` for missing keys/gaps/unsupported input. `connections` also includes transport decode status. MMO operations on Gate and direct links use the same child expansion/filtering. Replay adds derived records in the temporary working copy, preserving existing record IDs and archive bytes. See [direct-link decoding](Direct-Link.md) for scope, ordering and validation. Native AOI/beast codecs and active receiver registration remain separate limitations.

The dashboard folds verified Gate TCP segments and direct-link datagrams into assembled message rows; agent queries and exports still enumerate the stored evidence explicitly. `direct_context.evidence.records` lists original source record IDs, which remain available to `inspect` and `--kind udp` queries. `direct_context.foldedRecords` identifies inputs eligible for folding once they no longer participate in pending assembly. This presentation metadata does not delete or rewrite raw evidence. Gate verification replays raw TCP through the existing decoder and matches the already-stored readable frames; it adds no new Gate message rows. `--kind tcp` and exports retain every original segment, including those folded out of the GUI log.
