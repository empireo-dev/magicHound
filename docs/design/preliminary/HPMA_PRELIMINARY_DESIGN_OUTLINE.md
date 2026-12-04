# HPMA Network Tools — preliminary design outline

> Historical research/design note. Current recording behavior is defined in [Capture sessions](MagicHound-Capture-Sessions.md): record all traffic into an explicitly selected, continuously saved SQLite `.mhs`, with group eyes controlling display only. Startup has no session open. Earlier ZIP export and hidden working-database proposals below are historical.

This outline preserves the handoff as a starting reference. Its design choices, proposed formats, and sequencing are open for review. The proposed documentation tree at the end is historical. We will agree on the scope of the master document first, then create and link focused how-it-works documents as decisions are made.

**Date:** 26 November 2026  
**Purpose:** Transfer the architecture discussion from the original ChatGPT chat into a new Work conversation with persistent project files.  
**Status:** Early design; no implementation has been agreed to be complete. This handoff is the current design baseline, not a specification of every API or file format.

## Instructions for the new Work conversation

Read this handoff as project context. The goal is to collaboratively develop and maintain technical design documentation in Markdown, then implement the tools. First establish the persistent documentation tree (see the last section). Do not immediately start implementing the entire system or treat suggested class names, database layouts and schema syntax as finalized contracts. Work through the design with the project owner, one subsystem at a time.

Keep a single current, readable document per subject. Update existing documents when decisions change; do not generate a succession of largely duplicative AI research reports. Separate observed facts, design decisions, proposals, hypotheses and open questions. Preserve original third-party research in a reference directory rather than copying all of it into the main documentation. Maintain source references where useful, and explicitly note what has not been independently verified. Do not execute recovered game scripts when extracting schema metadata.

## 1. Project background and objective

The wider HPMA (Harry Potter: Magic Awakened) restoration project aims to preserve the online game and its player characters ahead of the anticipated server shutdown, with a future replacement server. Separate work is recovering the game's Python 2.7 scripts from obfuscated bytecode. This subproject concerns network communication and character preservation.

We want two related applications, built around one shared Java network interpretation core:

| Application | Audience | Platform | Purpose |
|---|---|---|---|
| General network scraper / analyzer | Restoration developers and researchers | Windows PC | Continuously observe game communication, classify and selectively record it, and inspect live or saved messages. |
| Character scraper / extractor | Players | Windows and Android | Guide a player through collecting their character data and export one portable ZIP archive to keep for future server import. |

Both applications have GUIs. Java is the preferred language for the runtime tools because performance should be adequate, it is portable, and it permits substantial code sharing with Android. iOS is out of initial scope: no Apple test device and expected deployment/capture restrictions. JavaFX for desktop, native Android UI and Gradle multi-module organization have been suggested, but are not finalized technology choices.

The general scraper is an ongoing research tool. The character extractor is intended to be a simple, typically one-time user workflow. Neither should require a complete understanding of every message before it becomes useful. Schema coverage will grow over time.

Operate on authorized game traffic and player data; minimize game-side intrusion. The design is observational, not a system for modifying or generating gameplay requests.

## 2. Current protocol knowledge

The supplied handoff reports describe a successful offline decode of one real PC Gate session captured on 19 November 2026. This is considerably stronger than a preliminary hypothesis, but it is not proof of a general-purpose live decoder or of Android compatibility. The lower historical portions of the consolidated report contain superseded negative decryption findings; prefer its current summary and the focused successful-decode report.

### Gate (initial implementation target)

