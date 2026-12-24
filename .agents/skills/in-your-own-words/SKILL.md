---
name: in-your-own-words
description: "Restate the user's goals, problem, assumptions, and satisfying/near-miss examples in plain language before acting. Use for /in-your-own-words or when the user asks you to paraphrase, repeat back, or confirm your understanding of a request before coding."
---

# In Your Own Words

Restate in plain language what you believe the user's goals are and what problem they are trying to solve before editing code or executing a multi-step plan.

1. Summarize the core goal, constraints, and non-goals in everyday words grounded in the user's message and inspected repo context (not a verbatim echo).
2. Flag any assumption that could cause wasted rework if wrong.
3. When ambiguity affects observable behavior, include **1 satisfying example** (clearly matches intent) and **1 near-miss counterexample** (plausible on the surface, actually wrong in intent).
4. Stop and wait for confirmation or correction before making changes.
