#!/usr/bin/env python3
"""Draws the SF Symbols the iOS app shows as look-alikes from Lucide's line icons
(lucide-static, pinned below, ISC) and writes them as Compose ImageVectors
(ui/Glyphs.kt) with Lucide's license beside the app (app/LICENSE-lucide.txt).
usage: glyphs.py           download or reuse the pinned tarball, rewrite both files
       glyphs.py --check   exit 1 when they are not what the table gives
GLYPHS maps each SF Symbol name to the Lucide icon closest in look, or to SVG
elements drawn in Lucide's style where Lucide has none. Elements become path
data (path, circle, rect, line, polyline, polygon, ellipse); anything else
stops the script rather than drawing a wrong glyph."""
import hashlib
import math
import os
import re
import sys
import tarfile
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

ANDROID = Path(__file__).resolve().parent.parent
REPO = ANDROID.parent
WORK = Path(os.environ.get("HEELER_ANDROID_WORK", ANDROID / ".work"))
KOTLIN = ANDROID / "app/app/src/main/java/dev/heeler/android/ui/Glyphs.kt"
LICENSE = ANDROID / "app/LICENSE-lucide.txt"
VERSION = "1.80.0"
SHA256 = "b9d532e8f852e36b183290448c3883be907a00b23722c289059ddab5c4a22c00"
URL = f"https://registry.npmjs.org/lucide-static/-/lucide-static-{VERSION}.tgz"
TARBALL = WORK / "downloads" / f"lucide-static-{VERSION}" / f"lucide-static-{VERSION}.tgz"
SVG = "{http://www.w3.org/2000/svg}"
STROKE = 1.75

# Flags: FILL fills the closed shapes, as SF's .fill variants and the filled
# symbols (sparkles, chart.bar.xaxis) do. KNOCKOUT fills them and cuts the open
# strokes out of the fill instead of drawing them (checkmark.circle.fill).
# SLASH draws SF's slash across the glyph, cut out of it with a gap.
FILL, KNOCKOUT, SLASH = "fill", "knockout", "slash"

TERMINAL = '<rect x="2" y="4" width="20" height="16" rx="3"/><path d="m6 8.5 2.5 2-2.5 2"/><path d="M10.5 12.5H14"/>'
WIDE = '<rect x="2" y="4" width="20" height="16" rx="3"/>'
POINTS = (
    '<circle cx="5" cy="6" r="2"/><circle cx="19" cy="6" r="2"/><circle cx="12" cy="18" r="2"/>'
    '<path d="M10.63 6h.01"/><path d="M13.38 6h.01"/><path d="M7.82 10.83h.01"/><path d="M9.18 13.17h.01"/>'
    '<path d="M16.18 10.83h.01"/><path d="M14.82 13.17h.01"/>'
)

