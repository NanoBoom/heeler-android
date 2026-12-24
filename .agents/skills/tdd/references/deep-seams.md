# Deep Modules and Seams

Shared vocabulary for designing testable public interfaces and placing test seams cleanly. Use these exact terms instead of fuzzy substitutes.

## Glossary

- **Module**: anything with an interface and an implementation (function, class, package, or vertical slice).
- **Interface**: everything a caller must know to use the module correctly — signature, invariants, ordering constraints, error modes, configuration, and performance traits.
- **Implementation**: the internal body hidden behind the interface.
- **Depth**: leverage at the interface — how much behavior a caller or test exercises per unit of interface learned. **Deep** = small interface, substantial hidden behavior. **Shallow** = interface nearly as complex as implementation (avoid).
- **Seam**: the location where a module's interface lives — where behavior can be observed or substituted without editing callers.
- **Adapter**: a concrete implementation that satisfies an interface at a seam (describes *role*, e.g., Postgres adapter vs. in-memory fake).
- **Leverage**: benefit to callers — one small interface pays back across many call sites and tests.
- **Locality**: benefit to maintainers — change, bugs, knowledge, and verification concentrate in one place.

## Deep vs. Shallow

```text
DEEP MODULE (preferred)          SHALLOW MODULE (avoid)
+------------------------+       +----------------------------------+
|    Small Interface     |       |         Large Interface          |
+------------------------+       +----------------------------------+
|                        |       |       Thin Implementation        |
|  Deep Implementation   |       +----------------------------------+
|                        |
+------------------------+
```

## Core Principles

1. **Depth is a property of the interface**, not line count. Internal helpers stay private behind the external seam.
2. **The deletion test**: imagine deleting the module. If complexity vanishes, it was a pass-through. If complexity reappears across N callers, it earns its keep.
3. **The interface is the test surface**: callers and tests cross the same seam. If you feel forced to test *past* the interface, the module shape is likely wrong.
4. **One adapter = hypothetical seam; two adapters = real seam.** Introduce a seam only when something genuinely varies across it (e.g., prod client vs. deterministic test fake).

## Designing for Testability

- Accept dependencies rather than constructing them internally.
- Return values instead of mutating hidden global state when practical.
- Minimize surface area: fewer methods and simpler parameters yield fewer, tougher tests.
