#!/usr/bin/env python3
"""Write two corpora for run.sh and blocks.sh into OUT_DIR: corpus-docs.md, every
Markdown file in the repository under 48 KB (ChatMarkdown's limit) as one case, and out/corpus-deep.md,
nesting thousands deep within that limit. usage: docs-corpus.py OUT_DIR"""
import pathlib
import sys

HERE = pathlib.Path(__file__).resolve().parent
SRC = HERE.parents[1]
OUT = pathlib.Path(sys.argv[1])
cases = []
for path in sorted(SRC.rglob("*.md")):
    parts = set(path.relative_to(SRC).parts)
    if parts & {"node_modules", ".build", ".work"} or path.stat().st_size >= 48 * 1024:
        continue
    text = path.read_text(encoding="utf-8", errors="replace")
    if text.startswith("=== ") or "\n=== " in text:
        continue
    cases.append(f"=== {path.relative_to(SRC)}\n{text.rstrip(chr(10))}")
OUT.mkdir(parents=True, exist_ok=True)
(OUT / "corpus-docs.md").write_text("\n".join(cases) + "\n", encoding="utf-8")
deep = [
    "=== deep quotes\n" + ">" * 40000 + " x",
    "=== deep lists\n" + "".join("  " * depth + "- a\n" for depth in range(150)).rstrip("\n"),
    "=== deep emphasis\n" + "*" * 20000 + "x" + "*" * 20000,
    "=== deep link\n[" + "*" * 10000 + "x" + "*" * 10000 + "](https://example.com)",
]
(OUT / "corpus-deep.md").write_text("\n".join(deep) + "\n", encoding="utf-8")
print(f"{len(cases)} docs cases, {len(deep)} deep cases")
