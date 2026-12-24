# Deep Module Vocabulary

Consistent architecture vocabulary used by `/dev:improve-codebase-architecture` and `dev__critic`. Use these exact terms instead of fuzzy substitutes (`component`, `service`, `unit`, `API`, `boundary`).

## Glossary

- **Module**: anything with an interface and an implementation (function, class, package, or vertical slice).
- **Interface**: everything a caller must know to use the module correctly — signature, invariants, ordering rules, error modes, configuration, and performance traits.
- **Implementation**: internal code hidden behind the interface.
- **Depth**: leverage at the interface — behavior exercised per unit of interface learned. **Deep** = small interface, substantial hidden behavior. **Shallow** = interface nearly as complex as implementation.
- **Seam**: location where a module's interface lives, allowing behavior to be observed or substituted without editing callers.
- **Adapter**: concrete thing satisfying an interface at a seam (describes *role*, e.g., HTTP client vs. in-memory fake).
- **Leverage**: caller benefit from depth — one interface pays back across many call sites and tests.
- **Locality**: maintainer benefit from depth — change, bugs, knowledge, and verification stay concentrated in one place.

## Principles

- **Depth is an interface property**, not line count. Internal helpers stay private behind the external seam.
- **The deletion test**: if deleting a module makes complexity vanish, it was a pass-through; if complexity reappears across N callers, it earns its keep.
- **The interface is the test surface**: callers and tests cross the same seam.
- **One adapter = hypothetical seam; two adapters = real seam.**

## Design It Twice (Parallel Interface Exploration)

When exploring alternative interfaces for a chosen deepening candidate:
1. Dispatch 2–3 fresh read-only `dev__critic` instances in parallel, each instructed to propose a radically different interface shape for the same requirements (never letting them see each other's drafts).
2. Compare drafts side by side on **depth**, **locality**, **seam placement**, and **test surface simplicity**.
3. Pick the simplest deep interface before dispatching `dev__builder`.