GLYPHS = {
    "apple.terminal": TERMINAL,
    "arrow.clockwise": "rotate-cw",
    "arrow.down": "arrow-down",
    "arrow.down.circle": "circle-arrow-down",
    "arrow.down.and.line.horizontal.and.arrow.up": "fold-vertical",
    "arrow.left": "arrow-left",
    "arrow.right": "arrow-right",
    "arrow.triangle.branch": "split",
    "arrow.trianglehead.2.clockwise": "refresh-cw",
    "arrow.turn.down.right": "corner-down-right",
    "arrow.up": "arrow-up",
    "arrow.up.arrow.down": "arrow-up-down",
    "arrow.up.circle": "circle-arrow-up",
    "arrow.up.circle.fill": ("circle-arrow-up", KNOCKOUT),
    "arrow.up.forward.app": "square-arrow-up-right",
    "arrow.up.forward.circle": '<circle cx="12" cy="12" r="10"/><path d="m9 15 6-6"/><path d="M10 9h5v5"/>',
    "arrow.up.right": "arrow-up-right",
    "bell": "bell",
    "book": "book-open",
    "book.closed": "book",
    # iOS draws Lucide's bot for subagents (the LucideBot asset).
    "bot": "bot",
    "brain": "brain",
    "bubble.left.and.bubble.right": "messages-square",
    "chart.bar.xaxis": (
        '<rect x="4.5" y="8.75" width="1.5" height="8.25" rx=".5"/><rect x="9" y="5" width="1.5" height="12" rx=".5"/>'
        '<rect x="13.5" y="6.75" width="1.5" height="10.25" rx=".5"/><rect x="18" y="10.5" width="1.5" height="6.5" rx=".5"/>'
        '<path d="M3.75 20h16.5"/>',
        FILL,
    ),
    "checklist": "list-checks",
    "checkmark": "check",
    "checkmark.bubble": "message-square-check",
    "checkmark.circle.fill": ("circle-check", KNOCKOUT),
    "checkmark.square": "square-check",
    "checkmark.square.fill": ("square-check", KNOCKOUT),
    "chevron.down": "chevron-down",
    "chevron.left": "chevron-left",
    "chevron.left.forwardslash.chevron.right": "code-xml",
    "chevron.right": "chevron-right",
    "chevron.up": "chevron-up",
    "chevron.up.chevron.down": "chevrons-up-down",
    "circle": "circle",
    "circle.dotted": "circle-dashed",
    "clock": "clock",
    "clock.arrow.circlepath": "history",
    "cloud": "cloud",
    # iOS's CodeBubbleGlyph: `bubble` with `< >`, the button that shows an Agent's terminal.
    "code.bubble": "message-square-code",
    "cpu": "cpu",
    "desktopcomputer": "monitor",
    "doc.badge.plus": "file-plus-corner",
    "doc.on.doc": "files",
    "doc.text": "file-text",
    "ellipsis": "ellipsis",
    "ellipsis.circle": "circle-ellipsis",
    "ellipsis.rectangle": "rectangle-ellipsis",
    "exclamationmark": '<path d="M12 4v10"/><path d="M12 19.5h.01"/>',
    "exclamationmark.circle": "circle-alert",
    "exclamationmark.triangle": "triangle-alert",
    "exclamationmark.triangle.fill": ("triangle-alert", KNOCKOUT),
    "externaldrive": "hard-drive",
    "eye": "eye",
    "folder": "folder",
    "folder.badge.plus": "folder-plus",
    "forward.fill": ("fast-forward", FILL),
    "gearshape": "settings",
    "globe": "globe",
    "hand.raised": "hand",
    "hourglass": "hourglass",
    "house": "house",
    "info.circle": "info",
    "inset.filled.topthird.rectangle": WIDE + '<rect x="5.5" y="7.5" width="13" height="1.5" rx=".5" fill="currentColor"/>',
    "internaldrive": "hard-drive",
    "key": "key",
    "key.horizontal": '<circle cx="7" cy="12" r="4.5"/><circle cx="6" cy="12" r="1"/><path d="M11.5 12H22"/><path d="M18 12v3.5"/><path d="M21 12v2.5"/>',
    "keyboard": "keyboard",
    "keyboard.chevron.compact.down": (
        '<rect x="2" y="2.5" width="20" height="13" rx="2"/><path d="M6 6h.01"/><path d="M10 6h.01"/>'
        '<path d="M14 6h.01"/><path d="M18 6h.01"/><path d="M8 9h.01"/><path d="M12 9h.01"/><path d="M16 9h.01"/>'
        '<path d="M8 12h8"/><path d="m9 19 3 2 3-2"/>'
    ),
    "laptopcomputer": "laptop",
    "line.3.horizontal.decrease": "list-filter",
    "line.horizontal.3": "menu",
    "link": "link",
    "list.bullet": "list",
    "list.bullet.clipboard": "clipboard-list",
    "list.bullet.indent": (
        '<path d="M3 6h.01"/><path d="M7 6h14"/><path d="M6 12h.01"/><path d="M10 12h11"/>'
        '<path d="M9 18h.01"/><path d="M13 18h8"/>'
    ),
    "lock.shield": ["shield", '<rect x="9" y="11.5" width="6" height="4.5" rx="1" fill="currentColor"/><path d="M10.5 11.5V10a1.5 1.5 0 0 1 3 0v1.5"/>'],
    "macmini": '<rect x="2" y="8" width="20" height="8" rx="2"/><path d="M5.5 12h2"/><path d="M15.5 12h.01"/><path d="M18.5 12h.01"/>',
    "macpro.gen3": (
        '<rect x="4" y="5" width="16" height="14" rx="2.5"/><path d="M6 5V2.5"/><path d="M18 5V2.5"/>'
        '<path d="M6.5 19v2.5"/><path d="M17.5 19v2.5"/><circle cx="12" cy="12" r="2"/>'
    ),
    "macstudio": '<rect x="2" y="6.5" width="20" height="11" rx="2.5"/><path d="M5.5 13.5h.01"/><path d="M8 13.5h3"/><path d="M18.5 13.5h.01"/>',
    "magnifyingglass": "search",
    "memorychip": "memory-stick",
    "menubar.arrow.up.rectangle": WIDE + '<path d="M2 8.5h20"/><path d="M12 17.5v-6"/><path d="m9 14 3-3 3 3"/>',
    "minus.circle": "circle-minus",
    "minus.circle.fill": ("circle-minus", KNOCKOUT),
    "nosign": "ban",
    "number": "hash",
    "pause.circle": "circle-pause",
    "pause.fill": ("pause", FILL),
    "pc": "monitor-pc",
    "pencil": "pencil",
    "pencil.line": "pencil-line",
    "person.badge.key": "user-round-key",
    "person.fill": ('<circle cx="12" cy="8" r="4.5"/><path d="M20 21a8 8 0 0 0-16 0z"/>', FILL),
    "photo": "image",
    "pin": "pin",
    "pin.fill": ("pin", FILL),
    "pin.slash": "pin-off",
    "pin.slash.fill": ("pin", FILL, SLASH),
    "plus": "plus",
    "plus.rectangle": WIDE + '<path d="M12 8v8"/><path d="M8 12h8"/>',
    "point.3.connected.trianglepath.dotted": POINTS,
    "point.3.filled.connected.trianglepath.dotted": (POINTS, FILL),
    "power": "power",
    "puzzlepiece.extension": "puzzle",
    "questionmark.bubble": ["message-square", '<path d="M9.5 9a2.5 2.5 0 0 1 5 0c0 1.75-2.5 2-2.5 3.5"/><path d="M12 15.5h.01"/>'],
    "questionmark.circle": "circle-question-mark",
    "rectangle.3.group": (
        '<rect x="2.5" y="6" width="8" height="5" rx="1.5"/><rect x="4.5" y="13.5" width="7.5" height="4.5" rx="1.5"/>'
        '<rect x="15" y="6.5" width="6.5" height="11.5" rx="1.5"/>'
    ),
    "rectangle.and.pencil.and.ellipsis": (
        '<path d="M15.5 9.5H4a2 2 0 0 0-2 2v6a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V13"/><path d="M5.5 14.5h.01"/>'
        '<path d="M8.5 14.5h.01"/><path d="M11.5 14.5h.01"/>'
        '<path d="M20.26 3.65 14.73 11.76 14.5 14.75l2.71-1.3 5.53-8.1a1.5 1.5 0 0 0-2.48-1.7z"/>'
    ),
    "rectangle.portrait.and.arrow.right": "log-out",
    "selection.pin.in.out": (
        '<path d="M6 4.5V17h12"/><path d="M6 7h12v12.5"/>'
        '<circle cx="6" cy="3.5" r="1.25" fill="currentColor"/><circle cx="18" cy="20.5" r="1.25" fill="currentColor"/>'
    ),
    "server.rack": WIDE + (
        '<path d="M2 9.33h20"/><path d="M2 14.67h20"/>'
        '<circle cx="17.5" cy="6.67" r=".5" fill="currentColor"/><circle cx="17.5" cy="12" r=".5" fill="currentColor"/>'
        '<circle cx="17.5" cy="17.33" r=".5" fill="currentColor"/>'
    ),
    "shippingbox": "package",
    "slash.circle": "circle-slash",
    "sparkles": (
        '<path d="M13.3 8Q13.86 14.44 20.3 15 13.86 15.56 13.3 22 12.74 15.56 6.3 15 12.74 14.44 13.3 8z"/>'
        '<path d="M7.3 5.8Q7.52 8.38 10.1 8.6 7.52 8.82 7.3 11.4 7.08 8.82 4.5 8.6 7.08 8.38 7.3 5.8z"/>'
        '<path d="M11.6 1.95Q11.75 3.65 13.45 3.8 11.75 3.95 11.6 5.65 11.45 3.95 9.75 3.8 11.45 3.65 11.6 1.95z"/>',
        FILL,
    ),
    "square": "square",
    "square.and.pencil": "square-pen",
    "square.stack.3d.up": "layers",
    "stop.circle": '<circle cx="12" cy="12" r="10"/><rect x="9" y="9" width="6" height="6" rx="1" fill="currentColor"/>',
    "terminal": TERMINAL,
    "text.bubble": "message-square-text",
    "trash": "trash-2",
    "wifi": "wifi",
    "wifi.slash": "wifi-off",
    "wrench.and.screwdriver": "wrench",
    "xmark": "x",
    "xmark.circle": "circle-x",
    "xmark.circle.fill": ("circle-x", KNOCKOUT),
}


