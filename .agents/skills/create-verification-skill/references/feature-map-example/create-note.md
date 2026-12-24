# Create a note

Create note lets a user save a titled note from the browser or CLI, cancel an unfinished draft, and confirm the saved note from a second user-facing view.

## Sub-features

- `create-open`: opens a blank editor from each browser entry point.
- `create-save`: persists a title and body.
- `create-cancel`: discards an unfinished browser draft.
- `create-cli`: creates the same note shape from the terminal.

## How to get to it (user POV)

- Choose the `New note` button in the browser toolbar.
- Press `n` while focus is outside an editable field.
- Run `notes create --title <title> --body <body>` in a terminal.

## Driving it with control-notes

Preconditions:

- Notes is healthy at `http://127.0.0.1:4173`.
- No note is titled `Release checklist`.
- `control-notes doctor` reports the expected URL and disposable data directory.

- **Open editor.** Run `control-notes browser click --role button --name "New note"`. A form named `Note editor` appears with focus in `Title`.
- **Enter content.** Run `control-notes browser fill --role textbox --name "Title" --value "Release checklist"` and `control-notes browser fill --role textbox --name "Body" --value "Tag and publish"`. `Save note` becomes enabled.
- **Save note.** Run `control-notes browser click --role button --name "Save note"`. Status `Note saved` appears and heading reads `Release checklist`.
- **Confirm persistence.** Return and reopen via `control-notes browser click --role link --name "All notes"` and `control-notes browser click --role link --name "Release checklist"`. Both saved values render.
- **Cancel draft.** Open a new note, fill `Discard me`, and click `Cancel`. The note list returns with no `Discard me` link.
- **CLI entry.** Run `control-notes cli -- notes create --title "CLI note" --body "Created from terminal" --format json`. Exit code `0` and stdout include the new ID and title.
- **Proof.** Reopen both saved notes from `All notes`, then run `control-notes browser snapshot --aria --path artifacts/create-note/list.aria.txt` and `control-notes browser screenshot --path artifacts/create-note/list.png`.

## Gotchas

- Pressing `n` inside a textbox types the character instead of opening a new editor.
- Titles are trimmed on save; assert rendered output, not raw draft input.
- A save status toast alone is insufficient proof — reopen from the list.
- Remove `Release checklist` and `CLI note` during fixture cleanup while keeping proof artifacts.
