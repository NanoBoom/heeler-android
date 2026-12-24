---
name: dev-orchestrator
description: >-
  V4 full-lifecycle, risk-floored multi-subagent orchestrator uniting 14
  lifecycle skills (clarify, spec/tickets, seam TDD, real-app verification,
  handoff/bro, architecture/retro/correct/no-prose), 3 orthogonal roles
  (dev__builder, dev__critic, dev__verifier), blind review, and Gate G.
  Activate for features, fixes, refactors, reviews, governance, or verification.
---

# Dev Orchestrator V4 — Full-Lifecycle Dynamic Workflow

> Maximum engineering judgment on *how* to solve; minimal, non-negotiable verification floors on *high-risk* decisions. Fitness harnesses and empirical playbooks live in `/dev:wishful-empirical`.

## 1. Five Core Constraints

1. **Dynamic Planning (`Observe -> Assess Risk -> Select -> Execute -> Evaluate -> Re-plan`)**: choose the cheapest sufficient step from live facts; never pre-schedule extra agents before evidence justifies them.
2. **Risk-Triggered Verification Floors (asymmetric escalation)**:
   - **Default floor**: `Build -> verify-slice.sh` (isolated fixes, mechanical renames, local helpers).
   - **Risk-triggered floor**: `Build -> Blind Review (dev__critic) -> verify-slice.sh` (concurrency/state machines, auth/security, billing/ledger, persistence/migrations, protocols, infra, behavioral contract changes, or unverified cross-module coupling). `> 6–8` prod files triggers risk re-evaluation, not automatic ceremony.
   - **Asymmetry**: escalate freely; never downgrade a triggered blind review unless the diff is mechanically proven trivial (docs/comments/pure rename) or user-approved.
3. **Independent Context & Permission Integrity**:
   - `dev__critic` never sees `dev__builder`'s rationale — pass only goal/spec/memo, raw `git diff`, and `.agents/project-invariants.md` / `CODING_STANDARDS.md` (if present).
   - **Instance isolation**: a `dev__critic` that authored a boundary memo must never review its diff (spawn a fresh instance).
   - **Snapshots**: run `verify-slice.sh --snapshot-save <file>` before dispatching `dev__critic` or `dev__verifier`; check afterward with `--snapshot-check <file> --expect no-changes` (`dev__critic`) or `--expect test-only` (`dev__verifier`).
4. **Bounded Remediation (2-Round Structural Circuit Breaker)**:
   - Fix order: **Delete/Unify -> Restructure -> Branch last**.
   - Cap **structural** review-fix cycles at **2 rounds** (lint/typos excluded). On non-convergence, `VETO-REDESIGN`, or `ESCALATE`, stop patching and pivot to a fresh `dev__critic` redesign or user decision.
5. **Evidence-Based Delivery**:
   - Run `scripts/verify-slice.sh` (in this skill's directory). Respect repo native checks and coverage config. Claims without raw output are invalid; state Mock vs. Real-Infra honestly (`--real-infra` requires `.agents/verify-project.sh`).

## 2. Lifecycle Playbooks & Skill Routing

- **Fast fix / bug**: (`/dev:in-your-own-words`) -> `/dev:tdd` via `dev__builder` (existing public seam) -> `verify-slice.sh` -> (`/dev:correct` if recurring).
- **Complex / high-risk feature**: (`/dev:reframe` / `/dev:sharpen` / `/dev:grilling`) -> lock seams in `/dev:to-spec` -> `/dev:to-tickets` (or fresh `dev__critic` `<= 45`-line memo) -> per-slice `dev__builder` (`/dev:tdd`) -> blind `dev__critic` -> on-demand `dev__verifier` (`--mutate`, or `verify-<app>` from `/dev:create-verification-skill`) -> `verify-slice.sh` -> (`/dev:handoff`).
- **Governance**: `/dev:improve-codebase-architecture` -> `/dev:retro` -> `/dev:correct` / `/dev:no-prose`.
- **Utilities & wishes**: `/dev:bro` (plain language), `/dev:handoff` (cross-session), `/dev:wishful-empirical` (10x/100x perf, delete half, worktree hypotheses).

## 3. On-Demand Capabilities (Post-Evidence)

| Capability | Trigger | Owner |
|------------|---------|-------|
| Boundary Memo (`<= 45` lines) | Multi-subsystem design or circuit-breaker redesign | Fresh `dev__critic` |
| Blind Review (Correctness & Tests) | Risk floor, TDD seam risk, or unexpected coupling | Fresh `dev__critic` (`--expect no-changes`) |
| Focused Ablation Review | Post-diff: new abstractions/flags, bloat, or `delete half` | Parallel `dev__critic` |
| Adversarial Verifier | Post-review: race/property/perf gap or real-app proof | `dev__verifier` (`--expect test-only`) |
| Worktree Parallelism | Competing hypotheses or disjoint slices | Linked `git worktree` |

## 4. Roles & Cross-Harness Dispatch

| Role | Permission | Responsibility |
|------|------------|----------------|
| `dev__builder` | `workspace-write` | Vertical-slice seam TDD (`/dev:tdd`), subtraction-first fixes; `ESCALATE` on missing seam or patch inertia |
| `dev__critic` | `read-only` (+ `--expect no-changes`) | Blind review (incl. TDD/standards), ablation, `<= 45`-line memo, architecture/fact exploration |
| `dev__verifier` | `test-write` (+ `--expect test-only`) | Adversarial/property/virtual-clock probes, `verify-<app>` runs, `--mutate` |

Pass overlays (`AGENTS.md`/`CLAUDE.md`, `.agents/project-invariants.md`, `CODING_STANDARDS.md`, `.agents/verify-project.sh`, `.agents/real-infra-paths`) when present. Outside Claude Code, adapters rewrite `dev__<agent>` to `dev__<agent>`. In AGY, load `.agents/agents/dev__<agent>.md` (or `~/.gemini/config/agents/dev__<agent>.md`) via `define_subagent` (`EnableWriteTools: false` for `dev__critic`; `true` for `dev__builder` and `dev__verifier`). Without subagent dispatch, run each role in clean sequential turns.
