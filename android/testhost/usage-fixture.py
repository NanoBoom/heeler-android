#!/usr/bin/python3
"""Writes 30 days of Token Usage where the Heeler plugin's scanners read it:
Claude Code transcripts (~/.claude/projects), Codex rollouts
(~/.codex/sessions) and Antigravity CLI transcripts
(~/.gemini/antigravity-cli/brain), in each program's own format, plus the
sign-in record Claude Code keeps in ~/.claude.json (its plan tier). Runs as
heeler at each start of the test host (setup-user.sh).

Every token count comes from SEED alone; only the timestamps follow the
clock. Day k (0 today, 29 the oldest) is written in the 5 minutes before the
start time minus k days, so any time zone shows a figure on each of the 30
days, unless the host started within 5 minutes after its midnight. Day
SPIKE is about four times as heavy as the others. About 2% of the tokens
name a model outside the plugin's pricing.json, so the report has unpriced
tokens.

usage: usage-fixture.py           write the files
       usage-fixture.py --totals  print each program's 30-day totals as the
                                  plugin reports them, and write nothing
"""
import datetime
import json
import os
import random
import sys
import uuid

SEED = 20261216
DAYS = 30
SPIKE = 3
HOME = os.environ["HOME"]
DIRECTORIES = [os.path.join(HOME, name) for name in ("api-server", "mobile-app", "infra")]
# Entries a day before the day's factor (0.55 to 1.45, and 4 on day SPIKE).
ENTRIES = {"claude": 600, "codex": 450, "agy": 330}
# (model, weight). Antigravity names its model as its picker shows it; the
# plugin turns "Gemini 4 Neon (High)" into gemini-4-neon.
MODELS = {
    "claude": [("claude-opus-5-5", 70), ("claude-sonnet-5-5", 22), ("claude-haiku-5-5", 6), ("claude-opus-6", 2)],
    "codex": [("gpt-5.5", 75), ("gpt-5.3-codex", 23), ("gpt-5.7-codex", 2)],
    "agy": [("Gemini 4 Neon (High)", 60), ("Gemini 3.5 Flash", 25), ("Claude Sonnet 5.5 (Thinking)", 13),
            ("Gemini 5 Pro (High)", 2)],
}
UNPRICED = {"claude-opus-6", "gpt-5.7-codex", "Gemini 5 Pro (High)"}
PROMPTS = ["Fix the failing test in the sync module", "Add pagination to the list endpoint",
           "Why does the build time out on CI?", "Refactor the settings screen", "Review this diff",
           "Write a migration for the new column", "Update the deploy script for the new region"]


def iso(seconds):
    return datetime.datetime.fromtimestamp(seconds, datetime.timezone.utc).isoformat(
        timespec="milliseconds").replace("+00:00", "Z")


def ident(rng):
    return str(uuid.UUID(int=rng.getrandbits(128), version=4))


