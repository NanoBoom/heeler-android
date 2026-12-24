---
name: no-prose
description: "Audit unstructured agent-facing docs (AGENTS.md, CLAUDE.md, skills), replace enforceable prose with code/lints/tests, and prune survivors via blinded ablation. Use for /no-prose or only when the user explicitly asks to trim, deduplicate, or audit agent instruction prose."
---

# No Prose

Audit unstructured agent-facing text in scope (default: repository root, or caller-specified paths), replace enforceable rules with executable checks, and keep only prose that proves its value under blinded ablation.

> **Core rule (encode lessons in structure):** if a fix is structural, use only the structural fix. Prose beside a working check is dead weight and a symptom of missing enforcement.

## 1. Inventory and classify

List every unstructured agent-facing file in scope (`AGENTS.md`, `CLAUDE.md`, `.agents/**`, `.claude/**`, `.codex/**`, `.pi/**`, architecture/spec docs). For multi-file audits, record byte sizes per file and total before/after edits. Classify each **individual claim** into:
- restates code, types, or existing checks,
- mechanically enforceable, or
- irreducible judgment call.

## 2. Enforce first and delete dead prose

1. Delete claims restating code, types, scripts, or rules an existing compiler/linter already enforces.
2. Convert mechanically enforceable claims into types, typed APIs, lints whose errors name the replacement, or tests (via `/dev:correct`). Prove each new check fails on a real violation, then delete the replaced prose completely.
3. Keep operational, runtime, and security guardrails until real enforcing code exists and passes verification — never delete them based on an unedited sketch.
4. Shrink always-on root files (`AGENTS.md`, `CLAUDE.md`) to concise survivors; move task-specific judgment calls into on-demand skills or path-scoped rules.

If zero prose survives Step 2, or only concise unencodable operational guardrails remain in a single short file, stop here and reply concisely without ablation ceremony. For multi-file audit-only runs, close with a short pointer to Step 3.

## 3. Run a blinded ablation eval on surviving prose

Follow the fixed-gate blinded Harness Pruning protocol in `/dev:wishful-empirical`:
1. Pick 1–2 representative real repo tasks with objective rubrics and automated stress/probe tests.
2. Pre-register the prune rule before running (e.g., drop larger text unless its median beats smaller text by at least 2 points with zero probe regressions).
3. Run 3 fresh isolated replicates per condition on clean commits differing only in the prose under test:
   - **Condition A**: full current instructions and skills.
   - **Condition B**: domain-only instructions.
   - **Condition C**: minimal root instructions only (zero skills/extra docs).
4. Audit raw transcripts for actual file opens and any cross-condition leaks (git history, sibling branches, other runs).
5. Grade blinded diffs and built artifacts only (strip branch names, SHAs, and agent notes) using automated probes plus an independent judge, counterbalancing pairwise order.

## 4. Report, prune by the rule, and encode failures

1. Report the scorecard across Conditions A, B, and C (medians, spreads, probe pass rates, byte sizes before/after).
2. List unopened docs/skills, transcript leaks/blinding defects, and cases where extra text helped or hurt.
3. Delete every doc, rule, or skill failing the pre-registered prune rule.
4. Convert recurring replicate failures into types, lints, or tests rather than adding new prose.
