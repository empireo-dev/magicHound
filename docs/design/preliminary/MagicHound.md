# MagicHound

_Draft for the design interview._

## Purpose

MagicHound is a network research tool within the broader Harry Potter: Magic Awakened preservation effort. It observes authorized game communications and preserves capture sessions for research. Afterlife is a public spin-off with a narrow, time-sensitive goal: preserve players’ character data while it is still available.

## Applications

| Application | Audience | Purpose |
| --- | --- | --- |
| MagicHound | Restoration developers and researchers | Record game communications and browse archived capture sessions. |
| Afterlife | Players | Collect and archive character data for future use. |

MagicHound is the name of the main network scraper, its parts, and the umbrella. Afterlife is a spin-off under that umbrella. **MagicHound - Afterlife** is a candidate display name.

## Project boundaries

Schema tooling is a closely related, independent project with uses beyond MagicHound. MagicHound consumes definitions from any source that provides them in a supported form.

Afterlife’s responsibility ends with extracting and archiving the player’s data. Future projects, such as replacement servers, local single-player implementations, and profile viewers, can consume those archives.

## How the tools work

**MagicHound** records research runs that can span pauses, recording changes, and multiple game logins. Researchers can reopen saved sessions for review, exchange them, and compile their findings into separate documentation. MagicHound gives them simple tools to browse sessions and inspect messages.

MagicHound presents messages at the deepest level supported by their available definitions. For example, it can show decoded Protobuf fields while marking the game class layout as undetermined. Lower-level views remain available for research.

**Afterlife** collects character data and exports a portable archive. It can be developed independently of the main application.

## Open design questions

The session bundle's detailed log schema and preset format are open. The Afterlife design documentation will describe its dependencies on MagicHound libraries as those boundaries become clear.

## Design documents

- [Capture sessions](MagicHound-Capture-Sessions.md)
- [Live dashboard](MagicHound-Live-Dashboard.md)
- [Session storage](MagicHound-Session-Storage.md)
- [Message processing](MagicHound-Message-Processing.md)
- [Schema archive](MagicHound-Schema-Archive.md)

## Development status

See [MagicHound progress and milestones](MagicHound-Progress.md) for development order, tasks, and progress.

## Reference

- [Preliminary design outline](HPMA_PRELIMINARY_DESIGN_OUTLINE.md)
