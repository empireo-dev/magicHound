# MagicHound progress and milestones

This is the source for development order, milestones, tasks, and progress for MagicHound and Afterlife. Design documents describe how the tools work and link here for sequencing and status.

## Development sequence

1. **Build live tracking and session recording together.** Develop the desktop GUI around multiple views from the start. Provide a CLI view of the same core for inspecting test output and research runs.
2. **Use Gate for the first end-to-end run.** Start with the existing message library. Exercise the workflow with synthetic input before moving to a live Windows run against the game's service.
3. **Refine the research workflow after the first Gate run.** Use the run to improve the UI and the experience of tracking, inspecting, and reviewing messages.
4. **Broaden message coverage.** Once the first workflow has been refined, incorporate more message types as the research develops.
5. **Start Afterlife when capture and classification are robust enough.** Revisit readiness once MagicHound has demonstrated both in research runs.

## First milestone for Gate

1. **Verify with synthetic input first.** Exercise the path from readable Gate frames through interpretation, display, recording, and reopening. Include a known avatar RPC and an unknown message.
2. **Make the first live recording with MagicHound.** Follow connection and login into the avatar session, walk around, and see what traffic appears. The [live input source](MagicHound-Capture-Sessions.md#live-input) remains open.
3. **Save and reopen the run.** Confirm that message order and directions match. Verify that the same available definitions recover a known RPC's method and decoded argument values from its readable frame and saved context. Unknown messages remain available with their original frames for later research.

### RPC recipient selection

Gate routes entity RPCs by the addressed entity ID or its connection-local alias. `ClientAccount` handles login and character selection. The reference run observed `ClientAvatar` creation before the account entity was destroyed, so both can be present during the transition. Record enough connection context to recover the addressed entity when inspecting a saved RPC. [Gateway flow](../../../../network-research/gateway-flow.md) · [Account login](../../../../network-research/account-login.md)

## Progress

The initial scope and verification criteria are agreed. Implementation and live verification are pending.