def fetch() -> tarfile.TarFile:
    if not TARBALL.exists():
        TARBALL.parent.mkdir(parents=True, exist_ok=True)
        part = TARBALL.with_suffix(".part")
        with urllib.request.urlopen(URL) as response:
            part.write_bytes(response.read())
        part.rename(TARBALL)
    digest = hashlib.sha256(TARBALL.read_bytes()).hexdigest()
    if digest != SHA256:
        sys.exit(f"{TARBALL}: SHA-256 {digest}, expected {SHA256}")
    return tarfile.open(TARBALL)


ARGS = {"m": 2, "l": 2, "h": 1, "v": 1, "c": 6, "s": 4, "q": 4, "t": 2, "a": 7, "z": 0}
NUMBER = re.compile(r"[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?")
SEPARATOR = re.compile(r"[\s,]*")


def commands(d: str) -> list:
    """Path data as (command, numbers), reading each arc flag as one digit."""
    out, i, cmd = [], SEPARATOR.match(d).end(), None
    while i < len(d):
        if d[i].isalpha():
            cmd, i = d[i], i + 1
            if cmd.lower() not in ARGS:
                sys.exit(f"path command {cmd} in {d!r}")
        elif cmd is None or cmd in "zZ":
            sys.exit(f"bad path data {d!r}")
        args = []
        for k in range(ARGS[cmd.lower()]):
            i = SEPARATOR.match(d, i).end()
            if cmd in "aA" and k in (3, 4):
                if i >= len(d) or d[i] not in "01":
                    sys.exit(f"bad arc flag in {d!r}")
                args.append(float(d[i]))
                i += 1
                continue
            number = NUMBER.match(d, i)
            if not number:
                sys.exit(f"bad path data {d!r}")
            args.append(float(number.group()))
            i = number.end()
        out.append((cmd, args))
        cmd = {"M": "L", "m": "l"}.get(cmd, cmd)
        i = SEPARATOR.match(d, i).end()
    return out


