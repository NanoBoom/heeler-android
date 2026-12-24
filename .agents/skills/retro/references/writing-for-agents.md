# Writing for Agents

Compact style guide for any agent-consumed document (`AGENTS.md`, `CLAUDE.md`, `CODING_STANDARDS.md`, skills, and disclosed reference docs).

## Context Pointers

A **context pointer** (a skill `description`, a line in `AGENTS.md`) lives in always-loaded context and triggers loading out-of-context material.
- Front-load the **leading word** that triggers recall.
- Encode one trigger per distinct branch; collapse synonyms.
- Cut identity statements the target body already carries.

## Context Load vs. Cognitive Load

- **Context load**: tokens paid on every turn for always-loaded text.
- **Cognitive load**: human cost of knowing which document exists and when to invoke it.

Keep always-on files thin by disclosing branch-specific detail behind context pointers; spend cognitive load where human judgment matters.

## Information Hierarchy & Progressive Disclosure

1. **In-file steps**: ordered actions performed every run (primary tier).
2. **In-file reference**: flat peer rules consulted on demand.
3. **Disclosed reference**: separate file loaded only when its branch triggers.

Co-locate each concept's definition, rules, and caveats under one heading. Split documents only across real context boundaries (or when later steps tempt rushing the current step).

## Completion Criteria

Make every step's done-condition **checkable and exhaustive** (e.g., "every modified module accounted for", not "understanding reached") so agents leave no gaps under post-completion pull.

## Leading Words & Positive Phrasing

- Pick compact, pretrained **leading words** (*tight*, *red*, *seam*, *relentless*) to anchor behavior in fewer tokens than repeated prose sentences.
- Prefer **positive targets** over prohibitions ("write one-line comments" rather than "don't write essays"). Pair unavoidable hard prohibitions with the positive alternative.

## Single Source of Truth & Pruning

- Keep each meaning in **one authoritative place**; never cache information already cheap to lookup in the environment (`package.json`, directory layout, `--help`).
- Hunt **no-ops** sentence by sentence: delete instructions the model already obeys by default, and delete stale sediment rather than trimming around it.
