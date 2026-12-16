#!/usr/bin/python3
"""Checks the Usage a Herdr TUI test host serves, read as the app reads it:
the Heeler plugin's root from herdr's plugin list, then the script
AgentUsageProbe.script builds (no cached config directory, no launcher) run
by /bin/sh -s in an SSH session's environment, first without and then with
--claude-limits, each until the plugin's workers finish. Fails unless
Claude Code, Codex and Antigravity have Token Usage on each of the 30 days
with the totals usage-fixture.py wrote and an estimated cost, and the Usage
Limits ./cli answers. Run as heeler in the container:

  docker exec -u heeler heeler-android-herdr /opt/testhost/check-usage.py [ZONE]

ZONE is the --tz the app sends (default UTC).
"""
import datetime
import json
import subprocess
import sys
import time
import uuid

ZONE = sys.argv[1] if len(sys.argv) > 1 else "UTC"
PATH_EXPORT = ('export PATH="$HOME/.local/bin:${MISE_DATA_DIR:-${XDG_DATA_HOME:-$HOME/.local/share}/mise}/shims:'
               '$HOME/.linuxbrew/bin:$HOME/.cargo/bin:$HOME/.bun/bin:/opt/homebrew/bin:/usr/local/bin:'
               '/home/linuxbrew/.linuxbrew/bin:$PATH"')
SSH_ENV = {"HOME": "/home/heeler", "USER": "heeler", "LOGNAME": "heeler", "SHELL": "/bin/bash",
           "PATH": "/usr/local/bin:/usr/bin:/bin:/usr/games"}
# Per program: window id -> (percent used, duration in minutes, hours until reset), as ./cli answers.
LIMITS = {
    "claude": ({"fiveHour": (12, 300, 2), "sevenDay": (30, 10080, 72)}, "max 5x"),
    "codex": ({"primary": (22, 300, 2), "secondary": (57, 10080, 72)}, "plus"),
    "agy": ({"agy:gemini_5h": (9, 300, 2), "agy:gemini_weekly": (36, 10080, 72),
             "agy:claude_gpt_5h": (4, 300, 2), "agy:claude_gpt_weekly": (18, 10080, 72)}, None),
}


def plugin_root():
    listing = json.loads(subprocess.run(["herdr", "plugin", "list", "--json"], capture_output=True, text=True,
                                        check=True, env=SSH_ENV | {"PATH": "/usr/local/bin:/usr/bin:/bin"}).stdout)
    return next(p["plugin_root"] for p in listing["result"]["plugins"] if p["plugin_id"] == "heeler" and p["enabled"])


def probe(root, claude_limits):
    """One read, as AgentUsageProbe.script writes it."""
    nonce = str(uuid.uuid4()).upper()
    flags = " --claude-limits" if claude_limits else ""
    script = f"""export LC_ALL=C
(
  printf '%s\\n' '__HEELER_USAGE_BEGIN_{nonce}'
  {PATH_EXPORT}
  usage_read() {{
    config=$(herdr plugin config-dir heeler) || return $?
    case "$config" in /*) ;; *) return 1 ;; esac
    export HERDR_PLUGIN_CONFIG_DIR="$config"
    if ! IFS= read -r node < "$config/runtime-node"; then
      printf '%s' '{{"version":1,"runtime":"missing"}}'
      return 0
    fi
    case "$node" in
      /*) ;;
      *) printf '%s' '{{"version":1,"runtime":"missing"}}'; return 0 ;;
    esac
    "$node" '{root}/src/usage-query.js' --tz '{ZONE}'{flags}
    result=$?
    case "$result" in
      126|127) printf '%s' '{{"version":1,"runtime":"missing"}}'; return 0 ;;
      *) return "$result" ;;
    esac
  }}
  usage_read
  result=$?
  printf '\\n%s:%s\\n' '__HEELER_USAGE_END_{nonce}' "$result"
  if [ -n "$HERDR_PLUGIN_CONFIG_DIR" ]; then printf '%s:%s\\n' '__HEELER_USAGE_DIR_{nonce}' "$HERDR_PLUGIN_CONFIG_DIR"; fi
) | head -c 1048576
"""
    out = subprocess.run(["/bin/sh", "-s"], input=script, capture_output=True, text=True, env=SSH_ENV,
                         timeout=10, cwd="/home/heeler").stdout
    body = out.split(f"__HEELER_USAGE_BEGIN_{nonce}\n", 1)[1].split(f"\n__HEELER_USAGE_END_{nonce}:", 1)
    assert body[1].startswith("0\n"), f"usage-query exited {body[1].split()[0]}"
    return json.loads(body[0])


