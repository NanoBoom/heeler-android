# Notes verification map (example)

Index for verifying user-facing behavior of a sample app (`Notes`). Read the index before driving the app, then follow the matching feature file.

## Baseline preconditions

- Launch Notes at `http://127.0.0.1:4173` with a disposable data directory.
- Set `NOTES_DATA_DIR=/tmp/notes-verify-$RUN_ID` so concurrent runs do not share state.
- Seed notes titled `Quarterly plan` and `Grocery list`.
- Run `control-notes doctor` and confirm expected URL, data directory, and build revision.
- Drive only instances started by this verification run.

## Driving conventions

- Start each recipe from baseline state unless preconditions state otherwise.
- Prefer ARIA roles and accessible names over CSS selectors or DOM position.
- Run browser actions via `control-notes browser` and CLI actions via `control-notes cli -- <command>`.
- Restore seeded data after mutations; preserve proof artifacts during cleanup.

## Proof and skip reporting

- Capture user action and resulting state, not only the final screen.
- UI proof: ARIA snapshot plus screenshot identifying the app.
- CLI proof: command, stdout, stderr, and exit code.
- Mutation proof: read-only second view of the stored value.
- Report unreachable paths with attempted command and unmet precondition — never claim a skipped entry point passed via another path.

## Feature entry contract

Each feature file starts with an H1 title and one summary paragraph, followed by exactly four H2 sections:

1. `Sub-features` — short IDs with one-line behavior descriptions.
2. `How to get to it (user POV)` — every user entry point.
3. `Driving it with <harness>` — `Preconditions:` plus labeled bullets pairing each action with an exact command and observable result.
4. `Gotchas` — traps that can waste or invalidate a verification run.

## Features

- [Create a note](./create-note.md) — browser and CLI creation, cancellation, persistence, and cleanup.
- [Search notes](./search.md) — toolbar, keyboard, and CLI search with match, empty, and clear states.