def num(v: float) -> str:
    text = f"{v:.3f}".rstrip("0").rstrip(".")
    return "0" if text in ("-0", "") else text


def walk(cmds: list) -> list:
    """Each subpath as (points it passes through, line-only, closed)."""
    subpaths, x, y, sx, sy = [], 0.0, 0.0, 0.0, 0.0
    for cmd, args in cmds:
        rel = cmd.islower()
        c = cmd.lower()
        if c == "m":
            x, y = (x + args[0], y + args[1]) if rel else (args[0], args[1])
            sx, sy = x, y
            subpaths.append([[(x, y)], True, False])
            continue
        if not subpaths:
            sys.exit("path data must start with M")
        if c == "z":
            x, y = sx, sy
            subpaths[-1][2] = True
        elif c == "h":
            x = x + args[0] if rel else args[0]
        elif c == "v":
            y = y + args[0] if rel else args[0]
        else:
            x, y = (x + args[-2], y + args[-1]) if rel else (args[-2], args[-1])
        if c not in "lhvz":
            subpaths[-1][1] = False
        subpaths[-1][0].append((x, y))
    for sub in subpaths:
        (x0, y0), (x1, y1) = sub[0][0], sub[0][-1]
        sub[2] = sub[2] or (len(sub[0]) > 2 and math.hypot(x1 - x0, y1 - y0) < 1e-3)
    return subpaths


