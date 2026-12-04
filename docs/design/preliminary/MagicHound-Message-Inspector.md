# MagicHound message inspector

## Master Inspector

The shared inspector is a separate window titled **Master Inspector**, opened with the dashboard. The main window contains only the message views and navigation, without an embedded inspector or its split divider. A single left-click or right-click on a live or saved row updates the Master Inspector; the shared scrubber also updates it.

Close the window to hide it. Selections continue updating its contents while hidden, without reopening it or stealing focus. The **Master Inspector** toolbar button reopens and brings forward the same window, preserving its size and showing the latest selection. Pressing the button repeatedly does not create duplicates. All inspector windows close with the application.

## Processing stages

Show the selected message's entire available decoding chain as sections in one scrollable inspector view. The stage selector jumps to the corresponding section. The available stages can vary by flow and by message. For example, if decoded Protobuf is available and the class layout is unknown, the inspector can show the decoded fields and identify the class layout as undetermined.

Each newly selected message initially focuses its deepest available interpretation. All available stages remain in the same view, with scrolling for large messages such as avatar creation. The stage lists for other flows are open.

### Gate entity RPC stages

1. **Frame** shows the readable Gate frame.
2. **Protobuf** shows the unpacked RPC envelope and the transmitted argument payload.
3. **Function call** shows how the transmitted values map to the handler parameters and identifies any defaults supplied by dispatch. Label each transmitted argument with no known handler parameter mapping as **No mapping**, and identify it by its position in the transmitted argument list.

For a saved RPC, reconstruct the available stages from its stored frame, saved connection context, and the applicable definitions.

## Copying message details

Message text is selectable for copying individual values or passages. A **Copy stage** button copies the selected stage of the current message to the clipboard as text. Both the Master Inspector and separate inspector windows provide these controls.

## Separate inspector windows

The **Open window** button in the Master Inspector opens a separate inspector with the same message and current stage. Double-clicking a message row opens it in a separate inspector. Each separate window keeps its own message and stage selection when the Master Inspector follows a new row. Open multiple windows when comparing messages or stages.

## Retaining open messages

The Master Inspector and separate inspector windows keep the unrecorded message they display available even when it becomes eligible for eviction. A comparison window releases its message when closed. Master Inspector retains only its current selection, including while hidden, and releases it when selection changes; this allows reopening the latest view even for unrecorded traffic. Once the last inspector releases it, MagicHound applies any pending eviction immediately. This applies both to dropping the detailed interpretation and to removing the message entirely. See [Message Processing](MagicHound-Message-Processing.md) for the retention thresholds.

See the [Dashboard overview](MagicHound-Live-Dashboard.md).
