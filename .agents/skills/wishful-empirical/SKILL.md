---
name: wishful-empirical
description: >-
  Executable Wishful Programming & Empirical Verification engine. Owns
  ambitious goal exploration (10x/100x faster, delete half), fitness harnesses
  (equivalence + multi-run statistical gates), modern empirical arsenals
  (virtual-clock concurrency, fuzzing/PBT, diff mutation, benchstat/hyperfine),
  Ratchet-to-Harness mechanization, and benchmark-driven harness pruning.
  Orthogonal to dev-orchestrator.
---

# Wishful-Empirical V4 — Executable Wish Engine & Empirical Arsenal

> **Orthogonal boundary**: `/dev:dev-orchestrator` owns lifecycle routing, risk-triggered verification floors, role isolation, and Gate G; this skill owns **ambitious goal exploration, falsifiable fitness harnesses, and empirical convergence**.
> **Core rule**: raise the goal high enough to force a better approach, and encode acceptance as an executable check an independent observer can falsify. Proving a physical limit or delivering the first counterexample is a first-class result.

## 1. Executable Wish Loop

```text
Wish (ambitious goal + explicit exploration budget)
  -> Fitness Harness (single-command equivalence check + multi-run statistical gate, e.g. benchstat -count=6 / hyperfine)
  -> Budgeted exploration or competing hypotheses in isolated linked git worktrees
  -> Discard losing worktree (never destructive `git checkout -- .` on dirty shared trees) if equivalence fails or speedup is not statistically significant
  -> Deliver repeatable empirical proof, or proven physical bound / first counterexample
```

Always lock **three exploration budget caps** up front: max experiment rounds, max files touched, and benchmark sample count (default `>= 6`).

## 2. Natural-Language Scenario Routing (full recipes in `references/playbook.md`)

| User intent | Protocol | Falsifiable deliverable |
|-------------|----------|-------------------------|
| Ambiguous request / missing terms | `i lack the vocabulary` -> `/dev:reframe` -> `/dev:sharpen` -> `/dev:in-your-own-words` (+ `/dev:grilling` for design-tree branches) | 8-12 distinguishing terms, executable brief, **1 satisfying + 1 near-miss example** |
| "Make this 10x / 100x faster" | Fitness hill-climbing / competing worktree hypotheses: cold/hot breakdown -> drop zero-impact costs -> highest-leverage redesign | Same-workload statistical delta (`benchstat`/`hyperfine`), equivalence proof, physical limit |
| "Delete half without breaking anything" | `delete half` subtraction: caller/legacy-data/error inventory -> single revertible deletion patch -> fixture equivalence | Net handwritten lines removed, kept branches with rationale, unverified corners |
| "Recurring bugs keep coming back" | Bug-class promotion (`/dev:correct` + `dev__verifier`): fix history -> domain property + generator + independent oracle -> fuzz / virtual-clock test | Pre-fix failing / post-fix passing minimal repro + seed |
| "Prove state machine / concurrency right" | Invariant proof & counterexample hunt: enumerate implicit invariants & model boundary -> proof / counterexample / bounded `UNRESOLVED` | Runnable probe (`synctest` / fake clock / fuzz) or explicit search bounds |
| "Unknown root cause / prove it works" | `be empirical` / `prove empirically`: pre-register inputs & thresholds -> cheapest distinguishing experiment | Exact commands, raw measurements, variance, narrowest supported conclusion |

## 3. Modern Stack Empirical Arsenal

1. **Deterministic virtual-clock concurrency**: Go 1.26 `testing/synctest`, JS/TS fake timers (Vitest/Jest), Python `freezegun`/`trio`, Rust `tokio::time::pause` — zero-flake timeout, retry, cancellation, and leak counterexamples without `sleep`.
2. **Coverage-guided fuzzing & property tests**: `go test -fuzz`, `fast-check`, `Hypothesis`, `proptest` / `cargo-fuzz` — turn protocol decoders, state machines, and conservation invariants into persistent counterexample engines.
3. **Diff-scoped mutation testing**: `verify-slice.sh --mutate` (`gremlins unleash --diff`, `stryker --mutate`, `mutmut --paths-to-mutate`, `cargo mutants --in-diff`) — kill surviving mutants on critical invariants.
4. **Statistical benchmarking**: `go test -bench -benchmem -count=6` + `benchstat`, `hyperfine`, `pytest-benchmark`, `criterion` — require statistical significance (`p < 0.05`) and allocation deltas, never single-run noise.

## 4. Ratchet-to-Harness & Evidence-Driven Harness Pruning

- **Ratchet-to-Harness** (operationalized via `/dev:correct` and `/dev:retro`): mechanize every P0/P1 escape or recurring regression into architecture, compile-time types, lint/CI checks, `verify-slice.sh` / `.agents/verify-project.sh`, or fuzz/virtual-clock tests — never append another prose sentence to `AGENTS.md`.
- **Harness Pruning** (paired with `/dev:no-prose`): evaluate surviving prose and workflow variants under an **identical fixed mechanical gate** across stratified single-shot tasks (dev + frozen held-out sets) and a multi-step **continuous evolution** track (`references/playbook.md`); delete rules that fail the pre-registered bar.

## 5. Honest Delivery Checklist

- **Denominator & bounds**: exact scope, sample count, and search limits for every "all / half / Nx" claim.
- **One-command reproduction**: copy-pasteable commands and random seeds.
- **Mock vs. Real-Infra**: state explicitly what was verified offline vs. against real infrastructure, and list untested corners.
