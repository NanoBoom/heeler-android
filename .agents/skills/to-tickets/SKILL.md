---
name: to-tickets
description: "Break a plan, spec, or discussion into tracer-bullet vertical-slice tickets with blocking edges and test seams (or expand-contract batches). Use for /to-tickets or only when the user explicitly asks to split work into tickets, issues, or deliverable slices."
---

# To Tickets

Break a plan, spec, or conversation into **tickets**: tracer-bullet vertical slices, each declaring its **test seam(s)** and the tickets that **block** it.

## Process

### 1. Gather context

Work from the current conversation. If the user passes a reference (spec path, issue number, or URL), read its full body and comments first.

### 2. Explore the codebase (optional)

If you have not explored the relevant code, inspect it now. Read `GLOSSARY.md`, relevant ADRs under `docs/adr/`, and `.agents/project-invariants.md` when present, matching the project's domain vocabulary. Look for prefactoring opportunities ("make the change easy, then make the easy change").

### 3. Draft vertical slices

- Each slice cuts a narrow but **complete path** across every needed layer (schema, API, UI, tests): vertical, never a horizontal single-layer batch.
- A completed slice is demoable or verifiable on its own and fits in a single clean-context `dev__builder` session.
- Place any prefactoring first and declare explicit **test seam(s)** (for `/dev:tdd` and `dev__builder`) and `Blocked by` edges. A ticket with no blockers can start immediately.

**Wide refactor exception (expand–contract):** for a single mechanical change whose blast radius spans many callers (renaming a column, retyping a shared symbol), sequence it as:
1. **Expand**: add the new form beside the old so nothing breaks.
2. **Migrate**: move callers over in blast-radius batches (per package or directory), each blocked by Expand, keeping CI green batch to batch.
3. **Contract**: delete the old form once zero callers remain, blocked by every Migrate batch.

If batches cannot stay green individually, have them share an integration branch that blocks one final integrate-and-verify ticket.

### 4. Quiz the user

Present the proposed breakdown as a numbered list showing **Title**, **Blocked by**, **Test seam(s)**, and **What it delivers** (end-to-end behavior). Ask:

- Does the granularity feel right (too coarse or too fine)?
- Are the blocking edges accurate?
- Should any tickets be merged or split further?

Iterate until approved.

### 5. Publish tickets

- **Local files (default)**: write **one file per ticket** under `.agents/tickets/<feature-slug>/<NN>-<slug>.md`, numbered from `01` in dependency order (blockers first; never one combined file).
- **Issue tracker (when requested)**: publish one issue per ticket in dependency order (blockers first) on GitHub, GitLab, or Linear using native blocking links (or explicit `Blocked by` references). If derived from a parent issue, link as sub-issues without closing or modifying the parent. Apply `ready-for-agent` if configured.

Work the **frontier** (any ticket whose blockers are all done). Avoid fragile file paths or large code snippets except concise decision-rich prototype shapes (state machine, schema, type).

```markdown
# <NN>: <Ticket title>

**What to build:** end-to-end behavior from the user's perspective.

**Test seam(s):** public seam(s) under test for `/dev:tdd` and `dev__builder` (catches / misses).

**Blocked by:** <NN>/title list, or "None (can start immediately)".

**Status:** ready-for-agent

- [ ] Acceptance criterion 1
- [ ] Acceptance criterion 2
```

For external trackers, include optional `## Parent`, `## What to build`, `## Test seam(s)`, `## Acceptance criteria`, and `## Blocked by` (omit `## Blocked by` when native blocking edges are set).