def path_data(node: ET.Element, where: str) -> str:
    tag = node.tag.removeprefix(SVG)
    def g(name, default=None):
        value = node.get(name, default)
        return None if value is None else float(value)

    if tag == "path":
        return node.get("d")
    if tag in ("circle", "ellipse"):
        cx, cy = g("cx", 0), g("cy", 0)
        rx, ry = (g("r"), g("r")) if tag == "circle" else (g("rx"), g("ry"))
        return f"M{num(cx - rx)} {num(cy)}a{num(rx)} {num(ry)} 0 1 0 {num(2 * rx)} 0a{num(rx)} {num(ry)} 0 1 0 {num(-2 * rx)} 0z"
    if tag == "rect":
        x, y, w, h = g("x", 0), g("y", 0), g("width"), g("height")
        rx, ry = g("rx"), g("ry")
        rx, ry = min(rx if rx is not None else ry or 0, w / 2), min(ry if ry is not None else rx or 0, h / 2)
        if not rx or not ry:
            return f"M{num(x)} {num(y)}h{num(w)}v{num(h)}h{num(-w)}z"
        arc = lambda dx, dy: f"a{num(rx)} {num(ry)} 0 0 1 {num(dx)} {num(dy)}"
        return (
            f"M{num(x + rx)} {num(y)}h{num(w - 2 * rx)}{arc(rx, ry)}v{num(h - 2 * ry)}{arc(-rx, ry)}"
            f"h{num(2 * rx - w)}{arc(-rx, -ry)}v{num(2 * ry - h)}{arc(rx, -ry)}z"
        )
    if tag == "line":
        return f"M{num(g('x1', 0))} {num(g('y1', 0))}L{num(g('x2', 0))} {num(g('y2', 0))}"
    if tag in ("polyline", "polygon"):
        values = [num(float(v)) for v in re.split(r"[\s,]+", node.get("points").strip())]
        pairs = [f"{values[i]} {values[i + 1]}" for i in range(0, len(values), 2)]
        return "M" + "L".join(pairs) + ("z" if tag == "polygon" else "")
    sys.exit(f"{where}: <{tag}> is not supported")


def elements(source, lucide: tarfile.TarFile) -> list:
    """(path data, filled) for each element a table source draws."""
    if isinstance(source, list):
        return [e for part in source for e in elements(part, lucide)]
    if source.startswith("<"):
        root, where = ET.fromstring(f'<svg xmlns="http://www.w3.org/2000/svg">{source}</svg>'), "table"
    else:
        where = f"lucide {source}"
        try:
            root = ET.fromstring(lucide.extractfile(f"package/icons/{source}.svg").read())
        except KeyError:
            sys.exit(f"{where}: no such icon in lucide-static {VERSION}")
        if root.get("viewBox") != "0 0 24 24":
            sys.exit(f"{where}: viewBox {root.get('viewBox')}")
    out = []
    for node in root:
        if node.get("transform") or node.get("stroke") not in (None, "currentColor"):
            sys.exit(f"{where}: transforms and other strokes are not supported")
        d = "".join(c + " ".join(num(a) for a in args) for c, args in commands(path_data(node, where)))
        out.append((d, node.get("fill") not in (None, "none")))
    return out


def stadium(p: tuple, q: tuple, half: float) -> str:
    """The outline a round-capped stroke from p to q covers, wound against the cut's frame."""
    length = math.hypot(q[0] - p[0], q[1] - p[1])
    ux, uy = ((q[0] - p[0]) / length, (q[1] - p[1]) / length) if length > 1e-6 else (1.0, 0.0)
    nx, ny = -uy * half, ux * half
    pt = lambda x, y: f"{num(x)} {num(y)}"
    arc = f"A{num(half)} {num(half)} 0 0 0 "
    return (
        f"M{pt(p[0] + nx, p[1] + ny)}L{pt(q[0] + nx, q[1] + ny)}{arc}{pt(q[0] + ux * half, q[1] + uy * half)}"
        f"{arc}{pt(q[0] - nx, q[1] - ny)}L{pt(p[0] - nx, p[1] - ny)}{arc}{pt(p[0] - ux * half, p[1] - uy * half)}"
        f"{arc}{pt(p[0] + nx, p[1] + ny)}Z"
    )


def cuts(d: str, width: float, where: str) -> list:
    out = []
    for points, lines_only, _ in walk(commands(d)):
        if not lines_only:
            sys.exit(f"{where}: only straight strokes can be cut out")
        segments = list(zip(points, points[1:])) or [(points[0], points[0])]
        out += ["M-1 -1H25V25H-1Z" + stadium(p, q, width / 2) for p, q in segments]
    return out


def camel(symbol: str) -> str:
    return "".join(part[:1].upper() + part[1:] for part in symbol.split("."))


