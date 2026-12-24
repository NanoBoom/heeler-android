---
name: to-spec
description: "Synthesize the current discussion into a formal spec with locked public test seams (saved to .agents/specs/ or an issue tracker), without re-interviewing. Use for /to-spec or only when the user explicitly asks to turn the conversation into a written spec."
---

# To Spec

Synthesize the current conversation context and codebase understanding into a formal specification. Do NOT interview the user again; synthesize what has already been discussed.

## Process

1. Explore the repo to verify the current state of the codebase if you have not already. Read `GLOSSARY.md`, relevant ADRs under `docs/adr/`, and `.agents/project-invariants.md` when present, and use the project's domain vocabulary throughout.
2. Sketch the **test seams** where the feature will be verified so `/dev:tdd` and `dev__builder` can consume them directly. Prefer existing public seams over new ones, use the highest seam possible, and keep the count minimal (ideally one). For each proposed seam, write one line stating what it catches and what it misses. Confirm those seams with the user before finalizing.
3. Write the spec using the template below and publish it to the requested destination:
   - **Local Markdown (default)**: `.agents/specs/<feature-slug>.md` (or a user-specified path).
   - **Issue tracker (when requested)**: GitHub, GitLab, Linear, or another configured tracker (applying the `ready-for-agent` label if supported).

## Spec Template

```markdown
## Problem Statement

The problem the user is facing, from the user's perspective.

## Solution

The solution to the problem, from the user's perspective.

## User Stories

A thorough, numbered list of user stories:

1. As an <actor>, I want <feature>, so that <benefit>.

## Implementation Decisions

- Modules to build or modify and the interfaces that change
- Technical clarifications, architectural decisions, schema changes, API contracts, and key interactions

Avoid fragile file paths or large code snippets. Exception: when a prototype produced a concise decision-rich shape (state machine, reducer, schema, or type), inline only that core shape and note that it came from a prototype.

## Testing Decisions

- **Seams under test**: each confirmed public seam, with what it catches and what it misses
- What makes a good test here (observable behavior through public seams, never implementation details)
- Prior art (similar tests in the codebase)

## Out of Scope

What this spec explicitly does not cover.

## Further Notes

Any additional context, risk triggers (for `dev__critic` blind review / `dev__verifier` probes), or open follow-ups.
```