- The observed Gate connection uses TCP and a custom protocol, not an ordinary TLS-based application channel. Port 4000 was observed; it is not a permanent configuration assumption.
- Recovered framing consists of a four-byte little-endian body length, a two-byte little-endian service method ordinal, and a Protobuf payload. The body length includes the ordinal, not the length prefix.
- The inspected client configuration uses RSA-OAEP to wrap session key material, and ARC4/RC4 for subsequent session communication. The two directions have independent cipher state. Session key negotiation includes client-generated randomness; a passive packet capture alone has not been demonstrated sufficient for arbitrary sessions.
- The successful reference decode established that each direction has a plaintext handshake prefix, then an encrypted uncompressed initial frame, then a continuous zlib stream. The previous decoder's compression-boundary assumption was the demonstrated blocker. Do not assume each network packet or application frame is independently compressed.
- The Gate envelope is Protobuf; entity RPC argument values inside it use MessagePack. Custom extensions include ObjectId (42), datetime (43) and binary (44). Preserve unknown extensions, binary/text distinctions, non-string map keys and argument ordering.
- Outer Gate service ordinals and inner entity RPC indexes are different identifiers. The latter depend on method names and directional salt; the salt's established purpose is RPC indexing, not per-message cipher reseeding in the reference session. Resolve the method in its actual entity and session context. See recovered schemas and the research reports for the precise wire contract rather than relying on this summary alone.
- Entity creation/destruction and routing are part of the protocol. The observed session creates a ClientAccount and later ClientAvatar. Some messages update fields generically or send specialized callbacks.
- The reference capture was reported to contain 688 post-handshake Gate frames (279 outgoing, 409 incoming), including 682 entity RPC messages (278 outgoing, 404 incoming). All 682 names were resolved and their MessagePack arguments validated, covering 271 distinct direction/name pairs. This is coverage of the reference session, not of the entire game.
- The initial captured avatar hydration dictionary contained 320 fields; startup and later callbacks supply additional character data.

### Other connections (future research)

Gate binding messages advertise separate World/space and Battle endpoints. The reference capture excluded those actual flows, so their traffic cannot be decoded from the Gate recording. TCP and KCP/FEC implementations have been identified in client artifacts, but their use and wire format on these routes are not established by the uploaded reports. Other SDK/CDN/service connections may also exist. Do not generalize Gate encryption, framing or session state to these connections, or hardcode observed addresses/ports.

### Feasibility blockers

The successful decoder used associated session-state evidence and was deliberately bound to the saved reference session. A reliable authorized source of readable application traffic for new sessions remains unresolved. A minimal game-side integration providing necessary session context has been discussed as a preference over moving the entire scraper into the game, but no implementation or acquisition method has been selected. Npcap on Windows and Android VpnService are candidate capture mechanisms, not proven end-to-end solutions; capturing packets is different from obtaining readable application messages. Android needs an early feasibility investigation, particularly for ordinary unmodified devices. Session secrets should be treated as ephemeral, never included in portable recordings or logs, and not retained unnecessarily.

## 3. Shared core — independent concrete protocol processors

The core is platform-independent and shared by both applications. It observes captured data and emits decoded/identified messages plus diagnostic and lifecycle information. OS-specific capture, UI, permanent recording policy and character-specific extraction logic are outside the protocol core.

**Important correction to earlier architecture proposals:** Do not introduce a universal abstract protocol processor, generic interchangeable pipeline stages, or a required common processing sequence. Each connection/protocol flow gets its own concrete processor and supporting infrastructure. The code for Gate should read like the Gate protocol itself, without navigating unnecessary abstraction layers. World and Battle can have different internals and lifecycle models. Extract shared infrastructure only when actual commonality is demonstrated.

Conceptual arrangement:

```text
Windows capture / Android capture / offline input
                      |
       flow identification / session association
                      |
        +-------------+-------------+
        |             |             |
   GateProcessor   World (...)   Battle (...)
        |             |             |
        +-------------+-------------+
                      |
         common message/event vocabulary
                      |
          +-----------+-----------+
          |                       |
    General scraper        Character extractor
```

Possible shared utilities include binary readers, TCP/UDP handling, serialization and compression libraries, schema access, typed value representation, diagnostics and common event/message output. Protocol-specific framing, state machines, entity handling and other details belong with their own processor. A minimal routing/input boundary can be introduced if actually needed; it does not imply a universal processor base class.

Conceptually distinguish a transport flow (physical connection), a logical game connection, and a broader game session. Reconnects and negotiated secondary routes may complicate their relationships. Keep per-connection and per-direction state where needed; do not confuse transport packet boundaries with application messages. Unknown connections and unrecognized data are valid research outcomes, not necessarily errors.

Gate is the only protocol to implement first. Keep its behavior concrete and testable; do not pre-design World/Battle processors in detail.