def call(program, rng):
    """One model request's usage: (fields as the program writes them, tokens
    as the plugin counts them)."""
    if program == "claude":
        write_1h = rng.randint(4_000, 30_000) if rng.random() < 0.2 else 0
        raw = {"input_tokens": rng.randint(2, 60), "cache_read_input_tokens": rng.randint(60_000, 600_000),
               "write_5m": rng.randint(500, 24_000), "write_1h": write_1h, "output_tokens": rng.randint(300, 9_000)}
        tokens = {"input": raw["input_tokens"], "cacheRead": raw["cache_read_input_tokens"],
                  "cacheWrite": raw["write_5m"] + write_1h, "output": raw["output_tokens"], "reasoning": 0}
    elif program == "codex":
        total_input = rng.randint(40_000, 260_000)
        cached = total_input * rng.randint(80, 96) // 100
        output = rng.randint(400, 12_000)
        raw = {"input_tokens": total_input, "cached_input_tokens": cached, "output_tokens": output,
               "reasoning_output_tokens": output * rng.randint(20, 70) // 100}
        tokens = {"input": total_input - cached, "cacheRead": cached, "cacheWrite": 0, "output": output,
                  "reasoning": raw["reasoning_output_tokens"]}
    else:
        raw = {"input_tokens": rng.randint(3_000, 50_000), "cache_read_tokens": rng.randint(30_000, 400_000),
               "output_tokens": rng.randint(300, 7_000)}
        tokens = {"input": raw["input_tokens"], "cacheRead": raw["cache_read_tokens"], "cacheWrite": 0,
                  "output": raw["output_tokens"], "reasoning": 0}
    tokens["total"] = tokens["input"] + tokens["cacheRead"] + tokens["cacheWrite"] + tokens["output"]
    return raw, tokens


def sessions(program, day):
    """Day `day`'s sessions: lists of (seconds before the day's anchor, model,
    raw usage, tokens), oldest first, each in one directory."""
    rng = random.Random(f"{SEED}:{program}:{day}")
    factor = 4 if day == SPIKE else 0.55 + 0.9 * rng.random()
    count = round(ENTRIES[program] * factor)
    names, weights = zip(*MODELS[program])
    models = []
    for _ in range(count):
        # A model stays picked for a while, as a person's choice does.
        sticky = models and rng.random() < 0.9
        models.append(models[-1] if sticky else rng.choices(names, weights)[0])
    times = sorted((rng.randint(5, 300) for _ in range(count)), reverse=True)
    calls = [(before, model, *call(program, rng)) for before, model in zip(times, models)]
    cuts = sorted(rng.sample(range(1, count), rng.randint(2, 4)))
    return [(rng.choice(DIRECTORIES), calls[start:end]) for start, end in zip([0, *cuts], [*cuts, count])]


def totals():
    result = {}
    for program in ENTRIES:
        sums = {"input": 0, "cacheRead": 0, "cacheWrite": 0, "output": 0, "reasoning": 0, "total": 0}
        unpriced = 0
        for day in range(DAYS):
            for _, calls in sessions(program, day):
                for _, model, _, tokens in calls:
                    for key in sums:
                        sums[key] += tokens[key]
                    if model in UNPRICED:
                        unpriced += tokens["total"]
        result[program] = {"tokens": sums, "unpricedTokens": unpriced}
    return result


def write_lines(path, lines, mtime):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w") as f:
        for line in lines:
            f.write(json.dumps(line, separators=(",", ":")) + "\n")
    os.utime(path, (mtime, mtime))


def write_claude(rng, anchor, directory, calls):
    session = ident(rng)
    common = {"isSidechain": False, "userType": "external", "entrypoint": "cli", "cwd": directory,
              "sessionId": session, "version": "2.1.291", "gitBranch": "main"}
    first = anchor - calls[0][0] - 2
    parent = ident(rng)
    lines = [{"parentUuid": None, **common, "type": "user", "uuid": parent, "timestamp": iso(first),
              "message": {"role": "user", "content": rng.choice(PROMPTS)}, "permissionMode": "default"}]
    for index, (before, model, raw, _) in enumerate(calls):
        last = index == len(calls) - 1
        line = {"parentUuid": parent, **common, "type": "assistant", "uuid": ident(rng),
                "timestamp": iso(anchor - before), "requestId": "req_" + uuid.UUID(int=rng.getrandbits(128)).hex[:24],
                "message": {"model": model, "id": "msg_" + uuid.UUID(int=rng.getrandbits(128)).hex[:24],
                            "type": "message", "role": "assistant",
                            "content": [{"type": "text", "text": "Done." if last else "Working on it."}],
                            "stop_reason": "end_turn" if last else "tool_use", "stop_sequence": None,
                            "usage": {"input_tokens": raw["input_tokens"],
                                      "cache_creation_input_tokens": raw["write_5m"] + raw["write_1h"],
                                      "cache_read_input_tokens": raw["cache_read_input_tokens"],
                                      "cache_creation": {"ephemeral_5m_input_tokens": raw["write_5m"],
                                                         "ephemeral_1h_input_tokens": raw["write_1h"]},
                                      "output_tokens": raw["output_tokens"], "service_tier": "standard"}}}
        lines.append(line)
        parent = line["uuid"]
    key = "".join(c if c.isalnum() else "-" for c in directory)
    write_lines(os.path.join(HOME, ".claude", "projects", key, session + ".jsonl"), lines, anchor - calls[-1][0])


def write_codex(rng, anchor, directory, calls):
    thread = ident(rng)
    first = anchor - calls[0][0] - 2
    start = datetime.datetime.fromtimestamp(first, datetime.timezone.utc)
    lines = [{"timestamp": iso(first), "type": "session_meta", "payload": {
        "id": thread, "timestamp": iso(first), "cwd": directory, "originator": "codex_cli_rs",
        "cli_version": "0.77.0", "source": "cli", "model_provider": "openai"}}]
    total = {"input_tokens": 0, "cached_input_tokens": 0, "output_tokens": 0, "reasoning_output_tokens": 0}
    model = None
    for before, call_model, raw, _ in calls:
        at = iso(anchor - before)
        if call_model != model:
            model = call_model
            lines.append({"timestamp": at, "type": "turn_context", "payload": {
                "cwd": directory, "approval_policy": "on-request", "sandbox_policy": {"type": "workspace-write"},
                "model": model, "effort": "medium", "summary": "auto"}})
            lines.append({"timestamp": at, "type": "event_msg", "payload": {
                "type": "user_message", "message": rng.choice(PROMPTS), "images": []}})
        for key in total:
            total[key] += raw[key]
        lines.append({"timestamp": at, "type": "event_msg", "payload": {"type": "token_count", "info": {
            "total_token_usage": {**total, "total_tokens": total["input_tokens"] + total["output_tokens"]},
            "last_token_usage": {**raw, "total_tokens": raw["input_tokens"] + raw["output_tokens"]},
            "model_context_window": 258400}}})
    name = f"rollout-{start:%Y-%m-%dT%H-%M-%S}-{thread}.jsonl"
    write_lines(os.path.join(HOME, ".codex", "sessions", f"{start:%Y}", f"{start:%m}", f"{start:%d}", name),
                lines, anchor - calls[-1][0])


def write_agy(rng, anchor, directory, calls, history):
    conversation = ident(rng)
    first = anchor - calls[0][0] - 2
    lines = []
    model = None
    for before, call_model, raw, _ in calls:
        if call_model != model:
            # The picker's choice reaches the transcript as a setting change.
            lines.append({"step_index": len(lines), "type": "USER_INPUT", "created_at": iso(anchor - before - 1),
                          "content": f"<USER_REQUEST>\n{rng.choice(PROMPTS)}\n</USER_REQUEST>\n<USER_SETTINGS_CHANGE>\n"
                                     f"The user changed setting `Model Selection` from {model or 'None'} to {call_model}."
                                     " No need to comment on the setting change.\n</USER_SETTINGS_CHANGE>"})
            model = call_model
        lines.append({"step_index": len(lines), "type": "PLANNER_RESPONSE", "created_at": iso(anchor - before), **raw})
    root = os.path.join(HOME, ".gemini", "antigravity-cli")
    write_lines(os.path.join(root, "brain", conversation, ".system_generated", "logs", "transcript_full.jsonl"),
                lines, anchor - calls[-1][0])
    history.append({"conversationId": conversation, "workspace": directory, "timestamp": iso(first)})


def write(now):
    for day in range(DAYS):
        anchor = now - day * 86400
        for program in ENTRIES:
            rng = random.Random(f"{SEED}:{program}:{day}:files")
            history = []
            for directory, calls in sessions(program, day):
                if program == "claude":
                    write_claude(rng, anchor, directory, calls)
                elif program == "codex":
                    write_codex(rng, anchor, directory, calls)
                else:
                    write_agy(rng, anchor, directory, calls, history)
            if history:
                with open(os.path.join(HOME, ".gemini", "antigravity-cli", "history.jsonl"), "a") as f:
                    f.writelines(json.dumps(entry) + "\n" for entry in history)
    # Claude Code's sign-in record: the plan tier the plugin names (max 5x).
    with open(os.path.join(HOME, ".claude.json"), "w") as f:
        json.dump({"numStartups": 12, "hasCompletedOnboarding": True, "oauthAccount": {
            "accountUuid": "3f1d2c4b-5a6e-4f70-8a9b-0c1d2e3f4a5b", "emailAddress": "heeler@test-host",
            "organizationUuid": "7a6b5c4d-3e2f-4a1b-9c8d-7e6f5a4b3c2d", "organizationName": "heeler@test-host's Organization",
            "billingType": "stripe_subscription", "userRateLimitTier": "default_claude_max_5x"}}, f, indent=2)


if __name__ == "__main__":
    if sys.argv[1:] == ["--totals"]:
        print(json.dumps(totals(), indent=2))
    elif not sys.argv[1:]:
        write(int(datetime.datetime.now(datetime.timezone.utc).timestamp()))
    else:
        sys.exit(__doc__)
