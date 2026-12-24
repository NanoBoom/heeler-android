---
name: handoff
description: "Write a redacted, timestamped handoff summary to the OS temp directory (with artifact links and suggested skills) for a fresh session. Use for /handoff or only when the user asks to hand off, pause/transfer context, or prepare a summary for a new window or agent."
argument-hint: "What will the next session be used for?"
---

# Handoff

Write a handoff document summarizing the current conversation so a fresh agent can continue the work without replaying the full transcript.

1. Save to the user's OS temp directory (`$TMPDIR`, else `/tmp`; `%TEMP%` on Windows) — never inside the repository workspace. Report the absolute path.
2. Start with the current date and time, plus a staleness notice telling the next agent that every claim was true then and may have moved on (verify branches, worktrees, PRs, issues, and workspace state before acting).
3. Include:
   - **Goal & current status**: what is done, what is in progress, what is blocked, and the concrete next step.
   - **Key decisions & constraints**: settled choices, locked test seams, and rejected approaches (one line each).
   - **Suggested skills**: name the relevant `/dev:<skill>` skills (e.g., `/dev:tdd`, `/dev:dev-orchestrator`, `/dev:create-verification-skill`, `/dev:retro`) the next agent should load.
4. Reference existing artifacts (specs, tickets, ADRs, issues, commits, diffs) by path or URL instead of duplicating their content.
5. Redact sensitive information (API keys, tokens, passwords, credentials, PII).
6. If the user passed focus arguments, tailor the handoff document to what the next session will focus on.