A simple single processing worker with ordered input was suggested as a starting point. Preserve per-stream ordering, report capture loss and queue overflow, and profile before introducing concurrency. Capture, storage and GUI responsiveness can be decoupled with bounded queues. No external message broker is needed.

## 4. Schema system and dynamic interpretation

A schema bank is a central requirement. Game data definitions should be external to the runtime application. A user/developer should be able to drop new schema files or a schema archive into a known location, then restart the application and have the complete definitions loaded. Directory and ZIP inputs were proposed; exact packaging and merging rules are still to be designed.

Schemas describe data, not arbitrary executable processing logic. Protocol-specific algorithms and state machines remain code. The schema system must tolerate partial definitions and unknown types while retaining the original values.

Distinguish the following kinds of information:

- Wire protocol definitions: Protobuf descriptors, envelopes, service ordinals, message structures.
- RPC declarations: name, direction, entity/class target, argument order, names and types, where known.
- Type definitions: primitives, custom extensions, enumerations, nested collections and records, polymorphic variants.
- Game class definitions: qualified names, inheritance, method origins, fields, defaults, composition, observed read/write relationships.
- Hydration mappings: relationships between serialized keys and resulting object attributes, conversions and factory construction. These are not necessarily identity mappings.
- Research/application annotations: categories, display labels, summary templates, character extraction checklist, persistence/relevance hints, confidence and provenance.

Keep automated extraction results separate from manually researched annotations and corrections. Regenerating metadata must not overwrite manual findings. An immutable loaded registry with multi-pass reference resolution, validation, stable identifiers and deterministic conflict rules was proposed. Use independent versions for schema file format, catalogue release and game build. Save schema identity with recordings; embedding the applicable schema snapshot in portable character archives is desirable.

Do not generate hundreds of compiled Java classes corresponding to recovered Python classes. Use a dynamic, lossless typed value model (null, booleans, numbers, strings, bytes, arrays, maps, custom extensions, optional schema-aware objects). This must preserve the difference between absent and null/empty values, original argument ordering, and unsupported data. Exact wire bytes remain the authority even if the value model cannot express something.

Recognition can progress from raw/unknown to structurally decoded to named RPC to fully or partially semantically annotated message. MessagePack payloads can often be structurally inspected before the method or its field meanings are understood.

## 5. Automated schema extraction — separate developer tool

The game relies heavily on multiple inheritance, mixins, metaclasses, generic methods and factories. Constructor assignments alone cannot establish a useful logical schema. We want to automate extraction from recovered game definitions wherever possible, not manually map thousands of fields.

The handoff provides an excellent example: the overlay ClientAvatar constructor initializes 513 distinct attributes through 515 assignments. The captured initializer has 320 input keys, which are a different set. The overlay class has 125 direct bases and 130 MRO entries (not merely about 20); GameObjectMeta copies eligible mixin methods into ClientAvatar's dictionary. Fifteen fields contain composed helper/proxy objects with 112 catalogued internal field paths. The previous research associated 300 attributes primarily with a parent, 19 with shared parent users, 137 with central avatar behavior, 39 with additional external/dynamic consumers, and left 18 unresolved. These are responsibility associations, not proof of persistence or exclusive storage ownership.

### Preserve separate views

- Physical class view: actual flat instance attributes and composed objects, with their defining/initializing class and real inheritance.
- Logical class view: feature-based organization using method responsibility, mixin association, known writers and readers. A field logically grouped under CardMember remains a ClientAvatar attribute; do not invent a nested CardMember object.
- Wire view: actual transmitted structure and field names, which can differ from the physical object because of hydration, conversion, defaults and factories.

The record inspector and exports may offer more than one view. Never silently replace the true structure with an inferred organizational model.

### Proposed extractor

Implement as a separate offline development utility, probably in Python (not a runtime dependency of the Java app). Analyze recovered source and/or validated bytecode as data, without running recovered modules, constructors, metaclasses, scripts or hotfixes. The language and detailed implementation are proposals, not a final choice.

