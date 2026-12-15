#!/usr/bin/env python3
"""Wrap Apple-only imports in `#if canImport(...)` so a file still parses and
compiles on Android. Idempotent: an import already inside a platform guard is skipped.

usage: guard-imports.py DIR...
"""
import pathlib
import re
import sys

APPLE_ONLY = {
    "ActivityKit", "AudioToolbox", "AVFoundation", "CoreGraphics", "ImageIO",
    "MetricKit", "Network", "os", "OSLog", "QuartzCore", "Security", "Speech",
    "SwiftUI", "UIKit", "UniformTypeIdentifiers", "UserNotifications",
    "WidgetKit", "dnssd",
}
IMPORT = re.compile(r"^(?P<attr>(?:@\w+ )*)import (?P<mod>\w+)\s*$")


def guard(attr: str, mod: str) -> list[str]:
    if mod == "CryptoKit":
        return ["#if canImport(CryptoKit)", f"{attr}import CryptoKit", "#else",
                f"{attr}import Crypto", "#endif"]
    if mod == "Darwin":
        return ["#if canImport(Darwin)", f"{attr}import Darwin",
                "#elseif canImport(Android)", f"{attr}import Android",
                "#elseif canImport(Glibc)", f"{attr}import Glibc", "#endif"]
    if mod == "CoreGraphics":  # Foundation has CGFloat, CGSize and CGRect elsewhere
        return ["#if canImport(CoreGraphics)", f"{attr}import CoreGraphics", "#else",
                "import Foundation", "#endif"]
    return [f"#if canImport({mod})", f"{attr}import {mod}", "#endif"]


def rewrite(text: str) -> str:
    lines = text.split("\n")
    out: list[str] = []
    stack: list[str] = []  # enclosing #if conditions
    for line in lines:
        s = line.strip()
        if s.startswith("#if"):
            stack.append(s)
        elif s.startswith("#endif") and stack:
            stack.pop()
        m = IMPORT.match(line)
        platform_guarded = any("canImport" in c or "os(" in c for c in stack)
        if m and not platform_guarded and (m["mod"] in APPLE_ONLY or m["mod"] in ("CryptoKit", "Darwin")):
            out.extend(guard(m["attr"], m["mod"]))
        else:
            out.append(line)
    return "\n".join(out)


def main() -> None:
    changed = 0
    for root in sys.argv[1:]:
        for p in sorted(pathlib.Path(root).rglob("*.swift")):
            old = p.read_text()
            new = rewrite(old)
            if new != old:
                p.write_text(new)
                changed += 1
    print(f"guarded imports in {changed} files")


if __name__ == "__main__":
    main()
