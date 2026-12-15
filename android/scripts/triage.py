#!/usr/bin/env python3
"""Summarize `swift build` errors by target, kind and symbol.

usage: triage.py BUILD_LOG [--files]
"""
import collections
import re
import sys

ERR = re.compile(r"^(?P<path>/[^:]+\.swift):(?P<line>\d+):\d+: error: (?P<msg>.*)$")
TARGET = re.compile(r"/(?:Sources|Tests)/(?P<target>[^/]+)/")


def kind(msg: str) -> str:
    for pat, label in [
        (r"no such module '([^']+)'", r"no such module \1"),
        (r"cannot find type '([^']+)' in scope", r"missing type \1"),
        (r"cannot find '([^']+)' in scope", r"missing symbol \1"),
        (r"has no member '([^']+)'", r"missing member \1"),
    ]:
        m = re.search(pat, msg)
        if m:
            return m.expand(label)
    return re.sub(r"'[^']*'", "'_'", msg)[:110]


def main() -> None:
    ansi = re.compile(r"\x1b\[[0-9;]*m")
    log = ansi.sub("", open(sys.argv[1], errors="replace").read()).splitlines()
    seen = set()
    by_target = collections.Counter()
    by_kind = collections.Counter()
    files = collections.Counter()
    for line in log:
        m = ERR.match(line)
        if not m or line in seen:
            continue
        seen.add(line)
        t = TARGET.search(m["path"])
        target = t["target"] if t else "?"
        by_target[target] += 1
        by_kind[f"{target}: {kind(m['msg'])}"] += 1
        files[m["path"].split("/Sources/", 1)[-1]] += 1
    print(f"unique errors: {len(seen)}  files: {len(files)}")
    for t, n in by_target.most_common():
        print(f"  {n:5d}  {t}")
    print("top kinds:")
    for k, n in by_kind.most_common(40):
        print(f"  {n:5d}  {k}")
    if "--files" in sys.argv:
        print("files:")
        for f, n in files.most_common():
            print(f"  {n:5d}  {f}")


if __name__ == "__main__":
    main()