Incremental analysis passes could include module/import discovery; class declarations and C3 MRO; known metaclass method-copying/registration patterns; constructor assignments/defaults; method definitions and RPC decorators; field reads/writes/mutations including explicit global-avatar consumers; data flow from RPC and hydration input to fields; factory registrations/discriminators and candidate constructed classes; nested object/type inference. Use original bytecode or verification receipts to corroborate important findings where decompiled source is imperfect.

Represent shared, weak and unresolved associations explicitly. A direct writer is stronger evidence than a reader or same-name match, but does not establish exclusive ownership. Preserve source location, game version/overlay, evidence kind and confidence. A default empty dictionary does not prove its runtime element types. An unobserved field is not necessarily unused. Do not infer persistence simply because a field exists.

Factory-based structures may need variant/discriminator schemas. Extract static registrations and simple constructor/hydration mappings when possible; leave unsupported dynamic cases unresolved rather than guessing. Compare observed message shapes from recordings with extracted declarations to enrich nested type information, keeping observations separate from verified static facts. An automated extraction/merge/validation build can then produce the runtime schema archive. This schema bank should become a reusable reference for the restoration server too.

## 6. General network scraper — monitoring and recording

The primary item in the GUI is a complete semantic game message, not a network packet or stream fragment. A message can be inspected at earlier layers when necessary. A single main window contains:

1. A vertical message-type hierarchy/sidebar.
2. A workspace containing independent scrolling log panels for tracked groups.
3. A persistent, resizable and collapsible record inspector panel with dynamic content. Selecting a log entry updates this panel; do not open separate inspector windows. Pinning a selection is a useful optional feature.

### Hierarchy and policy

Top-level groups correspond to communication systems (Gate, World, Battle, etc.). Within those systems are research/feature groups such as Character, Collections, Other Players, Movement, Social, Activities, Telemetry, and individual message types. This is an application categorization, independent of actual game inheritance. Exact groups are still to be decided. Known but uncategorized and unidentified traffic must remain accessible, including a dedicated unrecognized-data panel.

Every group and message type has two controls, **Track** and **Record**. Their effective behavior is:

| Track | Record | Meaning |
|---|---|---|
| Off | Off | Discard application output once its type is determined. |
| On | Off | Display in live UI; do not persist message payload to disk. |
| On | On | Display and record. |
| Off | On | Not a valid mode; recording implies tracking. |

A proposed interaction rule is that turning Track off turns Record off, and turning Record on turns Track on. Group controls apply to descendants and indicate mixed states. Persist presets and let newly added message types inherit group defaults; exact inheritance and override behavior needs specification.

Disabling tracking cannot interrupt Gate's stateful processing. Maintain transport, channel, framing, RPC resolution and necessary entity/connection context regardless of policy. Only discard the message after sufficient processing to classify it. Full expensive semantic interpretation may be deferred or skipped for discarded messages where safe. Mandatory internal control information is distinct from application output.

Each tracked group has its own scrolling log of compact semantic labels, e.g. `Spell book`, `Character profile`, or `Player position — nickname` (examples, not recovered wire definitions). The panel has a recording toggle synchronized with the tree. Avoid dumping full payloads into log rows. Independent scroll/autoscroll, bounded live history, message selection, clearing the visible list without deleting recordings, and virtualized lists have been suggested. Panel layout, handling overlapping tracked groups and mixed child recording states remain to be specified.

Presentation rules should be loaded from schemas: stable message identity, category, title and optional simple summary template with field references and entity labels. Fall back to the RPC name and then to a protocol identifier. No arbitrary executable template scripts.

The inspector should support structured decoded values, class-aware/logical view, Protobuf envelope, readable raw frame/hex, relevant schema and record metadata as appropriate. Exports can produce ordinary JSON, class-oriented JSON, a lossless typed format, Protobuf or raw frame bytes on demand. JSON is an export/presentation format, not the canonical recording. Select a live unrecorded item from the in-memory history without creating an implicit disk recording; consider retaining the selected object in memory until deselection.

### Saved recordings

The same application must reopen saved sessions and display them in the same log panels/inspector. Offline tree controls become display filters, not capture policy; recording controls are disabled or replaced with offline-appropriate controls. Large sessions must be browsable with lazy loading, indexed queries and scrolling without loading every payload into memory. A global chronological view and search are useful additions, not necessary for the first UI prototype.

