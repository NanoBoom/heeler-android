#!/usr/bin/env python3
"""Exports flat JSON dictionaries from Localizable.xcstrings for Android and
validates format placeholders across xcstrings and Android strings.xml files.

Usage:
    python3 -I android/scripts/pack-i18n.py <DEST> [--langs zh-Hans] [--catalog PATH]
    python3 android/scripts/pack-i18n.py --check [--langs zh-Hans] [--root PATH] [--catalog PATH]
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Sequence

REPO = Path(__file__).resolve().parents[2]
DEFAULT_CATALOG = Path("Sources/Heeler/Resources/Localizable.xcstrings")
DEFAULT_LANGS = ("zh-Hans",)
ANDROID_RES_MODULES = (
    Path("android/app/app/src/main/res"),
    Path("android/app/terminal-view/src/main/res"),
)
BRIDGE_OVERLAY_DIR = Path("android/i18n")

# Aligned with scripts/check-localizations.py
APPLE_SPECIFIER = re.compile(
    r"%(?:(\d+)\$)?[-+0#']*\d*(?:\.\d+)?(hh|h|ll|l|q|z|t|j)?([@dDiuUxXoOfFeEgGaAcCsSp])"
)
SUBSTITUTION = re.compile(r"%(?:(\d+)\$)?#@(\w+)@")
# Android Formatter specifiers (java.util.Formatter)
ANDROID_SPECIFIER = re.compile(
    r"%(?:(\d+)\$)?[-#+ 0,(]*\d*(?:\.\d+)?([bBhHsScCdoxXeEfgGaA]|[tT][A-Za-z])"
)
LANGUAGE_TAG = re.compile(r"^[A-Za-z]{2,3}(?:-[A-Za-z0-9]{2,8})*$")


def parse_langs(raw_values: Sequence[str] | None) -> list[str]:
    if raw_values is None:
        return list(DEFAULT_LANGS)
    result: list[str] = []
    seen: set[str] = set()
    for raw in raw_values:
        for part in raw.split(","):
            lang = part.strip()
            if not lang:
                continue
            if not LANGUAGE_TAG.match(lang):
                raise ValueError(f"invalid language tag: {lang!r}")
            if lang not in seen:
                seen.add(lang)
                result.append(lang)
    if not result:
        raise ValueError("--langs must specify at least one valid language tag")
    return result


def parse_specifiers(
    text: str,
    pattern: re.Pattern[str],
    *,
    allow_percent_n: bool = False,
) -> list[tuple[int | None, str]] | None:
    """Parse format specifiers strictly; return None on malformed/unknown tokens."""
    specs: list[tuple[int | None, str]] = []
    i = 0
    length = len(text)
    while i < length:
        if text[i] != "%":
            i += 1
            continue
        if i + 1 >= length:
            return None
        nxt = text[i + 1]
        if nxt == "%" or (allow_percent_n and nxt == "n"):
            i += 2
            continue
        match = pattern.match(text, i)
        if match is None:
            return None
        pos_group = match.group(1)
        pos: int | None = None
        if pos_group is not None:
            pos = int(pos_group)
            if pos < 1:
                return None
        if pattern.groups == 3:
            kind = (match.group(2) or "") + match.group(3)
        else:
            kind = match.group(2)
        specs.append((pos, kind))
        i = match.end()
    return specs


def _normalize_expected(specs: list[tuple[int | None, str]]) -> list[str] | None:
    if not any(pos is not None for pos, _ in specs):
        return [kind for _, kind in specs]
    positions = [pos for pos, _ in specs]
    if any(pos is None for pos in positions):
        return None
    if sorted(pos for pos in positions if pos is not None) != list(range(1, len(specs) + 1)):
        return None
    ordered = sorted(specs, key=lambda item: item[0] or 0)
    return [kind for _, kind in ordered]


def specifiers_match(
    source: str,
    value: str,
    pattern: re.Pattern[str],
    *,
    allow_percent_n: bool = False,
) -> bool:
    """Check whether value formats the same arguments as source (sequential or positional)."""
    src_specs = parse_specifiers(source, pattern, allow_percent_n=allow_percent_n)
    val_specs = parse_specifiers(value, pattern, allow_percent_n=allow_percent_n)
    if src_specs is None or val_specs is None:
        return False
    expected = _normalize_expected(src_specs)
    if expected is None:
        return False
    if not any(pos is not None for pos, _ in val_specs):
        return [kind for _, kind in val_specs] == expected
    positions = [pos for pos, _ in val_specs]
    if any(pos is None for pos in positions):
        return False
    if sorted(pos for pos in positions if pos is not None) != list(range(1, len(expected) + 1)):
        return False
    return all(expected[(pos or 1) - 1] == kind for pos, kind in val_specs)


def _leaves(localization: dict, path: str = "") -> list[tuple[str, dict]]:
    found: list[tuple[str, dict]] = []
    if "stringUnit" in localization:
        found.append((path, localization["stringUnit"]))
    for kind, cases in localization.get("variations", {}).items():
        for case, nested in cases.items():
            found += _leaves(nested, f"{path}/{kind}.{case}")
    for name, substitution in localization.get("substitutions", {}).items():
        found += _leaves(substitution, f"{path}/substitutions.{name}")
    return found


def _with_substitutions(text: str, localization: dict) -> str:
    substitutions = localization.get("substitutions", {})

    def replace(match: re.Match[str]) -> str:
        substitution = substitutions.get(match.group(2))
        if not isinstance(substitution, dict) or "formatSpecifier" not in substitution:
            return match.group(0)
        position = f"{match.group(1)}$" if match.group(1) else ""
        return f"%{position}{substitution['formatSpecifier']}"

    return SUBSTITUTION.sub(replace, text)


def source_text(key: str, entry: dict, source_language: str) -> str:
    """Extract source text aligned with scripts/check-localizations.py."""
    localization = entry.get("localizations", {}).get(source_language, {})
    units = dict(_leaves(localization))
    unit = units.get("") or units.get("/plural.other") or next(iter(units.values()), None)
    if isinstance(unit, dict):
        value = unit.get("value")
        if isinstance(value, str):
            return _with_substitutions(value, localization)
    return key


def extract_translations(catalog: dict, lang: str) -> dict[str, str]:
    """Return sorted flat {enKey: translatedValue} map for one language."""
    result: dict[str, str] = {}
    strings = catalog.get("strings", {})
    for key in sorted(strings.keys()):
        entry = strings[key]
        if entry.get("shouldTranslate", True) is False:
            continue
        # Note: extractionState == "stale" entries are intentionally retained
        # to match I18N_PLAN.md (4,832 zh-Hans keys) and avoid dropping keys that
        # older snapshots or Android paths may still reference.
        localization = entry.get("localizations", {}).get(lang)
        if not isinstance(localization, dict):
            continue
        if localization.get("substitutions") or localization.get("variations"):
            continue
        unit = localization.get("stringUnit")
        if not isinstance(unit, dict):
            continue
        if unit.get("state") != "translated":
            continue
        value = unit.get("value")
        if isinstance(value, str) and value != "":
            result[key] = value
    return result


def write_atomic_if_changed(path: Path, data: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    if path.exists() and path.read_bytes() == data:
        return
    tmp_path: str | None = None
    try:
        with tempfile.NamedTemporaryFile(
            mode="wb",
            dir=path.parent,
            prefix=f".{path.name}.",
            suffix=".tmp",
            delete=False,
        ) as handle:
            tmp_path = handle.name
            handle.write(data)
            handle.flush()
            os.fsync(handle.fileno())
        os.chmod(tmp_path, 0o644)
        os.replace(tmp_path, path)
        tmp_path = None
    finally:
        if tmp_path is not None:
            try:
                os.unlink(tmp_path)
            except OSError:
                pass


def load_catalog(catalog_path: Path) -> dict:
    return json.loads(catalog_path.read_text(encoding="utf-8"))


def bridge_overlay_path(root: Path, lang: str) -> Path:
    return root / BRIDGE_OVERLAY_DIR / f"bridge-{lang}.json"


def load_bridge_overlay(
    root: Path,
    lang: str,
    base_keys: set[str] | None = None,
) -> tuple[dict[str, str], list[str]]:
    path = bridge_overlay_path(root, lang)
    if not path.exists():
        return {}, []
    try:
        rel = path.relative_to(root)
    except ValueError:
        rel = path
    try:
        raw = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        return {}, [f"{rel}: failed to load JSON: {exc}"]
    if not isinstance(raw, dict):
        return {}, [f"{rel}: bridge overlay must be a JSON object"]
    errors: list[str] = []
    result: dict[str, str] = {}
    for key, value in raw.items():
        if not isinstance(key, str) or not key:
            errors.append(f"{rel}: invalid empty or non-string key {key!r}")
            continue
        if not isinstance(value, str) or not value:
            errors.append(f"{rel}: value for {key!r} must be a non-empty string")
            continue
        if base_keys is not None and key in base_keys:
            errors.append(f"{rel}: duplicate key {key!r} already exported from Localizable.xcstrings")
            continue
        result[key] = value
    return result, errors


def pack_i18n(dest: Path, langs: Sequence[str], catalog_path: Path, root: Path = REPO) -> list[Path]:
    catalog = load_catalog(catalog_path)
    outputs: list[Path] = []
    for lang in langs:
        mapping = extract_translations(catalog, lang)
        overlay, overlay_errors = load_bridge_overlay(root, lang, base_keys=set(mapping.keys()))
        if overlay_errors:
            raise ValueError("\n".join(overlay_errors))
        mapping.update(overlay)
        payload = (json.dumps(mapping, ensure_ascii=False, indent=2, sort_keys=True) + "\n").encode("utf-8")
        out_path = dest / "i18n" / f"{lang}.json"
        write_atomic_if_changed(out_path, payload)
        outputs.append(out_path)
    return outputs


def android_values_dir(lang: str) -> str:
    if "-" in lang:
        return f"values-b+{lang.replace('-', '+')}"
    return f"values-{lang}"


def _parse_android_strings(xml_path: Path) -> tuple[dict[str, tuple[str, dict[str, str]]], list[str]]:
    errors: list[str] = []
    entries: dict[str, tuple[str, dict[str, str]]] = {}
    try:
        tree = ET.parse(xml_path)
    except ET.ParseError as exc:
        return {}, [f"{xml_path}: XML parse error: {exc}"]
    root = tree.getroot()
    for elem in root.findall("string"):
        name = elem.get("name")
        if not name:
            errors.append(f"{xml_path}: <string> element missing name attribute")
            continue
        if name in entries:
            errors.append(f"{xml_path}: duplicate string key {name!r}")
            continue
        text = "".join(elem.itertext())
        entries[name] = (text, dict(elem.attrib))
    return entries, errors


def check_android_xml(root: Path, langs: Sequence[str], out=sys.stdout) -> list[str]:
    errors: list[str] = []
    for res_rel in ANDROID_RES_MODULES:
        base_xml = root / res_rel / "values" / "strings.xml"
        for lang in langs:
            lang_xml = root / res_rel / android_values_dir(lang) / "strings.xml"
            rel_lang = lang_xml.relative_to(root)
            if not lang_xml.exists():
                print(f"skip: {rel_lang} (not created yet)", file=out)
                continue
            if not base_xml.exists():
                errors.append(f"{rel_lang}: base file {base_xml.relative_to(root)} is missing")
                continue
            base_entries, base_errs = _parse_android_strings(base_xml)
            lang_entries, lang_errs = _parse_android_strings(lang_xml)
            errors.extend(base_errs)
            errors.extend(lang_errs)
            if base_errs or lang_errs:
                continue

            required_keys = {
                name for name, (_, attrs) in base_entries.items() if attrs.get("translatable") != "false"
            }
            for missing in sorted(required_keys - set(lang_entries.keys())):
                errors.append(f"{rel_lang}: missing key {missing!r}")
            for extra in sorted(set(lang_entries.keys()) - set(base_entries.keys())):
                errors.append(f"{rel_lang}: extra key {extra!r} not in values/strings.xml")
            for key in sorted(set(base_entries.keys()) & set(lang_entries.keys())):
                base_val, base_attrs = base_entries[key]
                lang_val, lang_attrs = lang_entries[key]
                if base_attrs.get("formatted") == "false" or lang_attrs.get("formatted") == "false":
                    continue
                if not specifiers_match(base_val, lang_val, ANDROID_SPECIFIER, allow_percent_n=True):
                    errors.append(
                        f"{rel_lang}: placeholder mismatch for {key!r}: {base_val!r} => {lang_val!r}"
                    )
            print(f"xml {rel_lang}: {len(lang_entries)} entries checked", file=out)
    return errors


def check_all(root: Path, langs: Sequence[str], catalog_path: Path, out=sys.stdout) -> list[str]:
    catalog = load_catalog(catalog_path)
    source_language = catalog.get("sourceLanguage", "en")
    strings = catalog.get("strings", {})
    errors: list[str] = []

    for lang in langs:
        exported = extract_translations(catalog, lang)
        for key, value in exported.items():
            entry = strings[key]
            source = source_text(key, entry, source_language)
            if not specifiers_match(source, value, APPLE_SPECIFIER):
                errors.append(f"xcstrings {lang}: placeholder mismatch for {key!r}: {source!r} => {value!r}")
        print(f"xcstrings {lang}: {len(exported)} exported entries checked", file=out)
        overlay, overlay_errors = load_bridge_overlay(root, lang, base_keys=set(exported.keys()))
        errors.extend(overlay_errors)
        for key, value in overlay.items():
            if not specifiers_match(key, value, APPLE_SPECIFIER):
                errors.append(f"bridge {lang}: placeholder mismatch for {key!r} => {value!r}")
        if overlay or overlay_errors:
            print(f"bridge {lang}: {len(overlay)} overlay entries checked", file=out)

    errors.extend(check_android_xml(root, langs, out=out))
    return errors


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("dest", nargs="?", type=Path, help="output assets directory (writes <DEST>/i18n/<lang>.json)")
    parser.add_argument("--check", action="store_true", help="validate xcstrings and Android strings.xml placeholders")
    parser.add_argument("--langs", action="append", help="comma-separated language codes (default: zh-Hans)")
    parser.add_argument("--catalog", type=Path, help="path to Localizable.xcstrings")
    parser.add_argument("--root", type=Path, default=REPO, help="repository root (for --check and default --catalog)")
    args = parser.parse_args(argv)

    root = args.root.resolve()
    catalog_path = (args.catalog if args.catalog is not None else root / DEFAULT_CATALOG).resolve()
    try:
        langs = parse_langs(args.langs)
    except ValueError as exc:
        parser.error(str(exc))

    if args.check:
        if args.dest is not None:
            parser.error("DEST cannot be combined with --check")
        errors = check_all(root, langs, catalog_path, out=sys.stdout)
        for err in errors:
            print(f"error: {err}", file=sys.stderr)
        return 1 if errors else 0

    if args.dest is None:
        parser.error("DEST is required unless --check is specified")

    try:
        for out_path in pack_i18n(args.dest, langs, catalog_path, root=root):
            print(out_path)
    except ValueError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
