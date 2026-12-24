---
name: improve-codebase-architecture
description: "Scan hot-spot modules for shallow interfaces and deepening opportunities, render a visual HTML report, then grill the chosen candidate. Use for /improve-codebase-architecture or only when the user asks for an architecture review or module-deepening audit."
---

# Improve Codebase Architecture

Surface architectural friction and propose **deepening opportunities** that turn shallow modules into deep ones, improving testability and AI-navigability.

Use the exact architectural vocabulary in [references/deep-module-vocabulary.md](references/deep-module-vocabulary.md) (**module**, **interface**, **implementation**, **depth**, **seam**, **adapter**, **leverage**, **locality**, and the deletion test) rather than fuzzy substitutes. Read `GLOSSARY.md`, relevant ADRs under `docs/adr/`, and `.agents/project-invariants.md` when present so suggestions honor domain language and settled decisions.

## Process

### 1. Explore (YAGNI-scoped)

Focus on parts of the codebase where future changes are most likely:
- If the user named a subsystem or pain point, start there.
- Otherwise, inspect `git log --oneline` to find hot-spot files/areas changed repeatedly; widen only if changes are scattered.

Dispatch a fresh, strictly read-only `dev__critic` subagent (when orchestrated, bracket with `verify-slice.sh --snapshot-save` / `--snapshot-check --expect no-changes`) to walk the hot spots organically and flag:
- Concepts fragmented across many small modules
- **Shallow** modules whose interface is nearly as complex as the implementation
- Pure helpers extracted solely for testing while real bugs hide in callers (poor **locality**)
- Tightly coupled modules leaking across seams
- Surfaces that are untested or hard to test through their current interface

Apply the **deletion test** to every candidate: if deleting a module concentrates complexity instead of merely moving it, it is a real deepening signal.

### 2. Present candidates as a visual HTML report

Write a single self-contained HTML file to the OS temp directory (`$TMPDIR`, fallback `/tmp`, `%TEMP%` on Windows) at `<tmpdir>/architecture-review-<timestamp>.html` so nothing lands in the repo. Follow [references/html-report.md](references/html-report.md) for the Tailwind/Mermaid scaffold, before/after diagrams, badges (`Strong`, `Worth exploring`, `Speculative`), ADR conflict callouts, and Top Recommendation.

Open it for the user (`open <path>` on macOS, `xdg-open <path>` on Linux, `start <path>` on Windows) and report the absolute path. Do **not** propose interfaces yet — ask: *"Which of these would you like to explore?"*

### 3. Grilling loop

Once the user picks a candidate, run `/dev:grilling` to walk the decision tree: constraints, dependencies, deepened module shape, seam placement, and surviving tests.

As decisions crystallize:
- Record new or sharpened domain terms in `GLOSSARY.md` (creating it lazily if absent).
- When the user rejects a candidate for a load-bearing reason a future reviewer would otherwise re-suggest, offer to capture an ADR.
- To compare radically different interfaces before implementing, dispatch parallel read-only `dev__critic` instances using the design-it-twice pattern in [references/deep-module-vocabulary.md](references/deep-module-vocabulary.md).
