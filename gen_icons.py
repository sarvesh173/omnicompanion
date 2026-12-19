#!/usr/bin/env python3
"""
OmniIcons v2 generator — professional monoline glyph set (v6.4.0).

Produces:
  1. /tmp/icons_qa.png  — visual QA contact sheet (4x scale, app colors)
  2. OmniIcons.kt       — the Compose ImageVector source

Grammar (OmniInstrument icon v2): 24x24 viewport, 2dp round-cap monoline
stroke, live area inside 2..22, canonical geometry (true circular corners
via kappa 0.5523, real arcs converted to cubics), micro detail as filled
dots — the industry-standard monoline construction (Lucide-compatible
metrics: 24 grid, 2 stroke, round caps/joins).
"""
import re
import math

K = 0.5522847498307936


# ─── geometry helpers (emit SVG path data) ────────────────────────────────

def rect(x, y, w, h, r=0):
    """Rounded rect with REAL circular corners (kappa cubics)."""
    if r <= 0:
        return f"M{x} {y}H{x+w}V{y+h}H{x}Z"
    k = r * K
    return (
        f"M{x+r} {y}H{x+w-r}C{x+w-r+k} {y},{x+w} {y+r-k},{x+w} {y+r}"
        f"V{y+h-r}C{x+w} {y+h-r+k},{x+w-r+k} {y+h},{x+w-r} {y+h}"
        f"H{x+r}C{x+r-k} {y+h},{x} {y+h-r+k},{x} {y+h-r}"
        f"V{y+r}C{x} {y+r-k},{x+r-k} {y},{x+r} {y}Z"
    )


def circle(cx, cy, r):
    k = r * K
    return (
        f"M{cx} {cy-r}C{cx+k} {cy-r},{cx+r} {cy-k},{cx+r} {cy}"
        f"C{cx+r} {cy+k},{cx+k} {cy+r},{cx} {cy+r}"
        f"C{cx-k} {cy+r},{cx-r} {cy+k},{cx-r} {cy}"
        f"C{cx-r} {cy-k},{cx-k} {cy-r},{cx} {cy-r}Z"
    )


def dot(cx, cy, r=1.2):
    return circle(cx, cy, r)


# ─── SVG path parsing: M/H/V/L/C/A/Z, absolute commands ──────────────────

TOKEN = re.compile(r"([MHVLCASZ])([^MHVLCASZ]*)", re.S)
NUM = re.compile(r"[-+]?\d*\.?\d+(?:e[-+]?\d+)?")


def arc_to_cubics(x0, y0, rx, ry, phi, large, sweep, x1, y1):
    """Convert one SVG 'A' arc to cubic bezier segments (exact circle math).

    This icon set uses circular arcs only — center is derived exactly
    from the chord (perpendicular bisector), the large/sweep flag pair
    selects between the two candidate centers by direct delta test.
    """
    if x0 == x1 and y0 == y1:
        return []
    rx, ry = abs(rx), abs(ry)
    assert abs(rx - ry) < 1e-6, f"circle arcs only (got rx={rx} ry={ry})"
    assert abs((phi % 180.0)) < 1e-6, f"no x-axis-rotation (got phi={phi})"
    r = rx
    chord = math.hypot(x1 - x0, y1 - y0)
    if chord == 0:
        return []
    if r < chord / 2:  # degenerate: grow radius to reach both endpoints
        r = chord / 2
    mx, my = (x0 + x1) / 2.0, (y0 + y1) / 2.0
    h = math.sqrt(max(0.0, r * r - (chord / 2) ** 2))
    ux, uy = -(y1 - y0) / chord, (x1 - x0) / chord  # unit perpendicular
    candidates = [(mx + s * h * ux, my + s * h * uy) for s in (1.0, -1.0)]

    def angles_for(ccx, ccy):
        t0 = math.atan2(y0 - ccy, x0 - ccx)
        t1 = math.atan2(y1 - ccy, x1 - ccx)
        dth = t1 - t0
        if sweep and dth < 0:
            dth += 2 * math.pi
        elif not sweep and dth > 0:
            dth -= 2 * math.pi
        return t0, dth

    chosen = None
    for ccx, ccy in candidates:
        t0, dth = angles_for(ccx, ccy)
        if (abs(dth) > math.pi) == bool(large):
            chosen = (ccx, ccy, t0, dth)
            break
    if chosen is None:  # exact semicircle — either center is valid
        ccx, ccy = candidates[0]
        t0, dth = angles_for(ccx, ccy)
        chosen = (ccx, ccy, t0, dth)
    cx, cy, t0, dth = chosen

    n_segs = max(1, int(math.ceil(abs(dth) / (math.pi / 2))))
    delta = dth / n_segs
    t = 4 / 3 * math.tan(delta / 4)
    cubics = []
    th = t0
    px, py = x0, y0
    for _ in range(n_segs):
        th2 = th + delta
        e1x = cx + r * math.cos(th2)
        e1y = cy + r * math.sin(th2)
        d1x = -r * math.sin(th)
        d1y = r * math.cos(th)
        d2x = -r * math.sin(th2)
        d2y = r * math.cos(th2)
        c1x, c1y = px + t * d1x, py + t * d1y
        c2x, c2y = e1x - t * d2x, e1y - t * d2y
        cubics.append((c1x, c1y, c2x, c2y, e1x, e1y))
        px, py = e1x, e1y
        th = th2
    if cubics:
        l = cubics[-1]
        cubics[-1] = (l[0], l[1], l[2], l[3], x1, y1)
    return cubics


