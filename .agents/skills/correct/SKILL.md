---
name: correct
description: "Group recurring agent mistakes into classes and fix each at the highest level (architecture, types, lint/CI, behavioral tests, docs last), proving failure on past bugs. Use for /correct or when the user says an error keeps recurring and asks to prevent repeats structurally."
---

# Correct

When the operator keeps correcting agents for the same mistakes, change the repository so the next agent cannot repeat them. Assume every contributor sees only the files it opened, copies the nearest example, and takes the shortest path that compiles.

## 1. Find mistake classes

Read recent commits, reverts, review comments, agent instruction files, and workaround comments. Group recurring issues into **classes** (2+ occurrences = a class).

## 2. Fix each class at the highest level that works

1. **Architecture**: give each piece of state one owner and each task one supported way. Hide internals so wrong imports fail. Replace hand-synced lists with one source of truth. Delete legacy ways and dead examples agents might copy.
2. **Types, lint, or CI check**: make invalid states unrepresentable in types. Where bad code still compiles, add a lint, CI check, or `.agents/verify-project.sh` rule whose error message names the replacement file/type/function. For widespread legacy patterns, fail only when a change adds new occurrences.
3. **Behavioral tests**: fix or remove tests that stay green when behavior breaks or break on safe refactors. Promote recurring concurrency/parser/state bugs into deterministic virtual-clock or fuzz/property tests (see `/dev:wishful-empirical` and `dev__verifier`).
4. **Docs or agent rules last**: only for irreducible judgment calls where nothing can fail automatically.

## 3. Fix and prove

Fix the highest-frequency classes (one commit each). **Prove each new check fails on a real past mistake.** Run the same command locally and in CI. Any exception goes inline on the offending line with a reason, an expiry date, and human approval.

## 4. Maintain the rule-to-enforcement table

Keep a concise table in the repo's agent instruction file (or `.agents/project-invariants.md`) pairing each rule with what enforces it. When a correction hits a rule that already exists without enforcement, escalate it to a higher level in the same change. Delete any rule once its mistake becomes structurally impossible.

**Reply with:** each class and its evidence, the enforcement level chosen, and why a higher level did not work.
