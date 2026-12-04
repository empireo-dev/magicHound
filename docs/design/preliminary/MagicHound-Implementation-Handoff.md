# MagicHound implementation handoff

30 November 2026

The current first milestone and verification sequence are in [Progress and milestones](MagicHound-Progress.md). The design decisions made after this handoff are in the linked topic documents.

To the next Codex session working in HPMA,

Please pick up MagicHound in the actual HPMA checkout and begin implementation. The application home is `HPMA/projects/magichound/`. The preliminary design documents belong in `docs/design/preliminary/` inside that project. If the checkout root is already `HPMA`, the destination is `projects/magichound/docs/design/preliminary/` relative to that root. Read the applicable `AGENTS.md` files and inspect the existing project before changing it. Import the bundled notes into that directory and reconcile any newer local changes.

We’ve completed the preliminary UI design and have enough Gate protocol groundwork to start the application. The user reports a recent breakthrough in understanding the communication system and assembling a message-type archive importable by a classifier app. Find that archive and the classifier’s import contract in the connected project. Their exact location, format, and coverage were unavailable in the previous session. Check what they already provide before writing an adapter or defining another catalog.

## Start with the first Gate milestone

1. Inspect the MagicHound app directory, Gate research, message-type archive, classifier importer, and available reference recordings. Identify what already runs and reuse existing code and definitions where they fit. Start from the current project evidence if it supersedes assumptions in these notes.
2. Implement the Java Gate path from connection setup through the point where communication with `ClientAvatar` is established. Cover the setup state the decoder needs. Use an authorized reference recording with supplied session material for verification. Availability of live session material remains an open dependency. Keep that material ephemeral and outside recordings and logs.
3. Decode a post-setup `ClientAvatar` entity RPC. Resolve the Gate action and Protobuf envelope, resolve the RPC method using the connection context, and map decoded arguments to the handler parameters where definitions exist. Inspect the actual setup and routing evidence for the recipient transition. Dispatch to the active provider of `ClientRole` is a working hypothesis, and `ClientLogin` is a provisional name for the login-phase object.
4. Save a decoded RPC’s original readable frame and its associated `GateConnectionContext` to an `.mhs` session. Reopen it and verify that the saved data, interpreted with the same definitions, produces the same method name and decoded argument values. Choose the tests and test tooling as part of implementation. The user has delegated those decisions.
5. Return to detailed login and avatar-initialization mapping after avatar RPC dispatch works. Gate is the first protocol in scope. Afterlife is the later player-facing preservation app and can build on the proven core.

The previous session prepared the design and acceptance criteria. Check the checkout for implementation progress. Report what works with the available evidence and call out any missing input that genuinely blocks the milestone.

## Decisions to carry forward

| Area | Current design |
| --- | --- |
| Gate processor | Keep Gate’s framing, state, and dispatch in a concrete protocol processor. Share infrastructure where another consumer needs it. The Archive owns Gate action IDs and direction/action-to-payload mappings. Java owns operation behavior. |
| Archive integration | Reuse the new message-type archive and classifier import contract after inspecting them. Build-time inclusion of the Gate action lookup is the direction, with generated Java as the preferred candidate. The choice of records to ship, extent of RPC argument metadata, and final packaging format are separate work. |
| Protobuf | Keep editable `.proto` sources in the Schema Archive. Use a shared descriptor registry and Google’s Java Protobuf API directly, including `DynamicMessage.parseFrom`. The candidate packaging is one binary `FileDescriptorSet` in the application JAR. |
| RPC interpretation | Distinguish the frame action, Protobuf payload, RPC method, and defining class or mixin. Map transmitted arguments to actual handler parameters, including verified defaults supplied by dispatch. Preserve transmitted values and their order. Missing definitions leave earlier decoding stages available. |
| Saved connection state | `GateConnectionContext` is one logical entity represented by a Java class and a SQLite table. Each recorded message references its context by ID. The RPC method-index salt is an initial context field. If Gate resets interpretation state on reconnect, create a fresh context ID and preserve the earlier associations. |
| Recording | Persist the original readable application frame and lightweight browsing data. Keep message and event records in SQLite. The selected `.mhs` is the live SQLite log, including its dashboard preset, and is saved continuously. Startup has no session open; New/Open/Save As/Close and ten Recents replace the former hidden working copy and ZIP snapshots. See [Capture sessions](MagicHound-Capture-Sessions.md). |
| Inspector | Show the entire decoding chain on one scrollable screen. For Gate RPCs the sections are **Frame**, **Protobuf**, and **Function call**. Focus the deepest available stage when the selection changes. Jump between sections with the stage selector. Label a transmitted argument without a known handler parameter **No mapping** in the function-call section. |
| Dashboard | The existing notes describe tracking, recording, presets, synchronized scrolling, and the inspector. Show recording pauses as a dot on the message scrubber. Record all supplied traffic during global recording. Track checkboxes filter display only; omit per-group Record controls, row indicators and panel recording borders. Log global recording pauses/resumes only. |

## Reading order

- [MagicHound overview](MagicHound.md) for app scope and the design index.
- [Progress and milestones](MagicHound-Progress.md) for the initial Gate path, the recipient hypothesis, and the save-and-reopen acceptance check.
- [Schema Archive](MagicHound-Schema-Archive.md), [message processing](MagicHound-Message-Processing.md), and [session storage](MagicHound-Session-Storage.md) for the decoder and recording contracts.
- [Message Inspector](MagicHound-Message-Inspector.md), [capture sessions](MagicHound-Capture-Sessions.md), and [live dashboard](MagicHound-Live-Dashboard.md) when connecting the core to the UI. The dashboard document links to the detailed panel, navigation, and setup notes.
- [Preliminary outline](HPMA_PRELIMINARY_DESIGN_OUTLINE.md) and [original network-tools handoff](HPMA_NETWORK_TOOLS_HANDOFF.md) for historical context. Use the newer topic-specific documents where they revise earlier proposals.

The package contains the design documents and this letter. The connected project is the source for the new message-type archive, classifier, code, and recordings. Research links in the notes remain references to their original sources.