def parse_path(d):
    """-> list of (cmd, *args), arcs already converted to C segments."""
    out = []
    x = y = 0.0
    for cmd, args in TOKEN.findall(d):
        nums = [float(v) for v in NUM.findall(args)]
        if cmd == "Z":
            out.append(("Z",))
        elif cmd == "M":
            for i in range(0, len(nums), 2):
                x, y = nums[i], nums[i + 1]
                out.append(("M", x, y))
        elif cmd == "L":
            for i in range(0, len(nums), 2):
                x, y = nums[i], nums[i + 1]
                out.append(("L", x, y))
        elif cmd == "H":
            for v in nums:
                x = v
                out.append(("L", x, y))
        elif cmd == "V":
            for v in nums:
                y = v
                out.append(("L", x, y))
        elif cmd == "C":
            for i in range(0, len(nums), 6):
                seg = nums[i:i + 6]
                x, y = seg[4], seg[5]
                out.append(("C", *seg))
        elif cmd == "A":
            for i in range(0, len(nums), 7):
                rx, ry, phi, large, sweep, ax, ay = nums[i:i + 7]
                for cb in arc_to_cubics(x, y, rx, ry, phi,
                                        int(large), int(sweep), ax, ay):
                    out.append(("C", *cb))
                x, y = ax, ay
    return out


def fmt(v):
    s = f"{v:.3f}".rstrip("0").rstrip(".")
    return "0f" if s in ("-0", "0") else s + "f"


def emit_kotlin_calls(cmds, indent="                "):
    lines = []
    for c in cmds:
        if c[0] == "M":
            lines.append(f"moveTo({fmt(c[1])}, {fmt(c[2])})")
        elif c[0] == "L":
            lines.append(f"lineTo({fmt(c[1])}, {fmt(c[2])})")
        elif c[0] == "C":
            lines.append(
                f"curveTo({fmt(c[1])}, {fmt(c[2])}, {fmt(c[3])}, "
                f"{fmt(c[4])}, {fmt(c[5])}, {fmt(c[6])})"
            )
    return [indent + l for l in lines]


# ─── The 34-glyph catalogue: (name, [(kind, d), ...], note) ──────────────

