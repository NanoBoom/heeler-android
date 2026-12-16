#!/usr/bin/env python3
"""Writes DEST/helper.zlib, the Host Helper archive the iOS app carries, with
the iOS build's own packer (scripts/pack-bundled-resources.py): the app ships
it as an asset and copies it to `resourcesDir` (BRIDGE.md, "Host Helper"),
and the bridge tests read it from there as the app does.

usage: pack-helper.py DEST
"""
import importlib.util
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location("pack", REPO / "scripts" / "pack-bundled-resources.py")
pack = importlib.util.module_from_spec(spec)
spec.loader.exec_module(pack)
dest = Path(sys.argv[1])
pack.pack_helper(REPO, dest)
print(dest / "helper.zlib")