def glyph(symbol: str, entry, lucide: tarfile.TarFile) -> str:
    source, *flags = entry if isinstance(entry, tuple) else (entry,)
    fill = FILL in flags or KNOCKOUT in flags
    drawn, clips = [], []
    for d, filled in elements(source, lucide):
        closed = all(sub[2] for sub in walk(commands(d)))
        if KNOCKOUT in flags and not closed:
            clips += cuts(d, STROKE, symbol)
        else:
            drawn.append(f'draw("{d}"{", fill = true" if filled or (fill and closed) else ""})')
    slash = ['draw("M2 2L22 22")'] if SLASH in flags else []
    if slash:
        clips += cuts("M2 2L22 22", STROKE * 3, symbol)
    body = slash + [f'cut("{clip}")' for clip in clips] + drawn
    if isinstance(source, list) or source.startswith("<"):
        origin = "drawn in Lucide's style" if isinstance(source, str) else f"Lucide `{source[0]}` with marks in its style"
    else:
        origin = f"Lucide `{source}`"
    notes = {KNOCKOUT: "filled, its marks cut out", FILL: "filled", SLASH: "slashed"}
    origin += "".join(f", {notes[f]}" for f in flags)
    name = camel(symbol)
    lines = "\n".join(f"            {line}" for line in body)
    return (
        f"    /** `{symbol}`: {origin}. */\n"
        f"    val {name}: ImageVector by lazy {{\n"
        f'        icon("{name}") {{\n{lines}\n        }}\n'
        f"    }}\n"
    )


def outputs() -> dict:
    lucide = fetch()
    names = sorted(GLYPHS)
    clashes = {camel(n) for n in names if sum(camel(m) == camel(n) for m in names) > 1}
    if clashes:
        sys.exit(f"names clash: {sorted(clashes)}")
    glyphs = "\n".join(glyph(n, GLYPHS[n], lucide) for n in names)
    lookup = "\n".join(f'    "{n}" -> Glyphs.{camel(n)}' for n in names)
    kotlin = (
        "package dev.heeler.android.ui\n\n"
        "import androidx.compose.ui.graphics.Color\n"
        "import androidx.compose.ui.graphics.SolidColor\n"
        "import androidx.compose.ui.graphics.StrokeCap\n"
        "import androidx.compose.ui.graphics.StrokeJoin\n"
        "import androidx.compose.ui.graphics.vector.ImageVector\n"
        "import androidx.compose.ui.graphics.vector.addPathNodes\n"
        "import androidx.compose.ui.unit.dp\n\n"
        f"// Generated by android/scripts/glyphs.py from lucide-static {VERSION}\n"
        "// (ISC License, Lucide Icons and Contributors: android/app/LICENSE-lucide.txt).\n\n"
        "/**\n"
        " * The iOS app's SF Symbols as look-alikes in Lucide's line style, one per\n"
        " * symbol and named after it. Strokes are black for callers to tint.\n"
        " */\n"
        f"object Glyphs {{\n{glyphs}}}\n\n"
        "/** The glyph for an SF Symbol name the bridge sends, or null when there is none. */\n"
        f"fun glyph(symbol: String): ImageVector? = when (symbol) {{\n{lookup}\n    else -> null\n}}\n\n"
        "private val Ink = SolidColor(Color.Black)\n\n"
        "private fun icon(name: String, paths: ImageVector.Builder.() -> Unit): ImageVector =\n"
        '    ImageVector.Builder("Glyphs.$name", 24.dp, 24.dp, 24f, 24f).apply(paths).build()\n\n'
        f"/** A stroke {num(STROKE)} wide with round caps and joins; [fill] fills it too. */\n"
        "private fun ImageVector.Builder.draw(d: String, fill: Boolean = false) {\n"
        "    addPath(\n"
        "        addPathNodes(d), fill = if (fill) Ink else null, stroke = Ink,\n"
        f"        strokeLineWidth = {num(STROKE)}f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,\n"
        "    )\n"
        "}\n\n"
        "/** Clips what follows to the frame less one stroke's outline, cutting the stroke out. */\n"
        "private fun ImageVector.Builder.cut(d: String) {\n"
        "    addGroup(clipPathData = addPathNodes(d))\n"
        "}\n"
    )
    license = lucide.extractfile("package/LICENSE").read().decode()
    return {KOTLIN: kotlin, LICENSE: license}


def main() -> None:
    check = "--check" in sys.argv
    stale = []
    for path, text in outputs().items():
        if path.exists() and path.read_text() == text:
            continue
        stale.append(path)
        if not check:
            path.write_text(text)
    if check and stale:
        sys.exit("out of date: " + ", ".join(str(p.relative_to(REPO)) for p in stale))
    print(("stale: " if check else "wrote: ") + str(len(stale)))


if __name__ == "__main__":
    main()