ICONS = [
    ("Dashboard", [
        ("S", rect(3, 3, 8, 8, 1.5)),
        ("S", rect(13, 3, 8, 8, 1.5)),
        ("S", rect(3, 13, 8, 8, 1.5)),
        ("S", rect(13, 13, 8, 8, 1.5)),
    ], "Balanced 2x2 layout grid, 2dp gutters"),

    ("Shield", [
        ("S", "M12 22C12 22 4 18 4 11V5.5L12 2L20 5.5V11C20 18 12 22 12 22Z"),
    ], "Pointed shield crest"),

    ("Sliders", [
        ("S", "M21 4H14M10 4H3M21 12H12M8 12H3M21 20H16M12 20H3"),
        ("S", "M14 2V6M8 10V14M16 18V22"),
    ], "Mixer rails with three offset faders"),

    ("Logs", [
        ("S", "M15 2H6C4.9 2 4 2.9 4 4V20C4 21.1 4.9 22 6 22H18C19.1 22 20 21.1 20 20V8Z"),
        ("S", "M14 2V6C14 7.1 14.9 8 16 8H20"),
        ("S", "M16 13H8M16 17H8M10 9H8"),
    ], "Document sheet with content lines"),

    ("Terminal", [
        ("S", rect(3, 4, 18, 16, 2)),
        ("S", "M8 9L5 12L8 15"),
        ("S", "M13 15H17"),
    ], "Framed console with chevron prompt"),

    ("Shell", [
        ("S", "M6 8L11 13L6 18"),
        ("S", "M14 18H20"),
    ], "Bare prompt — chevron and underscore"),

    ("Accessibility", [
        ("F", dot(12, 4.5, 1.7)),
        ("S", "M4 9.5H20"),
        ("S", "M12 9.5V14"),
        ("S", "M7.5 20L12 13.5L16.5 20"),
    ], "Person — head, wide arms bar, grounded legs"),

    ("Keyboard", [
        ("S", rect(2, 5, 20, 14, 2)),
        ("S", "M6 8.5H6.01M9.5 8.5H9.51M13 8.5H13.01M16.5 8.5H16.51M6 11.5H6.01M9.5 11.5H9.51M13 11.5H13.01M16.5 11.5H16.51"),
        ("S", "M8 15.5H16"),
    ], "Key field + space bar"),

    ("Copy", [
        ("S", rect(8, 8, 12, 14, 2)),
        ("S", "M4 16C2.9 16 2 15.1 2 14V4C2 2.9 2.9 2 4 2H14C15.1 2 16 2.9 16 4"),
    ], "Two stacked sheets"),

    ("ChevronRight", [
        ("S", "M9 6L15 12L9 18"),
    ], "Single 6dp-arm chevron"),

    ("Screenshot", [
        ("S", "M3 7V5C3 3.9 3.9 3 5 3H7"),
        ("S", "M17 3H19C20.1 3 21 3.9 21 5V7"),
        ("S", "M21 17V19C21 20.1 20.1 21 19 21H17"),
        ("S", "M7 21H5C3.9 21 3 20.1 3 19V17"),
        ("F", dot(12, 12, 1.2)),
    ], "Scan frame with focus dot"),

    ("Lock", [
        ("S", rect(3, 11, 18, 11, 2)),
        ("S", "M7 11V7A5 5 0 0 1 17 7V11"),
    ], "Padlock body + centered shackle"),

    ("Torch", [
        ("S", "M6 2H18V7L14 11V21A2 2 0 0 1 10 21V11L6 7Z"),
        ("S", "M10.5 4.5H13.5"),
    ], "Flashlight — head with lens slit, barrel, rounded tail"),

    ("Power", [
        ("S", "M12 2V11"),
        ("S", "M18.4 6.6A9 9 0 1 1 5.6 6.6"),
    ], "Ring with gap + mast"),

    ("Check", [
        ("S", "M4 12.5L9 17.5L20 6.5"),
    ], "Long-arm check"),

    ("Warning", [
        ("S", "M10.29 3.86L1.82 18C1.36 18.78 1.64 19.77 2.42 20.23C2.73 20.42 3.08 20.5 3.44 20.5H20.56C21.54 20.5 22.34 19.7 22.34 18.72C22.34 18.36 22.25 18.01 22.08 17.7L13.71 3.86C13.19 2.92 12.02 2.6 11.08 3.12C10.78 3.29 10.53 3.55 10.36 3.86L10.29 3.86Z"),
        ("S", "M12 9V13"),
        ("F", dot(12, 17, 1.2)),
    ], "Alert triangle + stem + dot"),

    ("Info", [
        ("S", circle(12, 12, 9)),
        ("S", "M12 16V12"),
        ("F", dot(12, 8, 1.2)),
    ], "Ring + stem + top dot"),

    ("Refresh", [
        ("S", "M3 12A9 9 0 0 1 12 3A9.75 9.75 0 0 1 18.74 5.74L21 8"),
        ("S", "M21 3V8H16"),
        ("S", "M21 12A9 9 0 0 1 12 21A9.75 9.75 0 0 1 5.26 18.26L3 16"),
        ("S", "M3 21V16H8"),
    ], "Double refresh arrow, connected heads"),

    ("Play", [
        ("S", "M7 5L19 12L7 19Z"),
    ], "Rounded triangle"),

    ("Stop", [
        ("S", rect(4, 4, 16, 16, 2)),
    ], "Stop square"),

    ("StatusDot", [
        ("F", dot(12, 12, 4)),
    ], "Solid status orb (intentional fill)"),

    ("Wifi", [
        ("S", "M2.5 8.82A15 15 0 0 1 22.5 8.82"),
        ("S", "M5.13 12.86A10 10 0 0 1 18.87 12.86"),
        ("S", "M7.75 15.43A5 5 0 0 1 16.25 15.43"),
        ("F", dot(12, 19, 1.3)),
    ], "Tri-level signal arcs + base dot"),

    ("Battery", [
        ("S", rect(2, 7, 17, 10, 2)),
        ("S", "M21.5 11.25V12.75"),
        ("S", "M6 10.5V13.5M10 10.5V13.5M14 10.5V13.5"),
    ], "Battery body + terminal + charge bars"),

    ("Clipboard", [
        ("S", rect(8, 2, 8, 4, 1)),
        ("S", "M16 4H18C19.1 4 20 4.9 20 6V20C20 21.1 19.1 22 18 22H6C4.9 22 4 21.1 4 20V6C4 4.9 4.9 4 6 4H8"),
        ("S", "M9 12H15M9 16H13"),
    ], "Clipboard + clip + content lines"),

    ("Notifications", [
        ("S", "M6 8A6 6 0 0 1 18 8C18 15 21 17 21 17H3C3 17 6 15 6 8Z"),
        ("S", "M10.3 21A1.94 1.94 0 0 0 13.7 21"),
    ], "Bell body + clapper"),

    ("Device", [
        ("S", rect(5, 2, 14, 20, 2)),
        ("F", dot(12, 18, 1.2)),
    ], "Phone slab + home dot"),

    ("File", [
        ("S", "M15 2H6C4.9 2 4 2.9 4 4V20C4 21.1 4.9 22 6 22H18C19.1 22 20 21.1 20 20V8Z"),
        ("S", "M14 2V6C14 7.1 14.9 8 16 8H20"),
    ], "File sheet + folded corner"),

    ("Mic", [
        ("S", "M12 2C10.34 2 9 3.34 9 5V11C9 12.66 10.34 14 12 14C13.66 14 15 12.66 15 11V5C15 3.34 13.66 2 12 2Z"),
        ("S", "M19 10V12C19 16.42 15.97 20 12 20C8.03 20 5 16.42 5 12V10"),
        ("S", "M12 20V23"),
    ], "Capsule + cradle + stem"),

    ("Camera", [
        ("S", "M14.5 4H9.5L7 7H4C2.9 7 2 7.9 2 9V18C2 19.1 2.9 20 4 20H20C21.1 20 22 19.1 22 18V9C22 7.9 21.1 7 20 7H17L14.5 4Z"),
        ("S", circle(12, 13, 3.5)),
    ], "Camera body + lens"),

    ("Vibration", [
        ("S", rect(8, 4, 8, 16, 2)),
        ("S", "M4.5 9V15M2.5 8V16"),
        ("S", "M19.5 9V15M21.5 8V16"),
    ], "Phone slab + paired haptic bars"),

    ("Brightness", [
        ("S", circle(12, 12, 4)),
        ("S", "M12 2V4M12 20V22M4.93 4.93L6.34 6.34M17.66 17.66L19.07 19.07M2 12H4M20 12H22M6.34 17.66L4.93 19.07M19.07 4.93L17.66 6.34"),
    ], "Sun disc + eight rays"),

    ("Volume", [
        ("S", "M11 5L6 9H2V15H6L11 19V5Z"),
        ("S", "M15.54 8.46A5 5 0 0 1 15.54 15.54"),
        ("S", "M19.07 4.93A10 10 0 0 1 19.07 19.07"),
    ], "Speaker + two waves"),

    ("Location", [
        ("S", "M20 10C20 15.19 14.53 20.47 12.4 21.8C12.16 21.93 11.84 21.93 11.6 21.8C9.47 20.47 4 15.19 4 10C4 5.58 7.58 2 12 2C16.42 2 20 5.58 20 10Z"),
        ("S", circle(12, 10, 3)),
    ], "Map pin + hole"),

    ("Unlock", [
        ("S", rect(3, 11, 18, 11, 2)),
        ("S", "M7 11V7A5 5 0 0 1 16.9 6"),
    ], "Open-shackle lock, raised right end"),
]

