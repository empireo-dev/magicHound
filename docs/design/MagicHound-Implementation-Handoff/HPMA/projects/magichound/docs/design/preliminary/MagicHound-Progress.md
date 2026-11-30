# MagicHound progress and milestones

This is the source for development order, milestones, tasks, and progress for MagicHound and Afterlife. Design documents describe how the tools work and link here for sequencing and status.

## Development sequence

1. **Establish the MagicHound core flow.** Use a draft UI if it helps exercise and inspect the flow.
2. **Focus capture work on the main Gate connection.** Defer other connections while establishing Gate capture. Gate is the initial focus because it is expected to carry the player data of interest. Full coverage of the data Afterlife needs remains unverified.
3. **Work with character-related definitions.** Extract relevant definitions through the independent schema project and use them to develop and test MagicHound’s interpretation of the captured Gate traffic.
4. **Build Afterlife on the proven core.** Begin the player-facing application once the Gate capture and interpretation are reliable enough for character archiving. The threshold for moving ahead, including acceptable gaps in player data, is open.

## First milestone: Gate connection and avatar RPCs

1. Cover the main Gate connection setup from its opening exchange through the point where the session key is available and communication with `ClientAvatar` begins. Process enough of this exchange to read subsequent frames and establish the `GateConnectionContext`. Live availability of the session key is an open dependency. An authorized reference recording with supplied session material can exercise the setup path during development.
2. Implement `ClientAvatar` RPC dispatch first. Use readable post-setup frames to resolve method indexes and decode transmitted arguments. Verify the path on an authorized Gate recording from connection setup through a decoded avatar RPC.
3. Return to detailed login and initialization mappings after avatar RPC dispatch works. The initial setup implementation covers the steps the decoder depends on.

### Save and reopen check

Save the first decoded avatar RPC in an `.mhs` session with its readable frame and the associated `GateConnectionContext`. Reopen the session and decode the RPC again from the saved frame, saved context, and the same schema definitions. Verify that the method name and decoded argument values match the original result.

### Working hypothesis for RPC recipient selection

The current hypothesis is that Gate dispatches RPCs to the active object that provides `ClientRole`. A login-phase object, provisionally called `ClientLogin` here, provides that role until the avatar is loaded or created, then `ClientAvatar` takes over. Verify the login-phase class name, the addressing used by the RPC envelope, and the exact message or state transition that switches the recipient in a reference Gate recording.

The first milestone tracks enough of the observed setup sequence to identify the active recipient for avatar RPC dispatch. Once the transition is verified, determine what recipient information an archived message needs to recover the same interpretation on reopen.

## Progress

The sequence above is the agreed development order. Implementation progress and milestone completion have yet to be assessed in this document.
