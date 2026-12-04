# Direct-link wire decoding

Magic Hound implements the validated MH KCP path from the [wire handoff](../../network-research/direct-link-wire.md). The transport code in `org.magichound.direct` is independent of MMO: connection epochs, directions, FEC, KCP queues, RC4, zlib, framing and RPC request/reply correlation are shared mechanics. MMO expansion is applied after an entity method resolves in the catalog. Battle or other direct purposes never inherit MMO handshake IDs merely because they use the same transport.

## Live and saved sessions

Monitor the selected executable and receive its `hpma-direct` key on localhost UDP 52000 as before. Capture must include the setup and sequence-zero seed exchange. Track controls the view; hidden traffic and paused live panels still advance transport state. Record saves all original datagrams and decoded application frames. A late key resumes bounded queued reliable deliveries without requiring another datagram.

Opening a saved session in the GUI, or reading it through the agent CLI, replays original UDP through the same assembler. Existing derived rows are recognized by connection, direction and application index and are not duplicated. The GUI updates derived metadata directly in the native session file; CLI queries use a private consistent copy. Both preserve original raw bytes. Previously captured sessions with their keys need no new recording.

```powershell
$hound = '.\build\install\magic-hound\bin\magic-hound.bat'
& $hound read 'SESSION.mhs' messages --kind direct --details --limit 20
& $hound read 'SESSION.mhs' messages --kind direct --name op_client_send_pos
& $hound read 'SESSION.mhs' connections --connection udp-CONNECTION
```

`kind: direct` denotes an assembled length-prefixed MessagePack RPC; `kind: udp` remains an original datagram. Counts include both evidence layers. Direct records expose `direct_context` (transform state, seed, purpose, channel, instance/avatar/server entity, correlated reply method and source record/KCP sequence references) and `direct_status`. The inspector has corresponding provenance/status stages. Keys remain in referenced transport context and are redacted from CLI output unless `--keys` is requested. Binary strings, extension 42 and other MessagePack extensions retain their typed representation.

Derived application records get their own sequence IDs. When replay adds them to an older session, IDs follow the original records, while timestamps retain the delivery completion time; sequence IDs are not a chronological merge of the two layers. Source references identify the raw evidence. Provenance for frames crossing transform/delivery boundaries may conservatively include a contributing delivery's neighboring frame bytes. Raw datagrams are never rewritten, removed or replaced by plaintext.

## Log presentation and raw evidence

The dashboard shows assembled direct messages in place of their recognized transport traffic, including acknowledgements, connection control, retransmissions and redundant FEC shards. During live assembly, incomplete inputs stay visible; their rows disappear when the message completes. This also applies when the assembled message is Unknown or Failed at the application-classification stage. Changing Track selections, reopening a recording, or rebuilding the history does not bring constituent datagrams back as duplicate log rows.

The message inspector's **Source datagrams** section shows the original inputs for that message. Its **Raw transport** button opens a packet browser for the connection's retained transport, including ACKs, control, retransmissions and FEC. Selecting a packet shows its original hex bytes, record ID, capture timestamp, direction, endpoints and packet metadata. The connection browser does not claim that every control packet caused the selected message. A source can be shared by several assembled messages. Saved recordings retain all original packet records and bytes, and the saved-record count includes both evidence layers. Without recording, inspector inputs use bounded live history; unavailable/expired sources are explicitly identified.

Folding requires validated transport parsing and an assembled RPC, not just an endpoint or the MMO tag. Unrelated unknown traffic, missing-key/gap inputs and incomplete frames remain visible. If a datagram also feeds an unfinished message, it stays visible until the pending assembly is consumed. Once the decoder has accounted for a complete range with no pending gaps, key waits, fragments or partial frames, its recognized transport packets leave the log and remain in the inspector’s connection packet browser. Unknown or failed datagrams never fold simply because earlier traffic on their connection decoded successfully. No additional user filter or selective recording control is introduced. Sessions are reprocessed when opened, so their saved views receive this correction automatically. Startup has no session open.

The agent CLI retains its explicit evidence views (`--kind direct`, `--kind udp`) and stable source record IDs; GUI folding does not remove records from CLI queries or exports.

## Processing and safeguards

- Recognition currently uses the capture-specific low-seven-bit MH discriminator (`5c` data / `5d` control), explicitly described as a heuristic in status. The application does not assume a stable connection ID in the MH tag.
- Phase-2 negotiation provides FEC codec, source/repair counts and size grade. Phase 4 is not read as FEC options. The decoder validates sizes, duplicate symbols and XOR parity, and can recover one missing source with XOR/one repair. OpenFEC source symbols can be joined when complete; OpenFEC repair is explicitly unsupported.
- FEC groups are scoped to each connection/direction and use bounded extended 16-bit group numbering. KCP bundles are consumed exactly, including command `56`'s header-only rule. Reliable DATA is ordered and deduplicated before cipher/inflater advancement; fragments must count down. Gaps wait, contradictory retained bytes stop decoding, and buffering is bounded. ACK/window/control traffic never enters RPC decoding.
- The initial `request_seed` and its matched response are clear. The outgoing `check_seed` begins a persistent zlib stream without RC4. Later outgoing bytes and the incoming check reply begin independent continuous RC4 streams; incoming zlib begins there too. Boundaries come from validated handshake RPCs and KCP deliveries, never fixed byte offsets.
- A direct key must match PID, endpoint, transport, the decoded server seed, instance and avatar. Ambiguous candidates wait or report a diagnostic. The decrypted bind additionally verifies server entity, avatar, instance and channel against the key. Gateway keys are never used. Binding success comes from the correlated reply, not the advertisement.
- The unreliable `57` branch uses its own resettable plain frame reader and bypasses the reliable transforms. This branch has synthetic coverage, not captured gameplay validation.
- Missing keys, sequence gaps, malformed input and unsupported variants retain original traffic and expose a status reason. Encrypted deliveries wait within a 16 MiB per-direction buffer; exceeding it stops that decoder rather than guessing or silently dropping stream bytes. Frames/inflated deliveries are limited to 16 MiB. This is a monitor guard, not a claimed native receive limit.

The validated scope is reliable MH KCP with XOR FEC and RC4/zlib. Direct TCP boundary handling, legacy KCP, OpenFEC repair and optional Zstd still require separate implementation/evidence. Native AOI collectors, compressed beast payloads and active component receiver selection remain separate application research tasks. Their opaque or ambiguous children remain inspectable beneath recognized parents. A new capture connection gets fresh transport state; arbitrary midstream capture cannot initialize a continuous cipher/inflater.

## Validation

The key-bearing `Gate 2026-12-03T22-10-12.mhs` yields **134 direct RPCs (128 encrypted)** from 521 original UDP records on two links: 84 `send_to_space_directly` and 37 `send_to_space_scene_directly` calls, plus setup and destruction. Every plaintext body matches the independent research decoder byte for byte. Tests also cover XOR repair/parity, ACK alignment, gaps/retransmissions/fragments, frame guards, RC4 continuity, late keys, purpose isolation, hidden/paused recording and idempotent replay. Private capture acceptance tests are skipped when that local evidence is absent; synthetic protocol tests do not need it.
