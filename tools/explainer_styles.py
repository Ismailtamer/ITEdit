"""Builds catalog/explainer-styles.json from a checkout of github.com/doorlessai/explainer-video (MIT).

Usage: python3 -I tools/explainer_styles.py <path to explainer-video checkout>
Only data is read (style.json: title, tagline, palette, category). No scene code is copied or run.
"""
import colorsys
import glob
import json
import os
import sys

# Hand-picked for phone-made personal and social videos (shorts, essays, stories, design looks). Left out: SaaS and
# developer launches, finance and maps, sports tactics, and engineering visuals, which suit ITEdit's use less.
ALLOW = """kinetic-stomp-drums quote-highlighter-reel year-wrapped-recap viral-retention-hook quiz-countdown-hook
day30-challenge-tracker casually-minimal-doodle satire-punch-explainer dayone-docu-essay lemmino-noir-dossier
macmave-3d-mystery mindset-minimal-ink schooloflife-vintage-collage illustrated-civilization-story
liquid-glass-manifesto swiss-kinetic teded-editorial-cutout""".split()
FX = {  # station -> caption look (names of ITEdit's own word/text effects)
    "01-product-launch": dict(wordFx="POP", wordsOnScreen=3, camera="PUSH_IN", sparkle="SHIMMER", bold=True),
    "02-viral-shorts": dict(wordFx="POP", wordsOnScreen=2, bold=True, uppercase=True, sizeFraction=0.075),
    "03-ai-tech": dict(wordFx="HIGHLIGHT", wordsOnScreen=4, reveal="BLUEPRINT", sparkle="SCAN"),
    "04-documentary": dict(wordFx="NONE", wordsOnScreen=0, camera="PULL_OUT", shadow=True),
    "05-finance-maps": dict(wordFx="BOX", wordsOnScreen=3, bold=True),
    "06-science-3d": dict(wordFx="HIGHLIGHT", wordsOnScreen=4, reveal="TRACE"),
    "07-courses-books": dict(wordFx="KARAOKE", wordsOnScreen=4),
    "08-creative-brand": dict(wordFx="POP", wordsOnScreen=3, sparkle="SHIMMER", bold=True),
}


def rgb(h):
    h = h.lstrip("#")
    return tuple(int(h[i:i + 2], 16) / 255 for i in (0, 2, 4))


def lum(h):
    r, g, b = (c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4 for c in rgb(h))
    return 0.2126 * r + 0.7152 * g + 0.0722 * b


def contrast(a, b):
    la, lb = sorted((lum(a), lum(b)), reverse=True)
    return (la + 0.05) / (lb + 0.05)


def sat(h):
    return colorsys.rgb_to_hsv(*rgb(h))[1]


def build(d):
    pal = [c.upper() for c in d["palette"] if len(c) == 7]
    bg = pal[0]
    text = max(pal + ["#FFFFFF", "#111111"], key=lambda c: contrast(c, bg))
    outline = "#000000" if lum(text) > 0.4 else "#FFFFFF"
    accent = max((c for c in pal if c != text), key=sat, default="#FFE14D")
    fx = FX[d["station"]]
    out = dict(
        id="explainer-" + d["id"], name=d["titleEn"], lang="en", source="Explainer styles (MIT)",
        why=d["taglineEn"][:160], color=text, outline=outline, outlineFraction=0.006, highlight=accent,
        box=bg if fx["wordFx"] == "BOX" else None, **fx,
    )
    return out


def main(root):
    picked = {}
    for f in sorted(glob.glob(os.path.join(root, "styles", "*", "style.json"))):
        d = json.load(open(f, encoding="utf-8"))
        if d["id"] in ALLOW:
            picked.setdefault(d["station"], []).append(d)
    styles = []
    for station, items in sorted(picked.items()):
        items.sort(key=lambda d: (d.get("featuredRank", 999), d["order"]))
        styles += [build(d) for d in items]
    out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "catalog", "explainer-styles.json")
    with open(out, "w", encoding="utf-8") as fh:
        json.dump({"styles": styles}, fh, indent=1, ensure_ascii=False)
        fh.write("\n")
    print(len(styles), "styles")


main(sys.argv[1])
