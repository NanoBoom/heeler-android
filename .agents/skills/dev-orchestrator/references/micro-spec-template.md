# Boundary Design Memo Template (strictly <= 45 lines)

> Optional on-demand artifact produced by a fresh read-only `dev__critic` ONLY for multi-subsystem designs or 2-round circuit-breaker redesigns. Keep it short and concrete — never invent speculative type hierarchies or extra layers. (A `dev__critic` instance that authors this memo must NOT review the resulting diff.)

- **Goal**: one sentence describing the observable capability or root-cause fix.
- **First principles & eliminable work**: what is the minimal core problem, and what layer, branch, or duplicate path can be deleted outright?
- **Scope**:
  - In-Scope paths: `...`
  - Out-of-Scope paths: `...`
- **Examples**:
  - Satisfying: `...`
  - Near miss (plausible on surface, actually wrong): `...`
- **Seams under test (locked for `/dev:tdd` & `dev__builder`)**:
  - `<public seam>`: catches `...` / misses `...`

| INV ID | Explicit invariant / state transition | Guard (type / constructor / atomic op) | Failure boundary (Fail-Open / Fail-Closed) | Verification (Unit / VirtualClock / Fuzz-PBT / Real-Infra) |
|--------|---------------------------------------|----------------------------------------|--------------------------------------------|------------------------------------------------------------|
| INV-1  | ...                                   | ...                                    | ...                                        | ...                                                        |
| INV-2  | ...                                   | ...                                    | ...                                        | ...                                                        |

- **Complexity & subtraction budget**: avoid new public types/flags unless justified; duplicate paths to unify/delete: `<paths>`.
- **Acceptance criteria (locked before coding)**:
  - [ ] `AC-1`: ...
  - [ ] `AC-2`: ...
  - [ ] Mechanical gate: `verify-slice.sh` green (respecting repo checks & coverage; `--real-infra` via `.agents/verify-project.sh` if infra paths touched).
  - [ ] Environment split: Offline-local provable items vs Real-Infra required items.