## 7. Recording format — original readable frames are authoritative

**Latest decision supersedes the earlier suggestion to permanently store each decoded layer or a directory of JSON snapshots.** Preserve the original readable application frames (after channel transformations, with original framing and payload intact) and the context needed to interpret them. Generate Protobuf views, MessagePack decomposition, typed values, class-oriented representations and JSON on demand using the shared interpretation machinery and available schemas. Derived data may be cached, but is not authoritative.

SQLite is the current preferred candidate for shared recording storage, because indexed random access, BLOB storage, transaction safety and lazy browsing are useful. The exact file format/SQL schema is not finalized. The general scraper and the character extractor should reuse the same frame store where practical. A portable format version and documented import/export contract are needed.

A proposed design separates lightweight indexed record metadata from frame payloads. Record metadata might contain sequence ID, timestamp, connection, direction, context reference, protocol/message type, category and presentation summary. The latter derived fields should be regenerable when the schema changes. Preserve immutable original frame bytes and distinguish original interpretation from a later reclassification. Do not store a reserialized Protobuf message in place of original wire bytes.

### Interpretation context and random access

A frame is not always self-describing. Gate message interpretation can require negotiated method-index context, entity creation/destruction, routing and related state. Selective recording may omit earlier application messages. Preserve sufficient non-secret protocol context independently of Track/Record filters, so recorded frames can still be interpreted after reopening. The format must explicitly account for context dependencies, not assume all prior messages are present.

The desirable goal is to jump directly to a late record without replaying an entire session. Context snapshots/checkpoints or indexed context records are possible approaches; how to make this compact, correct and usable with revised schemas is open. Track context changes even when application output is disabled. Record build/schema identity, connection metadata, original sequence/timing and necessary contextual references. Avoid retaining session credentials.

### Timeline and gaps

Store an initial tracking/recording policy snapshot and changes over time, with ordering and timestamps. Even while no payloads are recorded, store lightweight policy metadata so saved logs can show gaps accurately. Distinguish intentional recording-off (live only), tracking-off (discarded), actual capture loss, and decoding errors or incomplete data. The absence of recorded rows is not proof of no traffic. Messages and policy changes should have a reliable shared ordering; the detailed event representation is open.

For unknown RPCs, preserve the readable original frame when recording is enabled, even if the semantic schema is missing. If the framing/transport is not yet understood, the application cannot promise frame-level preservation; a separately scoped raw research capture format may eventually be necessary for those protocols. This is not part of the first Gate-only recording design.

### Privacy and reliability

Only authorized, relevant data should be retained. Raw application frames may contain private credentials, chats, other players' data or sensitive fields. Do not claim that deleting session secrets makes a recording safe to distribute. Keep recordings local/private by default. For player archives, exclude secrets and unrelated private data; if a necessary frame requires redaction, clearly mark the resulting buffer as modified, not an exact original. Define how such cases affect reconstruction and completeness. Protect parsers against malformed/untrusted input and bound memory use; treat archived data and schema definitions as data, not executable game code.

## 8. Character extractor and portable character archive

The player-facing interface is intentionally simple: run the application, log into the game, follow a checklist, get one ZIP file and keep it for the future server. No knowledge of RPCs, schemas, packets or logs is required.

Each checklist item has a friendly name, short instruction such as `Open your spell book` or `Open the mirror`, and an automatically updated check mark when the required evidence is captured. Some categories may complete during login. Do not force an arbitrary order unless a real dependency exists. Categories and instructions should be schema-driven so that new research can add extraction requirements without changing UI code.

Illustrative checklist categories: profile, appearance, spell book/cards, decks, echoes, wardrobe, inventory, personal space, magical creatures and achievements. Actual categories, menu instructions, necessary message sets and completeness rules are to be researched rather than assumed from these examples.

Completion should mean all currently known requirements for a category have been met, not just that any related callback arrived. A callback with a valid empty collection is different from a missing callback. Internal states such as pending, partial, captured, invalid and not applicable were proposed. Permit partial export with explicit missing-data metadata rather than losing the entire preservation opportunity.

