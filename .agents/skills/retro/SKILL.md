---
name: retro
description: "Run a session retrospective across 7 friction categories to improve checks, navigation, steering docs, and critic review rules. Use for /retro or only when the user asks for a retrospective, post-mortem, or workflow friction review of a session."
---

# Retro

Conduct a retrospective on a coding session to improve the agent's **environment** for future runs.

## Steps

1. Read [references/writing-for-agents.md](references/writing-for-agents.md) before proposing any steering-file edit.
2. Read the primary sources for the specified session (logs/transcripts), or default to the current session.
3. Inspect friction and improvement candidates across these 7 categories:
   - **Navigation**: slow file discovery, hidden dependencies, or missing navigation pointers.
   - **Automated checks**: inspect the repo's existing lint/type/test/CI commands and `.agents/verify-project.sh` first — flag unwired or broken checks before inventing new ones. A repo with no guardrail (no hook/CI running lint/type/test) is itself a high-severity finding.
   - **Coding standards**: classify violations first. **Mechanical** violations (fixed syntax, banned APIs, import shapes, file-location rules) get a deterministic check via `/dev:correct` — never prose. Reserve `CODING_STANDARDS.md` (enforced by `dev__critic`, not `dev__builder`) strictly for irreducible **judgment calls** (cross-file consistency, design idioms).
   - **Global `AGENTS.md` / `CLAUDE.md` bloat**: instructions that belong in automated checks, on-demand skills, or review standards instead of always-on context (pair with `/dev:no-prose`).
   - **Tool economy**: expensive or noisy tool calls, scripts, or CLIs that wasted tokens.
   - **No-ops**: steering instructions that do not change model behavior versus defaults.
   - **Information access**: missing runtime logs, read-only diagnostics, or environmental visibility.
4. Present candidates ordered by severity, naming the cheapest durable fix for each.

## Implementation vs. Review

- `dev__builder` operates under the highest **context pressure** (exploration, coding, debugging).
- `dev__critic` receives a clean diff with low context pressure and no exploration overhead.
- Therefore, push judgment-based **coding standards** to `dev__critic` review rather than bloating `dev__builder`'s prompt or always-on root files.

## Where Improvements Live

- `AGENTS.md` / `CLAUDE.md`: minimal always-on navigation pointers and irreducible guardrails only.
- `CODING_STANDARDS.md`: judgment calls read during `dev__critic` review.
- `docs/` & skills: disclosed on-demand reference following [references/writing-for-agents.md](references/writing-for-agents.md).
