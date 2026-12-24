---
name: create-verification-skill
description: "Generate and prove a project-local verify-<app> skill (.agents/skills/ or .claude/skills/) that launches and drives the real app end to end. Use for /create-verification-skill or when asked to create a reusable E2E verification/control skill for a repo."
---

# Create a Verification Skill

Every serious project needs a scripted way to drive the real app and prove behavior: launch it, exercise a feature like a real user, and capture surviving evidence. The generated skill is read cold, mid-task, by an agent that has never seen the app.

## 1. Interview the repo, not the user

Answer from the codebase and ask the user only what cannot be observed:

- **Surface**: web UI, CLI/TUI, desktop app, API, mobile app, or library? Pick the primary surface and note any others.
- **Run**: documented local start command (scripts, Makefile, README), ports, env vars, seed data, and auth.
- **Drive**: existing harnesses first (Playwright/Cypress, expect/PTY helpers, curl-able endpoints, debug ports) before choosing generic recipes (browser/CDP, tmux/PTY, HTTP).
- **Observe**: screenshots, ARIA snapshots, terminal transcripts, response bodies, logs, exit codes, DB state.
- **Isolate**: whether two instances can run side by side (ports, data dirs, profiles). If not, state clearly to refuse double-driving a shared instance.

If the checkout does not build or start as-is, fix or report that first. Mark any temporary verification scaffolding clearly and remove it during cleanup.

## 2. Generate the project-local skill

Choose `<skills-dir>` matching the target repository's harness convention: default to **`.agents/skills/`** (portable across AGY/Codex/Pi/`skills.sh`), or **`.claude/skills/`** if the repo uses Claude Code project skills. Write `<skills-dir>/verify-<app>/SKILL.md` with YAML frontmatter (`name: verify-<app>` and a `description` naming the app, surface, and trigger) and grounded sections (no placeholders left):

- **Launch**: exact start command reaching a *usable* state from an empty data dir (including migrations and seed data), readiness signal, and teardown. For short-lived CLIs/TUIs, build once and run each drive in an isolated PTY/tmux session.
- **Doctor**: one read-only health check confirming process up, right build/version, owned port, and valid auth.
- **Drive**: real selectors, routes, prompts, and commands from this repo — prefer stable handles (ARIA labels, data attributes, JSON output flags) over coordinates or fragile DOM paths.
- **Evidence**: what to capture and where it survives. Enforce real user paths (not internal setters or test-only endpoints), action + resulting state, and side effects (files, DB rows, emitted events). Mocks only at real production boundaries. Observe what dry-run/test modes actually skip instead of trusting their names.
- **Cleanup**: tear down only instances started by this run (never kill by global process name). Remove scratch state while **preserving** proof artifacts in the named path.
- **Helpers**: show exact invocations for every executable helper script shipped alongside the skill.

When the repo also uses `.agents/verify-project.sh`, note how `dev__verifier` can invoke this verification skill or its helper script for `--real-infra` checks.

## 3. Seed the feature map

Create `<skills-dir>/verify-<app>/features/README.md` plus files for the top 3–5 user-facing features (routes, commands, menus, or docs), following [references/feature-map-example/](references/feature-map-example/). Each feature file uses exactly four H2s: `Sub-features`, `How to get to it (user POV)`, `Driving it with <harness>`, and `Gotchas`. Never weaken a journey when seed data lacks a precondition — record the gap in `Gotchas` and report the failure.

## 4. Prove the generated skill before handing it over

Execute the generated instructions end-to-end once: launch → doctor → drive **one** mapped feature → capture evidence → clean up → confirm proof artifacts still exist after cleanup. Run cleanup after failed attempts too so processes and ports are never stranded. A skill never executed is a draft, not a deliverable. If proven against a stand-in (container vs. fresh VM, local vs. remote stack), list every unverified step the stand-in bypassed.

## 5. Keep the map honest

Update `<skills-dir>/verify-<app>/features/`, `Doctor`, and helper commands in the same change whenever user-facing routes, flags, or baseline preconditions change.
