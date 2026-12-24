# Search notes

Search lets a user find notes by title or body text, inspect a matching note, and distinguish no matches from an unavailable search.

## Sub-features

- `search-open`: opens search from each supported browser entry point.
- `search-match`: returns title and body matches without mutating data.
- `search-open-result`: opens a result in the note editor.
- `search-empty`: shows a complete empty state for no matches.
- `search-clear`: removes the query and restores recent notes.
- `search-cli`: returns the same matching notes from the terminal.

## How to get to it (user POV)

- Choose the `Search` button in the browser toolbar.
- Press `/` while focus is outside an editable field.
- Run `notes search <query>` in a terminal.

## Driving it with control-notes

Preconditions:

- Notes is healthy at `http://127.0.0.1:4173`.
- Disposable data directory contains `Quarterly plan` with body text `Draft budget`.
- `control-notes doctor` reports expected URL and data directory.

- **Toolbar entry.** Run `control-notes browser click --role button --name "Search"`. Dialog `Search notes` appears with focus in its searchbox.
- **Keyboard entry.** Close dialog, focus the page, and run `control-notes browser press --key "/"`. The same dialog appears without typing `/`.
- **Title match.** Run `control-notes browser fill --role searchbox --name "Search notes" --value "quarterly"`. `Search results` contains `Quarterly plan` and omits `Grocery list`.
- **Body match.** Run `control-notes browser fill --role searchbox --name "Search notes" --value "budget"`. `Quarterly plan` remains visible with a body excerpt.
- **Open result.** Run `control-notes browser click --role link --name "Quarterly plan"`. Dialog closes and heading reads `Quarterly plan`.
- **Empty state.** Run `control-notes browser fill --role searchbox --name "Search notes" --value "volcano"`. Status `No matching notes` appears.
- **Clear query.** Run `control-notes browser click --role button --name "Clear search"`. Searchbox is empty and `Recent notes` replaces results.
- **CLI match.** Run `control-notes cli -- notes search "quarterly" --format json`. Exit code `0` and stdout contain one object titled `Quarterly plan`.
- **CLI miss.** Run `control-notes cli -- notes search "volcano" --format json`. Exit code `0` and stdout are `[]`.
- **Proof.** Capture `control-notes browser snapshot --aria --path artifacts/search/results.aria.txt` and `control-notes browser screenshot --path artifacts/search/results.png`.

## Gotchas

- Pressing `/` inside the editor or searchbox types text instead of opening search.
- Results update after a short debounce; wait for results list or empty status, not a fixed sleep.
- Archived notes are excluded unless `Include archived` is enabled.
- Use `--format json` for stable CLI assertions.
- Opening a result changes state; reopen search before proving another query.
