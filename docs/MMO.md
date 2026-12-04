# MMO Space in Magic Hound

The implementation follows [MMO Scene](../../nxdocs/network/mmo-scene.md), [Direct links](../../nxdocs/network/direct-link.md), and the [message-library MMO contract](../../message-library/MMO.md).

## Classification

`tools/import_catalog.py` imports Gate and MMO types, Gate name registries, scoped purpose dispatch, the MMO dispatch/step tables, argument bindings and container expansions. The packaged catalog contains 5,647 types, including 672 MMO types (42 retagged existing IDs and 630 additions). Gate opcode numbering and directional salt resolution remain unchanged.

`GateDecoder` resolves the outer RPC, applies shared-call purpose dispatch (SPACE = 2 for `to_bind_kcp_result`), then passes normalized arguments to `MmoDecoder`. Each incoming operation in a routing batch is handled separately. Outgoing operations and nested item/extra/space manager commands follow the library's `message_expansion` entries. Invalid and unknown siblings retain their own payload and status without failing the whole batch. Keyword-supplied receiver parameters are mapped when their positional argument is absent.

Without an observed active component/rpc_map registration, a unique catalog receiver is reported with that qualification. Multiple receiver candidates remain Ambiguous; their IDs and operation payload are retained. The tool does not choose a base receiver over a possible subclass override.

An application recording row is one Gate frame or one assembled direct RPC frame; original direct datagrams remain separate evidence records, accessible from **Source datagrams** in the message inspector. The dashboard folds linked constituent datagrams into assembled message rows; unassembled traffic remains visible. Child metadata makes its inner operations searchable and selectable in both the GUI and CLI. Selecting one inner operation displays the containing frame. While recording, every frame is saved once regardless of the selection, including all sibling operations. This preserves the original evidence and avoids claiming synthetic byte boundaries. Group and CLI frame counts therefore differ from operation counts. The inspector exposes the full tree, including unsupported AOI/beast decoder boundaries.

## Context

The immutable protocol snapshot has an independent `mmo` object for `_bc_space`. It contains:

- Source Gate connection and scene `area_oid`, `area_type`, `area_line`.
- Explicit `useGateConnection` and evidence from `sync_space_info.use_gate_conn`. Missing context means unknown. Only after a valid matching `sync_space_info` does the documented missing-field default mean false/direct.
- Advertised server entity ID, IP, regular/FEC ports, token, link type, instance type/ID, and TCP selection from `to_bind_space`. Historical `battle_id`/`battle_uid` argument names become instance metadata, distinct from the server entity ID.
- Bind request/failure evidence and a map of captured connection IDs whose transport and endpoint match the advertisement. A new bind clears previous endpoint observations. No automatic Gate fallback is inferred from failure.

A new scene identity clears the route until configuration arrives. Avatar lifecycle resets the MMO state. Foreign-area sync operations cannot change the current route. Other direct-link purposes do not update `_bc_space`.

The panel separates the gameplay route, advertised endpoint, endpoint observations, and bind state. Metadata from a request does not prove native connection establishment, successful `bind_entity`, FEC negotiation, or the actual Pharos-selected endpoint. An address match is retained as a candidate, not a cryptographic or application-level identification. Gate's session key is never used as a direct-link key.

Context processing continues with UI tracking disabled or the MMO/Gate catalog groups hidden. Snapshots include this hidden state on subsequent retained readable frames and raw packets. The deduplicated `gate_context` table now stores the optional MMO object alongside the original Gate context; existing context IDs continue to reference complete snapshots. The `message.children` cache is reconstructible. Old recordings rebuild MMO context chronologically; new snapshots override replay guesses because they can include omitted context traffic. The GUI updates derived context in the native session file; CLI queries use a private copy. Original raw BLOBs remain unchanged.

## Remaining protocol boundaries

The shared [direct-link decoder](Direct-Link.md) implements the validated MH KCP + XOR FEC + RC4/zlib path. `DirectRpc` normalizes bound-entity arguments and invokes the same `MmoDecoder` expansions as Gate. Replies use per-connection, per-direction pending request IDs. The inspector exposes the direct binding/channel/seed and source datagram provenance independently of MMO scene context. Successful correlated binding replies and readable direct `sync_space_info` can update MMO Context, including equivalent instance identities encoded as text, bytes or extension 42. Direct TCP, legacy KCP, OpenFEC repair and optional Zstd remain unsupported/unvalidated variants.

Native AOI collectors and compressed protoencoder beast records also retain their opaque values. Their unavailable decoder is reported beneath a classified parent when that parent resolves. Active scene-component resolution remains an open research input. Alternative routes still require observed endpoint/key evidence; unrelated direct purposes cannot overwrite the current space binding.

## Validation sample

Reading `Gate 2026-12-03T07-09-56.mhs` with the updated classifier yielded 56 MMO Gate frames and 631 raw UDP datagrams matching advertised space endpoints. The Gate frames contain two `op_enter_shop` operations. Five space binds are present. This recording does not expose a readable `sync_space_info`, so configured routing correctly remains unknown even though direct endpoint traffic is observed. This morning recording lacks the direct keys, so only its readable handshake can be decoded. The later key-bearing 22:10 recording yields 134 complete direct RPCs (128 encrypted), byte-identical to the research decoder.

Automated tests cover hidden context, matched versus unrelated endpoints, route changes and area mismatch, scoped bind failures, batched unknown/ambiguous/malformed operations, kwargs, nested manager commands, unavailable codecs, inner-type selection, legacy replay, raw byte preservation, GUI group/panel rendering, CLI filters, and read-only source preservation.
