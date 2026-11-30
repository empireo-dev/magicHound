# MagicHound message inspector

## Resident inspector

The dashboard has one resident Message Inspector that stays open. A single left-click or right-click on a live or saved message row selects that message in the resident inspector. Selecting another row updates the same inspector.

## Processing stages

Show the selected message's entire available decoding chain as sections in one scrollable inspector view. The stage selector jumps to the corresponding section. The available stages can vary by flow and by message. For example, if decoded Protobuf is available and the class layout is unknown, the inspector can show the decoded fields and identify the class layout as undetermined.

Each newly selected message initially focuses its deepest available interpretation. All available stages remain in the same view, with scrolling for large messages such as avatar creation. The stage lists for other flows are open.

### Gate entity RPC stages

1. **Frame** shows the readable Gate frame.
2. **Protobuf** shows the unpacked RPC envelope and the transmitted argument payload.
3. **Function call** shows how the transmitted values map to the handler parameters and identifies any defaults supplied by dispatch. Label each transmitted argument with no known handler parameter mapping as **No mapping**, and identify it by its position in the transmitted argument list.

For a saved RPC, reconstruct the available stages from its stored frame, saved connection context, and the applicable definitions.

## Copying message details

Message text is selectable for copying individual values or passages. A **Copy** button copies the selected stage of the current message to the clipboard as text. Both the resident inspector and separate inspector windows provide these controls.

## Separate inspector windows

A button in the resident inspector opens a separate inspector with the same message and current stage. Double-clicking a message row opens it in a separate inspector. Each separate window keeps its own message and stage selection when the resident inspector follows a new row. Open multiple windows when comparing messages or stages.

## Retaining open messages

The resident inspector and separate inspector windows keep the unrecorded message they display available even when it becomes eligible for eviction. When a window closes or changes its selection, it releases that message. Once the last inspector releases it, MagicHound applies any pending eviction immediately. This applies both to dropping the detailed interpretation and to removing the message entirely. See [Message Processing](MagicHound-Message-Processing.md) for the retention thresholds.

See the [Dashboard overview](MagicHound-Live-Dashboard.md).