def settled(root, claude_limits):
    for _ in range(120):
        report = probe(root, claude_limits)
        if not report.get("refreshing"):
            return report
        time.sleep(0.5)
    sys.exit("the plugin's workers did not finish in 60 s")


def check_limits(program, reading, now):
    windows, plan = LIMITS[program]
    assert reading["state"] == "ok" and reading["source"] == "service", (program, reading)
    assert reading.get("plan") == plan, (program, reading.get("plan"))
    seen = {w["id"]: w for w in reading["windows"]}
    assert set(seen) == set(windows), (program, sorted(seen))
    parts = []
    for ident, (used, minutes, hours) in windows.items():
        window = seen[ident]
        left = (datetime.datetime.fromisoformat(window["resetsAt"]).timestamp() - now) / 3600
        assert window["usedPercent"] == used and window["durationMinutes"] == minutes, (program, window)
        assert hours - 0.1 < left <= hours, (program, ident, left)
        parts.append(f"{window.get('label', ident)} {used}% resets in {left:.1f} h")
    return f"plan {plan}: " + ", ".join(parts) if plan else ", ".join(parts)


def main():
    expected = json.loads(subprocess.run(["/opt/testhost/usage-fixture.py", "--totals"], capture_output=True,
                                         text=True, check=True).stdout)
    root = plugin_root()
    print(f"plugin root {root}, --tz {ZONE}")
    without = settled(root, False)
    assert without["programs"][0]["program"] == "claude"
    claude = next(p for p in without["programs"] if p["program"] == "claude")
    assert claude["usageLimits"] == {"state": "disabled"}, claude["usageLimits"]
    report = settled(root, True)
    now = time.time()
    assert report["scan"]["state"] == "complete", report["scan"]
    for program in report["programs"]:
        name = program["program"]
        if name not in expected:
            assert program["tokenUsage"]["state"] == "noData", (name, program["tokenUsage"]["state"])
            continue
        usage = program["tokenUsage"]
        assert usage["state"] == "ok", (name, usage)
        month = usage["totals"]["last30Days"]
        assert month["tokens"] == expected[name]["tokens"], (name, month["tokens"], expected[name]["tokens"])
        assert month["unpricedTokens"] == expected[name]["unpricedTokens"], (name, month["unpricedTokens"])
        days = usage["daily"]
        assert len(days) == 30 and all(d["tokens"]["total"] > 0 and d["estimatedCostUSD"] > 0 for d in days), name
        costs = [d["estimatedCostUSD"] for d in days]
        spike = max(range(30), key=costs.__getitem__)
        print(f"{program['displayName']}: 30 days {month['tokens']['total']:,} tokens, ${month['estimatedCostUSD']:,.2f}"
              f" estimated, {month['unpricedTokens']:,} unpriced; daily ${min(costs):,.0f} to ${max(costs):,.0f},"
              f" peak {days[spike]['date']}; models {', '.join(m['model'] for m in month['models'])}")
        without_limits = next(p for p in without["programs"] if p["program"] == name)["usageLimits"]
        if name != "claude":
            check_limits(name, without_limits, now)
        print("  Usage Limits " + check_limits(name, program["usageLimits"], now))
    print("ok")


if __name__ == "__main__":
    main()
