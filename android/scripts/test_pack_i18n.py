#!/usr/bin/env python3
"""Unit tests for android/scripts/pack-i18n.py."""

from __future__ import annotations

import importlib.util
import io
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("pack-i18n.py")
REPO = Path(__file__).resolve().parents[2]


def load_module():
    if not SCRIPT.is_file():
        raise FileNotFoundError(f"missing script under test: {SCRIPT}")
    spec = importlib.util.spec_from_file_location("pack_i18n", SCRIPT)
    assert spec is not None and spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


def translated(value: str, state: str = "translated") -> dict:
    return {"stringUnit": {"state": state, "value": value}}


def write_catalog(path: Path, strings: dict, source_language: str = "en") -> None:
    catalog = {"sourceLanguage": source_language, "strings": strings, "version": "1.1"}
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(catalog, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def write_strings_xml(path: Path, entries: list[tuple[str, str, dict[str, str] | None]]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    lines = ['<?xml version="1.0" encoding="utf-8"?>', "<resources>"]
    for name, value, attrs in entries:
        attr_str = ""
        if attrs:
            attr_str = "".join(f' {k}="{v}"' for k, v in attrs.items())
        lines.append(f'    <string name="{name}"{attr_str}>{value}</string>')
    lines.append("</resources>")
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")


class PackI18nTests(unittest.TestCase):
    def setUp(self):
        self.mod = load_module()
        tmp = tempfile.TemporaryDirectory(prefix="heeler-pack-i18n-")
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)

    def test_exports_flat_sorted_utf8_json_atomically_and_idempotently(self):
        catalog_path = self.root / "Localizable.xcstrings"
        write_catalog(catalog_path, {
            "Terminals": {"localizations": {"zh-Hans": translated("终端")}},
            "Add Host": {"localizations": {"zh-Hans": translated("添加主机")}},
            "Settings": {"localizations": {"zh-Hans": translated("设置"), "ja": translated("設定")}},
        })
        dest = self.root / "assets"

        outputs = self.mod.pack_i18n(dest, ["zh-Hans"], catalog_path, root=self.root)
        out_path = dest / "i18n" / "zh-Hans.json"
        self.assertEqual(outputs, [out_path])
        self.assertTrue(out_path.is_file())

        raw = out_path.read_text(encoding="utf-8")
        # ensure_ascii=False keeps literal UTF-8 Chinese characters
        self.assertIn("添加主机", raw)
        self.assertNotIn("\\u6dfb", raw)

        parsed = json.loads(raw)
        self.assertEqual(list(parsed.keys()), ["Add Host", "Settings", "Terminals"])
        self.assertEqual(parsed, {
            "Add Host": "添加主机",
            "Settings": "设置",
            "Terminals": "终端",
        })

        # Second run is idempotent and leaves no stray temp files
        mtime_before = out_path.stat().st_mtime_ns
        self.mod.pack_i18n(dest, ["zh-Hans"], catalog_path, root=self.root)
        self.assertEqual(out_path.stat().st_mtime_ns, mtime_before)
        self.assertEqual(sorted(p.name for p in out_path.parent.iterdir()), ["zh-Hans.json"])

    def test_exports_multiple_langs_via_isolated_cli(self):
        catalog_path = self.root / "Localizable.xcstrings"
        write_catalog(catalog_path, {
            "Settings": {"localizations": {"zh-Hans": translated("设置"), "ja": translated("設定")}},
            "Hosts": {"localizations": {"zh-Hans": translated("主机")}},
        })
        dest = self.root / "out"
        result = subprocess.run(
            [sys.executable, "-I", str(SCRIPT), str(dest), "--langs", "zh-Hans,ja", "--catalog", str(catalog_path), "--root", str(self.root)],
            capture_output=True,
            text=True,
        )
        self.assertEqual(result.returncode, 0, result.stderr)
        zh = json.loads((dest / "i18n" / "zh-Hans.json").read_text(encoding="utf-8"))
        ja = json.loads((dest / "i18n" / "ja.json").read_text(encoding="utf-8"))
        self.assertEqual(zh, {"Hosts": "主机", "Settings": "设置"})
        self.assertEqual(ja, {"Settings": "設定"})

    def test_filters_should_translate_false_and_untranslated_entries(self):
        catalog_path = self.root / "Localizable.xcstrings"
        write_catalog(catalog_path, {
            "Keep": {"localizations": {"zh-Hans": translated("保留")}},
            "SkipFalse": {
                "shouldTranslate": False,
                "localizations": {"zh-Hans": translated("跳过")},
            },
            "SkipMissing": {"localizations": {"ja": translated("欠落")}},
            "SkipNoStringUnit": {
                "localizations": {
                    "zh-Hans": {
                        "variations": {
                            "plural": {"other": translated("%lld 项")},
                        }
                    }
                }
            },
            "SkipEmpty": {"localizations": {"zh-Hans": translated("")}},
            "SkipNeedsReview": {"localizations": {"zh-Hans": translated("待审", state="needs_review")}},
            "SkipNew": {"localizations": {"zh-Hans": translated("新词", state="new")}},
        })
        dest = self.root / "assets"
        self.mod.pack_i18n(dest, ["zh-Hans"], catalog_path, root=self.root)
        parsed = json.loads((dest / "i18n" / "zh-Hans.json").read_text(encoding="utf-8"))
        self.assertEqual(parsed, {"Keep": "保留"})

    def test_accepts_valid_positional_reordering_and_en_default_values(self):
        catalog_path = self.root / "Localizable.xcstrings"
        write_catalog(catalog_path, {
            "%@ %@ keeps working on %@.": {
                "localizations": {
                    "en": {"stringUnit": {"state": "new", "value": "%1$@ %2$@ keeps working on %3$@."}},
                    "zh-Hans": translated("%3$@ 上的 %1$@ %2$@ 仍可继续使用。"),
                }
            },
            "%lld files on %@": {
                "localizations": {
                    "zh-Hans": translated("%2$@ 上有 %1$lld 个文件"),
                }
            },
            "%lld%%": {
                "localizations": {
                    "zh-Hans": translated("%lld%%"),
                }
            },
            "Terminals running count": {
                "localizations": {
                    "en": {"stringUnit": {"state": "new", "value": "%lld running"}},
                    "zh-Hans": translated("%lld 个运行中"),
                }
            },
        })
        out = io.StringIO()
        errors = self.mod.check_all(self.root, ["zh-Hans"], catalog_path, out=out)
        self.assertEqual(errors, [], f"unexpected errors: {errors}\n{out.getvalue()}")

    def test_rejects_mismatched_and_malformed_apple_placeholders(self):
        bad_cases = [
            ("swapped types", "%lld files on %@", "%2$lld 上有 %1$@ 个文件"),
            ("missing arg", "%@ %@", "%@"),
            ("extra arg", "%@", "%@ %@"),
            ("zero index", "%@", "%0$@"),
            ("out of range", "%@ %@", "%3$@ %1$@"),
            ("duplicate position", "%@ %@", "%1$@ %1$@"),
            ("mixed positional and sequential", "%@ %@", "%1$@ %@"),
            ("trailing percent", "Done", "完成 %"),
            ("unknown specifier", "Done", "完成 %k"),
            ("unknown positional specifier", "%@", "%1$k"),
            ("incomplete positional specifier", "%@", "%1$"),
        ]
        for label, key, value in bad_cases:
            with self.subTest(case=label):
                catalog_path = self.root / f"cat-{label.replace(' ', '-')}.xcstrings"
                write_catalog(catalog_path, {
                    key: {"localizations": {"zh-Hans": translated(value)}},
                })
                errors = self.mod.check_all(self.root, ["zh-Hans"], catalog_path, out=io.StringIO())
                self.assertGreaterEqual(len(errors), 1, f"expected error for {label}: {key!r} => {value!r}")

    def test_android_xml_skips_gracefully_when_translation_not_created(self):
        for res_rel in self.mod.ANDROID_RES_MODULES:
            write_strings_xml(self.root / res_rel / "values" / "strings.xml", [
                ("app_name", "Heeler", None),
            ])
        out = io.StringIO()
        errors = self.mod.check_android_xml(self.root, ["zh-Hans"], out=out)
        self.assertEqual(errors, [])
        self.assertIn("skip:", out.getvalue().lower())

    def test_android_xml_accepts_matching_and_reordered_placeholders(self):
        app_res = self.root / "android/app/app/src/main/res"
        term_res = self.root / "android/app/terminal-view/src/main/res"

        write_strings_xml(app_res / "values" / "strings.xml", [
            ("app_name", "Heeler", {"translatable": "false"}),
            ("status", "%1$s (%2$d) 100%%%n", None),
            ("raw_fmt", "Literal %k", {"formatted": "false"}),
        ])
        write_strings_xml(app_res / "values-b+zh+Hans" / "strings.xml", [
            ("status", "%2$d（%1$s）100%%%n", None),
            ("raw_fmt", "字面 %k", {"formatted": "false"}),
        ])
        write_strings_xml(term_res / "values" / "strings.xml", [
            ("paste_text", "Paste", None),
        ])
        write_strings_xml(term_res / "values-b+zh+Hans" / "strings.xml", [
            ("paste_text", "粘贴", None),
        ])
        errors = self.mod.check_android_xml(self.root, ["zh-Hans"], out=io.StringIO())
        self.assertEqual(errors, [])

    def test_android_xml_detects_key_and_placeholder_mismatches(self):
        app_res = self.root / "android/app/app/src/main/res"
        term_res = self.root / "android/app/terminal-view/src/main/res"

        write_strings_xml(app_res / "values" / "strings.xml", [
            ("missing_key", "Missing", None),
            ("type_mismatch", "%1$s on %2$d", None),
            ("count_mismatch", "%1$s and %2$s", None),
            ("apple_spec", "Hello %1$s", None),
            ("zero_pos", "Value %1$s", None),
            ("trailing_pct", "Done", None),
        ])
        write_strings_xml(app_res / "values-b+zh+Hans" / "strings.xml", [
            ("extra_key", "多余", None),
            ("type_mismatch", "%1$d 在 %2$s", None),
            ("count_mismatch", "%1$s", None),
            ("apple_spec", "你好 %1$@", None),
            ("zero_pos", "值 %0$s", None),
            ("trailing_pct", "完成 %", None),
        ])
        # Also verify terminal-view is checked
        write_strings_xml(term_res / "values" / "strings.xml", [
            ("copy_text", "Copy", None),
        ])
        write_strings_xml(term_res / "values-b+zh+Hans" / "strings.xml", [
            ("wrong_key", "复制", None),
        ])

        errors = self.mod.check_android_xml(self.root, ["zh-Hans"], out=io.StringIO())
        joined = "\n".join(errors)
        for token in (
            "missing_key",
            "extra_key",
            "type_mismatch",
            "count_mismatch",
            "apple_spec",
            "zero_pos",
            "trailing_pct",
            "copy_text",
            "wrong_key",
        ):
            self.assertIn(token, joined, f"expected {token} in errors:\n{joined}")

    def test_rejects_invalid_and_empty_langs(self):
        for bad in ("../../evil", "a/b", "..", "zh_CN", " , ", ""):
            with self.subTest(langs=bad):
                with self.assertRaises(ValueError):
                    self.mod.parse_langs([bad])
        catalog_path = self.root / "Localizable.xcstrings"
        write_catalog(catalog_path, {"Settings": {"localizations": {"zh-Hans": translated("设置")}}})
        result = subprocess.run(
            [sys.executable, "-I", str(SCRIPT), str(self.root / "out"), "--langs", "../evil", "--catalog", str(catalog_path)],
            capture_output=True,
            text=True,
        )
        self.assertEqual(result.returncode, 2)

    def test_rejects_dest_with_check(self):
        result = subprocess.run(
            [sys.executable, str(SCRIPT), str(self.root / "out"), "--check", "--root", str(REPO)],
            capture_output=True,
            text=True,
        )
        self.assertEqual(result.returncode, 2)
        self.assertIn("cannot be combined with --check", result.stderr)

    def test_source_text_expands_substitutions_and_skips_target_substitutions(self):
        catalog_path = self.root / "Localizable.xcstrings"
        write_catalog(catalog_path, {
            "%lld/%lld steps": {
                "localizations": {
                    "en": {
                        "stringUnit": {"state": "new", "value": "%1$lld/%2$#@steps@"},
                        "substitutions": {"steps": {"formatSpecifier": "lld"}},
                    },
                    "zh-Hans": translated("%1$lld/%2$lld 步"),
                }
            },
            "SubstInTarget": {
                "localizations": {
                    "zh-Hans": {
                        "stringUnit": {"state": "translated", "value": "%1$#@count@"},
                        "substitutions": {"count": {"formatSpecifier": "lld"}},
                    }
                }
            },
        })
        errors = self.mod.check_all(self.root, ["zh-Hans"], catalog_path, out=io.StringIO())
        self.assertEqual(errors, [])
        mapping = self.mod.extract_translations(self.mod.load_catalog(catalog_path), "zh-Hans")
        self.assertEqual(mapping, {"%lld/%lld steps": "%1$lld/%2$lld 步"})

    def test_android_xml_reports_duplicate_keys_and_parse_errors(self):
        app_res = self.root / "android/app/app/src/main/res"
        write_strings_xml(app_res / "values" / "strings.xml", [
            ("dup", "One", None),
            ("dup", "Two", None),
        ])
        write_strings_xml(app_res / "values-b+zh+Hans" / "strings.xml", [
            ("dup", "一", None),
        ])
        errors = self.mod.check_android_xml(self.root, ["zh-Hans"], out=io.StringIO())
        self.assertTrue(any("duplicate string key 'dup'" in e for e in errors), errors)

        bad_xml = app_res / "values-b+zh+Hans" / "strings.xml"
        bad_xml.write_text("<resources><string name='unclosed'>oops", encoding="utf-8")
        errors = self.mod.check_android_xml(self.root, ["zh-Hans"], out=io.StringIO())
        self.assertTrue(any("XML parse error" in e for e in errors), errors)

    def test_real_repo_catalog_passes_check(self):
        result = subprocess.run(
            [sys.executable, str(SCRIPT), "--check", "--root", str(REPO)],
            capture_output=True,
            text=True,
        )
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn("zh-Hans", result.stdout)
        self.assertIn("bridge zh-Hans:", result.stdout)

    def test_bridge_overlay_merges_and_validates(self):
        catalog_path = self.root / "Localizable.xcstrings"
        write_catalog(catalog_path, {
            "Settings": {"localizations": {"zh-Hans": translated("设置")}},
        })
        overlay_path = self.root / "android/i18n/bridge-zh-Hans.json"
        overlay_path.parent.mkdir(parents=True, exist_ok=True)
        overlay_path.write_text(json.dumps({
            "Add Host with 1 Server": "添加主机及 1 个服务器",
            "settings are not saved to %@: %@": "设置未保存到 %1$@：%2$@",
        }, ensure_ascii=False, indent=2), encoding="utf-8")

        out = io.StringIO()
        errors = self.mod.check_all(self.root, ["zh-Hans"], catalog_path, out=out)
        self.assertEqual(errors, [], errors)
        self.assertIn("bridge zh-Hans: 2 overlay entries checked", out.getvalue())

        dest = self.root / "assets"
        self.mod.pack_i18n(dest, ["zh-Hans"], catalog_path, root=self.root)
        packed = json.loads((dest / "i18n" / "zh-Hans.json").read_text(encoding="utf-8"))
        self.assertEqual(packed, {
            "Add Host with 1 Server": "添加主机及 1 个服务器",
            "Settings": "设置",
            "settings are not saved to %@: %@": "设置未保存到 %1$@：%2$@",
        })

    def test_bridge_overlay_rejects_duplicate_empty_and_bad_placeholders(self):
        catalog_path = self.root / "Localizable.xcstrings"
        write_catalog(catalog_path, {
            "Settings": {"localizations": {"zh-Hans": translated("设置")}},
        })
        overlay_path = self.root / "android/i18n/bridge-zh-Hans.json"
        overlay_path.parent.mkdir(parents=True, exist_ok=True)
        overlay_path.write_text(json.dumps({
            "Settings": "重复设置",
            "Empty": "",
            "Bad %@ %lld": "错误 %1$lld %2$@",
        }, ensure_ascii=False), encoding="utf-8")

        errors = self.mod.check_all(self.root, ["zh-Hans"], catalog_path, out=io.StringIO())
        joined = "\n".join(errors)
        self.assertIn("duplicate key 'Settings'", joined)
        self.assertIn("value for 'Empty'", joined)
        self.assertIn("placeholder mismatch for 'Bad %@ %lld'", joined)
        with self.assertRaises(ValueError):
            self.mod.pack_i18n(self.root / "assets", ["zh-Hans"], catalog_path, root=self.root)


if __name__ == "__main__":
    unittest.main()