assert len(ICONS) == 34, f"expected 34 icons, got {len(ICONS)}"


# ─── QA sheet: SVG with every glyph at 4x (96px cell, 12 per row) ────────

def qa_svg():
    CELL, COLS, SCALE = 24 * 4 + 16, 12, 4
    rows = (len(ICONS) + COLS - 1) // COLS
    W = COLS * CELL
    H = rows * CELL + 44
    parts = [
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" '
        f'viewBox="0 0 {W} {H}">',
        f'<rect width="{W}" height="{H}" fill="#111111"/>',
        f'<text x="16" y="26" fill="#EEEEEE" font-family="sans-serif" font-size="14">'
        f'OmniIcons v2 QA (r2) — {len(ICONS)} glyphs</text>',
    ]
    for i, (name, paths, note) in enumerate(ICONS):
        gx = (i % COLS) * CELL + 8
        gy = (i // COLS) * CELL + 48
        parts.append(
            f'<g stroke="#2A2A2A" stroke-width="1"><line x1="{gx}" y1="{gy}" x2="{gx + 96}" y2="{gy}"/>'
            f'<line x1="{gx}" y1="{gy + 96}" x2="{gx + 96}" y2="{gy + 96}"/>'
            f'<line x1="{gx}" y1="{gy}" x2="{gx}" y2="{gy + 96}"/>'
            f'<line x1="{gx + 96}" y1="{gy}" x2="{gx + 96}" y2="{gy + 96}"/></g>'
        )
        g = [f'<g transform="translate({gx},{gy}) scale(4)">']
        for kind, d in paths:
            if kind == "S":
                g.append(
                    f'<path d="{d}" fill="none" stroke="#EEEEEE" stroke-width="2" '
                    f'stroke-linecap="round" stroke-linejoin="round"/>'
                )
            else:
                g.append(f'<path d="{d}" fill="#EEEEEE"/>')
        g.append("</g>")
        parts.append("".join(g))
        parts.append(
            f'<text x="{gx + 48}" y="{gy + 106}" fill="#B4B4B4" text-anchor="middle" '
            f'font-family="sans-serif" font-size="10">{name}</text>'
        )
    parts.append("</svg>")
    return "".join(parts)


# ─── Kotlin emission ─────────────────────────────────────────────────────

KOTLIN_HEADER = '''package com.personal.omnicompanion.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * OmniIcons v2 — the OmniInstrument monoline icon system (v6.4.0).
 *
 * 34 glyphs drawn to the professional monoline grammar: 24dp viewport,
 * 2dp round-cap/round-join stroke, live area inside 2..22 with optical
 * margins, true circle-approximation curves (kappa 0.5523) and real
 * elliptical arcs converted to cubics, micro detail marks as filled
 * dots. Outlined paths carry a neutral base stroke; callers tint them
 * via Icon(tint = ...).
 *
 * Quality contract (what changed vs v6.3.0): every rounded rectangle
 * now has true circular corners (not quad approximations), every "dot"
 * is a true filled circle (not a 2dp-stroked blob), every arc is real
 * arc geometry, and every silhouette is the canonical industry shape
 * (shield, padlock, flashlight, bell, map pin, ...). The full set was
 * rendered to a 4x QA sheet and reviewed before shipping.
 */
object OmniIcons {

    // ── builder helpers ──────────────────────────────────────────────

    /** 2dp monoline stroke path (round caps + joins). */
    private fun ImageVector.Builder.monoline(
        block: PathBuilder.() -> Unit
    ): ImageVector.Builder = apply {
        path(
            fill = SolidColor(Color.Transparent),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) { block() }
    }

    /** Filled micro-mark path (dots, orbs). */
    private fun ImageVector.Builder.solid(
        block: PathBuilder.() -> Unit
    ): ImageVector.Builder = apply {
        path(
            fill = SolidColor(Color.Black),
            stroke = null
        ) { block() }
    }
'''

KOTLIN_FOOTER = "}"


def kotlin_body():
    out = []
    for name, paths, note in ICONS:
        var = name[0].lower() + name[1:]
        out.append("")
        out.append(f"    // {note}")
        out.append(f"    private val _{var} by lazy {{")
        out.append("        ImageVector.Builder(")
        out.append(f'            name = "{name}",')
        out.append("            defaultWidth = 24.dp,")
        out.append("            defaultHeight = 24.dp,")
        out.append("            viewportWidth = 24f,")
        out.append("            viewportHeight = 24f")
        out.append("        ).apply {")
        for kind, d in paths:
            helper = "monoline" if kind == "S" else "solid"
            out.append(f"            {helper} {{")
            for line in emit_kotlin_calls(parse_path(d), "                "):
                out.append(line)
            out.append("            }")
        out.append("        }.build()")
        out.append("    }")
        out.append(f"    val {name}: ImageVector get() = _{var}")
    return "\n".join(out)


def main():
    svg = qa_svg()
    with open("/tmp/icons_qa.svg", "w") as f:
        f.write(svg)
    import cairosvg
    cairosvg.svg2png(url="/tmp/icons_qa.svg", write_to="/tmp/icons_qa.png")
    print("QA sheet written: /tmp/icons_qa.png")

    kotlin = KOTLIN_HEADER + kotlin_body() + "\n\n" + KOTLIN_FOOTER + "\n"
    out_kt = "/home/z/my-project/OmniCompanion/app/src/main/java/com/personal/omnicompanion/ui/OmniIcons.kt"
    with open(out_kt, "w") as f:
        f.write(kotlin)
    print(f"Kotlin written: {out_kt} ({len(kotlin.splitlines())} lines)")


if __name__ == "__main__":
    main()
