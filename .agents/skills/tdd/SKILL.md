---
name: tdd
description: Test-driven development using vertical tracer-bullet slices at confirmed public seams. Use when building features or fixing bugs test-first, mentioning "red-green-refactor", or designing integration-style tests.
---

# Test-Driven Development

TDD is a tight **red → green** loop executed one vertical slice at a time. Consult every section before and during the loop, not after.

Read `GLOSSARY.md`, relevant ADRs under `docs/adr/`, and `.agents/project-invariants.md` when present so test names and interface vocabulary match the project's domain language and runtime constraints.

## What a good test is

Tests verify **observable behavior through public interfaces**, never implementation details. Code inside a module can change completely; good tests keep passing because they read like a specification ("user can checkout with valid cart") and assert against independent expected values.

- Examples of good vs. bad tests: [references/tests.md](references/tests.md)
- Boundary mocking rules: [references/mocking.md](references/mocking.md)
- Deep module & seam vocabulary: [references/deep-seams.md](references/deep-seams.md)

## Seams: where tests go

A **seam** is the public boundary where callers and tests observe behavior without reaching inside.

- **Standalone interactive mode**: Before writing any test, write down the candidate public seam(s) with a one-line note on what each catches and what it misses, and confirm them with the user. Do not write tests at an unconfirmed seam.
- **Orchestrated mode (`dev-orchestrator` → `dev__builder`)**: Test strictly at the seam(s) locked in `/dev:to-spec`, `/dev:to-tickets`, or `dev__critic`'s boundary design memo (or the existing public entry seam for isolated local fixes). If no clean public seam exists or a new seam must be introduced, stop and report `ESCALATE` rather than writing implementation-coupled tests.

When deciding how deep a module should be or where a seam belongs, consult [references/deep-seams.md](references/deep-seams.md) (`module`, `interface`, `depth`, `seam`, `adapter`, `leverage`, `locality`, and the deletion test).

## Anti-patterns

- **Implementation-coupled**: mocks internal collaborators, tests private methods, or checks state via a side channel (querying the database directly instead of reading through the public interface). Breaks on safe refactors.
- **Tautological**: expected value recomputes the production logic (`expect(add(a, b)).toBe(a + b)` or hand-mirrored math). Always derive expected values from an independent source of truth (known literal, worked example, or spec).
- **Mock drift**: a boundary mock returns or throws something the real dependency never would. Ground mocks in recorded responses, docs/types, or contract tests.
- **Horizontal slicing**: writing all tests upfront before any implementation. Bulk tests verify *imagined* behavior and lock in structure too early. Work in **vertical tracer-bullet slices**: one failing test → minimal implementation → repeat.

## Rules of the loop

1. **Red before green.** Write one failing test first, verify it fails for the right reason, then write only the minimal code to make it pass.
2. **One slice at a time.** One seam, one test, one minimal implementation per cycle.
3. **Refactoring is separate from Red → Green.** Leave structural cleanup and deduplication to the post-green review/remediation stage (`dev__critic` blind review + Occam ablation → `dev__builder` subtraction-first refactor guarded by the green seam tests). For critical invariants (concurrency, parsers, state machines), follow up with `dev__verifier` probes and `verify-slice.sh --mutate`.