The application selects player-relevant frames, preserves their original sequence and context, and keeps evidence for repeated snapshots and incremental updates rather than replacing history with only the latest interpreted value. A character accumulator and completeness validator may operate during capture, but the accumulated representation is a derived view. The portable archive must permit future reconstruction with improved interpretation. The selector itself is a research risk: if relevant unknown messages are discarded, they cannot be recovered later. Define a conservative, privacy-aware selection policy and completeness limitations before distribution.

### Proposed archive layout

```text
character.hpma.zip
├── manifest.json          # archive format, game/client, app and schema versions
├── completeness.json      # captured/missing categories and validation caveats
├── character.sqlite       # original selected readable frames and decoding context
├── schemas.zip            # relevant schema snapshot, if included
└── checksums.sha256       # integrity verification
```

This is a proposed layout, not an established file specification. Do not maintain separate permanent copies of frame, Protobuf decomposition and every derived JSON file. The original readable frame store plus necessary context is the durable evidence; the schema machinery reconstructs later layers. A user should be able to export a particular representation if needed.

An incremental local working database and atomic finalized ZIP export were suggested so a crash or interrupted mobile session does not necessarily destroy previously collected evidence. Define safe recovery, cancellation, storage limits and temporary-file cleanup. The future server should import a single archive, validate it and reconstruct supported character state using current or compatible schemas; it should not blindly trust imported data or execute archived code. The actual server import contract and rules for converting character state remain future work.

## 9. Suggested code organization

The following is a starting point, not a finalized package/API specification. Use a small number of Gradle modules initially and packages for internal responsibilities; avoid overengineering a universal abstraction framework.

```text
hpma-network-tools/
├── core/
│   ├── capture/                 # input data abstractions
│   ├── connection/              # association/routing as required
│   ├── session/
│   ├── protocol/
│   │   └── gate/                # concrete processor and its supporting classes
│   ├── transport/               # shared utilities as needed
│   ├── codec/                   # Protobuf, MessagePack, compression, etc.
│   ├── schema/                  # loading, registry, model
│   ├── value/                   # dynamic lossless values
│   ├── message/
│   ├── event/
│   └── diagnostic/
├── capture-windows/
├── capture-android/
├── capture-replay/
├── recording/                   # common frame store, index, context, timeline
├── character-extraction/        # selector, checklist, validation, ZIP export
├── scraper-desktop/             # policy, category, presentation, monitoring, UI
├── extractor-desktop/
├── extractor-android/
├── schema-tools/                # separate offline extraction/merge/validation
├── schemas/                     # generated, observed, manual, wire definitions
├── test-fixtures/
└── docs/
```

Gate owns its specific entity registry, framing, interpretation and state logic. Future World/Battle packages are added when their protocols are understood, rather than filling them with speculative classes. The UI consumes common message/record representations; a live record can refer to memory while an offline record refers to a lazy-loaded stored BLOB.

## 10. Work sequencing and open design tasks

The user has explicitly chosen Gate first, then more complicated communication systems. Do not start with World/Battle or try to finish all application features simultaneously. The initial milestone should be a usable Gate-only offline decoding/recording and inspection foundation, with live capture feasibility investigated early in parallel. The following sequence is proposed, not committed:

1. Consolidate project documents and obtain the missing reference artifacts. Establish a documented Gate wire model and a reproducible sanitized reference fixture.
2. Specify the common dynamic value and schema model, frame store and contextual dependencies; define exact losslessness and unknown-data behavior.
3. Implement and test concrete Gate processing using authorized offline data. Validate frame counts, argument structure, message names and known edge cases against the reference evidence.
4. Establish live Windows capture feasibility and separately test Android feasibility before promising player-facing support. Keep secrets ephemeral and isolate capture-specific concerns.
5. Implement general scraper category policy, recording and reopen/inspection UI. Build the schema bank incrementally.
6. Investigate and develop the automated schema extractor in parallel where practical; use recovered scripts and observed structures to improve the registry.
7. Design real character checklist/evidence rules, archive format, and verification of later reconstruction. Implement the player UI and export.
8. Extend to other protocols once evidence is available.

