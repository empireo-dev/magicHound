# Direct-link capture audit — 4 December 2026

Source: `Gate 2026-12-04T14-58-41.mhs`, SHA-256 `b5c382486700a52f0a2f0ebf8d4fe998ae8e0f85d4a196415a0549d92375ea55`. Original archive left unchanged. Analysis used the installed agent CLI, read-only inspection of the extracted original database, and the independent network-research `audit_direct_capture.py` / `validate_direct_key.py` implementations.

## MMO recovery

| Captured connection suffix | Original UDP datagrams | Assembled RPCs |
| --- | ---: | ---: |
| 118 | 164 | 44 |
| 167 | 150 | 35 |
| 203 | 70 | 20 |
| 212 | 267 | 72 |
| Total | 651 | 171 |

All 171 RPCs were already saved by the live capture. Offline replay adds no missing messages. All 171 original decoded MessagePack bodies match the independent decoder byte for byte, using the four saved direct keys. There are no pending reliable sequence gaps, unfinished fragment chains, incomplete application frames or failing FEC parity checks in the retained ranges. This establishes completeness of these recorded ranges, not traffic outside the recording.

The transport includes 40 MH control datagrams, 23 FEC groups (all parity verified, 46 simulated source-symbol-loss recoveries passed), 188 unique reliable DATA segments and 161 duplicate DATA segments, plus 249 ACK segments. These counts refer to different protocol layers and must not be summed as datagram or application-message totals. No unreliable `57` deliveries occurred.

The large raw count is therefore primarily evidence layering, not failed recovery: original UDP is retained even when it contributes to a successfully decoded message. `MMO::Transport` can be deselected using the existing Track controls without changing recording.

## Application classification

The direct RPCs contain 116 `send_to_space_directly`, 28 `send_to_space_scene_directly`, three `kcp_destroy` and 24 handshake requests/replies. 170 parents currently have catalog IDs. The remaining parent is sequence 4829, a fully decoded initial `request_seed` on connection 212. Its captured direct metadata predates purpose/key association; it retains a generic Unknown label despite the method being present in the catalog. This is a context/classification refresh issue, not a framing/decryption failure.

Saved child references contain 137 Known and 26 Ambiguous operations. The ambiguous operations are `receive_aoi_info` (20), `sync_space_info` (4), `on_enter_my_aoi` (1), and `on_leave_my_aoi` (1). Their names and argument boundaries are recovered; the classifier cannot select a unique active component receiver from the available evidence. Native AOI payload interpretation remains separate from wire recovery.

## Other UDP and misleading diagnostics

The recording also contains 425 UDP datagrams outside the four MMO links:

- 326 on port 6009: all are 17-byte prefix-plus-decimal-timestamp packets, including 151 byte-identical request/reply pairs. They fit the echo/probe-shaped family previously documented in [world movement research](../../network-research/world-movement-investigation.md). Exact subsystem attribution remains provisional.
- 99 on ports 4501, 4502 and 4511: a different small-message protocol, not decoded by the MH KCP implementation. Similar earlier traffic was provisionally associated with auxiliary voice/media flows; this recording does not establish that attribution.

The 6009 probes begin with `5c9812eb` or `dc9812eb`, both matching the decoder's weak low-seven-bit MH discriminator. They consequently produce spurious `Stopped: Truncated KCP header` statuses. These are false-positive protocol recognition on separate probe connections, not failed assembly of the four MMO streams. Their bytes are preserved. No code or recording was modified during this investigation.
