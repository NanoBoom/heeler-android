# Wishful-Empirical V4 Executable Playbook

> Companion to `wishful-empirical/SKILL.md` (in this skill's directory). Orthogonal to `/dev:dev-orchestrator`: focuses strictly on executable exploration, fitness harnesses, modern empirical tools, and harness pruning across any language stack.

---

## 1. Executable Wish Loop & Fitness Harness Template

Before optimizing or simplifying, lock a **single-command Fitness Harness** and an explicit budget (max rounds `N`, max files `M`, sample count `>= 6`):

```bash
# 1) Freeze baseline on the base ref
<equivalence-test-command>
# Example (Go):
go test -bench=BenchmarkTarget -benchmem -run='^$' -count=6 ./pkg/target/... > /tmp/bench_old.txt
# Example (CLI / any language):
# hyperfine --warmup 3 --runs 10 --export-json /tmp/bench_old.json '<baseline-cmd>'

# 2) Test competing hypotheses in isolated linked git worktrees (Hypothesis A vs Hypothesis B)
#    e.g., A = eliminate redundant parse/copy; B = precompiled read-only lookup table
git worktree add ../wt-hyp-a -b exp/hyp-a
# Run inside ../wt-hyp-a:
<equivalence-test-command>
go test -bench=BenchmarkTarget -benchmem -run='^$' -count=6 ./pkg/target/... > /tmp/bench_new.txt
benchstat /tmp/bench_old.txt /tmp/bench_new.txt

# 3) Safe discard rule: if equivalence fails OR speedup misses pre-registered statistical threshold (e.g. p >= 0.05),
#    remove the isolated worktree cleanly (never run destructive `git checkout -- .` on a dirty shared tree)
git worktree remove --force ../wt-hyp-a && git branch -D exp/hyp-a
```

- **`make this 100x faster`**: decompose cold and hot paths (decode / compute / lock / I/O / render), name components that would not change the conclusion even if reduced to zero, then challenge why repeated work exists at all. If the goal is physically unreachable, report measured speedup distribution, rerun command, and remaining lower bound.
- **`delete half the codebase without breaking anything`**: inventory callers, legacy data formats, defaults, and error semantics -> identify duplicate responsibilities or dead compatibility branches -> produce one independently revertible deletion patch -> run old and new implementations on identical contract fixtures -> report net handwritten lines removed, kept branches with rationale, and unverified behavior.

---

## 2. Modern Stack Empirical Arsenal

### 2.1 Deterministic virtual-clock concurrency (zero `sleep`, zero flake)
- **Go 1.26+**: `testing/synctest` (`synctest.Test` + `synctest.Wait`) to drive timers, backoff, cancellation, and leak checks deterministically in milliseconds.
- **TypeScript / JavaScript**: Vitest/Jest fake timers (`vi.useFakeTimers()` + `vi.advanceTimersByTimeAsync(...)`).
- **Python**: `freezegun` / `trio.testing.MockClock` / `asyncio` virtual clock.
- **Rust**: `tokio::time::pause()` + `tokio::time::advance(...)`.

### 2.2 Coverage-guided fuzzing & property tests (`turn every bug into a property test`)
- Mine fix history (`git log` / regression tests) -> extract domain **Property** (idempotency, conservation, monotonicity, round-trip, state-machine invariant) + valid **Input Generator** + independent **Oracle**.
- Verify the property fails on pre-fix (or reversed-mutant) code and passes on fixed code; preserve minimal failing input and seed.
- Stack tools: `go test -fuzz=FuzzX -fuzztime=30s`, `fast-check`, `Hypothesis`, `proptest` / `cargo-fuzz`. Explain any bug class better served by deterministic integration/real-infra tests.

### 2.3 Diff-scoped mutation testing
- Run `scripts/verify-slice.sh --mutate --diff-base HEAD <targets>`:
  - **Go**: `gremlins unleash --diff HEAD` (`go install github.com/go-gremlins/gremlins/cmd/gremlins@latest`)
  - **JS/TS**: `stryker run --mutate <changed-files>` (`npm i -D @stryker-mutator/core`)
  - **Python**: `mutmut run --paths-to-mutate <changed-files>` (`uv tool install mutmut`)
  - **Rust**: `cargo mutants --in-diff` (`cargo install cargo-mutants`)
- Every surviving mutant covering a real invariant must be killed by stronger behavioral assertions.

### 2.4 `be empirical` & `prove empirically`
- **`be empirical`** (unknown root cause): list `>= 2` competing hypotheses -> run the **cheapest observation** that cleanly separates them -> report raw observations, eliminated hypotheses, and the resulting next step.
- **`prove empirically`** (verify a claim): **pre-register** fixed inputs, sample count, and pass criterion *before* running -> compare against baseline -> deliver exact commands, raw measurements, run-to-run variance, and the **narrowest conclusion** the data supports.

---

## 3. Requirement Sharpening When Intent Is Ambiguous

Delegate each stage to its standalone skill:
1. **`i lack the vocabulary`**: anchor three things first — one liked example, one disliked example, and their observable difference.
2. **`/dev:reframe`**: inspect raw traces/logs/code, teach 8-12 ranked domain terms and neighboring fields, and rewrite the request accurately.
3. **`/dev:sharpen`**: specify raw evidence, specialist methods/tools, and an independent falsifiable check; route decidable choices to experiments and product trade-offs to the user.
4. **`/dev:in-your-own-words`**: restate goal and outcome with **1 satisfying example + 1 near-miss counterexample**; use **`/dev:grilling`** to resolve remaining design-tree branches before writing specs or code.

---

## 4. Five High-Leverage Engineering Wishes

| Direction | Falsifiable acceptance target |
|-----------|-------------------------------|
| **1. Unrepresentable illegal states** | Enumerate states and transitions; block invalid states at compile/type construction time with rejected examples, and attack legacy JSON/DB deserialization entry points for counterexamples. |
| **2. Demonstrable crash recovery** | Kill/fail at every persistence and side-effect boundary; verify restart converges to one clean run; output fault matrix and shortest trace causing duplication or omission. |
| **3. Core decoupled from infra** | Run all core business rules offline, DB-free, under a fixed clock via consumer-defined DIP interfaces; diff outputs/amounts/rounding item-for-item against the existing entry point. |
| **4. Historical-data migration safety** | Run migrations twice consecutively across all supported historical versions; verify idempotency, counts, and fields, or deliver the first lossy counterexample. |
| **5. Predictable capacity ceilings** | Scale input 10x and 100x under a fixed peak-memory budget; derive growth terms first, measure memory/throughput/integrity curves, and name the first input that breaks the budget. |

---

## 5. Ratchet-to-Harness & Evidence-Driven Harness Pruning Protocol

### 5.1 Ratchet-to-Harness (mechanize every P0/P1 escape)
Use **`/dev:correct`** and **`/dev:retro`** to escalate recurring escapes into code in priority order — never merely add prose to `AGENTS.md`:
1. Architecture / single source of truth / compile-time types & constructor invariants;
2. Lint, CI, or architecture consistency tests (dependency DAG, forbidden symbols, agent/skill parity);
3. Mechanical slice gate checks (`verify-slice.sh` / `.agents/verify-project.sh`);
4. Virtual-clock (`synctest`) or fuzz/property regression tests (via `dev__verifier`).

Pair with **`/dev:no-prose`** to delete superseded prose once enforcing checks exist and pass against a real violation.

### 5.2 Stratified + Continuous-Evolution Harness Benchmark (Fixed Mechanical Gate)
To prevent harness bloat and measure true orchestration lift:
1. **Fix the mechanical gate `G`** across all compared arms (`C1` minimal + `G`, `M` minimal + 1 blind critic + `G`, current harness + `G`, candidate harness + `G`) so orchestration gains are never confounded with script upgrades.
2. **Stratified Dev vs Frozen Held-Out Split**: cover low-risk local fixes, cross-module contract changes, high-risk concurrency/state/migration invariants, and simplification/perf tasks with **hidden adversarial oracles** kept outside agent workspaces. Tune only on Dev; verify on Held-Out.
3. **Continuous Evolution Track**: run 5–7 sequential iterations (feature, bugfix, legacy compat, perf, concurrency, deprecated-feature deletion) on the *same* evolving codebase per arm, tracking cumulative hidden pass rate, regressions, net LOC, AST cyclomatic complexity, and public symbol growth.
4. **Objective scoring first**: prefer executable hidden pass rates, AST complexity metrics, and wall-clock/call costs over LLM-as-Judge (if using a judge for maintainability, compare anonymized raw diffs pairwise without agent prose reports). Delete any rule or role that fails to justify its complexity cost.