Open questions deserving explicit design discussions: concrete Gate processor decomposition; how to classify unknown data and track cross-message context; exact SQLite schema/versioning/checkpoints and recovery; archive privacy/redactions versus losslessness; schema identity/conflict/version rules; automatic extraction and factory/hydration inference; Android and authorized readable live input; category hierarchy and live workspace layout; completeness criteria and character import semantics. No complete server behavior or game-wide protocol coverage is claimed.

## 11. Existing research and missing inputs

Ten Markdown reports were provided by another researcher in the original chat. They are reference evidence, not our current design documents. Transfer them into the new project's `references/original-research/` if available. Suggested reading priority:

- `NETWORK_ENCRYPTION_AND_PROTOCOL_REPORT_20261122.md` — consolidated current findings at the top; later historical sections are superseded where marked.
- `NETWORK_DECRYPTION_BLOCKER_20261122.md` — successful reference-session decode and limits.
- `NETWORK_RPC_GAMEPLAY_FINDINGS_20261122.md` — actual named traffic, startup data, observed gameplay and capture coverage gaps.
- `NETWORK_RPC_CLASS_OWNERSHIP_20261122.md` — inheritance/metaclass behavior and receiver ownership.
- `NETWORK_RPC_OUTGOING_RESOLUTION_20261122.md` — last eight previously unknown outgoing indexes and their client send sites.
- `CLIENTAVATAR_CONSTRUCTOR_FIELD_OWNERSHIP_20261122.md` — constructor census and responsibility map.
- `CLIENTAVATAR_FIELD_FOLLOWUP_20261122.md` — external consumers and composed objects.
- `CLIENTAVATAR_REMAINING18_20261123.md` — unresolved fields.
- `CLIENTAVATAR_SIX_CANDIDATES_20261123.md` — focused candidate verification.
- `CLIENTAVATAR_SAVED_MEMORY_ALIASES_20261123.md` — saved-state and alias limitations.

Important artifacts referenced in those reports but not present among the ten supplied Markdown files include `SOURCE_REGISTER.md`, `common.proto`, `client_gate.proto`, `decode_validated_session.py`, `VALIDATED_SESSION.json`, `RpcIndex.py`, `RPC_MAPPING.json`, `RPC_CATALOGUE.md`, `RPC_OWNERSHIP.json`, `FIELD_OWNERSHIP.json`, and `gate_stream.py`. Request appropriate shareable definitions, decoder references, machine-readable metadata and sanitized regression fixtures from the researcher. Do not assume the linked private directories or original captures have been transferred. The reported experimental results have not been independently reproduced in this conversation. No raw account traffic or cipher-state dumps are embedded in this handoff.

## 12. Proposed persistent documentation tree

```text
hpma-network-tools/
├── AGENT.md                      # collaboration and documentation conventions
├── README.md                     # project overview and document index
├── design/
│   ├── architecture.md           # agreed system boundaries and principles
│   ├── network-core.md           # concrete processors and common contracts
│   ├── gate-processor.md         # Gate-specific design (not raw research)
│   ├── schema-system.md          # runtime schemas, value model, registry
│   ├── schema-extraction.md      # offline extraction, evidence, merging
│   ├── storage-format.md         # shared frame store and contextual replay
│   ├── network-scraper.md        # policy, live/offline UI, inspector
│   ├── character-extractor.md    # selection, checklist, workflow
│   └── character-archive.md      # portable archive and import contract
├── research/
│   ├── gate-protocol.md          # concise evidence-based protocol reference
│   ├── encryption.md             # established findings and feasibility gaps
│   └── connection-types.md      # Gate and negotiated additional routes
├── references/
│   └── original-research/        # unmodified supplied reports
└── ROADMAP.md                    # milestones, dependencies, open questions
```

The next Work conversation should first create the documentation baseline from this handoff, keeping open decisions explicitly labeled rather than filling them in speculatively. Use the documents as living sources of truth while continuing the design discussion. The user intends to work from both PC and phone with persistent cloud project files; confirm what storage/workspace is actually available in that environment rather than assuming access to the original PC or chat attachments.
