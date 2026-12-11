#!/usr/bin/env python3
"""Builds the ITEdit element/template catalog (P3-06e). Standard library only.

  build_catalog.py --builtin feature/editor/src/main/assets/catalog/builtin.json   # curated set shipped in the APK
  build_catalog.py --full out/catalog.json                                         # + every upstream set (CI, weekly)

catalog/curated.json is the hand-edited source: colours are "#RRGGBB" or "#AARRGGBB" and are written as the signed
ARGB ints TitleStyle uses. --full adds every Noto animated emoji, Fluent 3D emoji, Tabler and Phosphor icon that
exists upstream today. Set GITHUB_TOKEN to avoid API rate limits.
"""
import argparse, concurrent.futures, datetime, json, os, re, sys, urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
COLOR_KEYS = {"color", "outlineColor", "shadowColor", "boxColor", "gradientColor", "glowColor"}
ARABIC_WORDS = re.compile(r"mosque|kaaba|crescent|moon|lantern|camel|palm|prayer|desert|tea|coffee|dates|rose|hands|star-and")


def argb(v):
    if not (isinstance(v, str) and v.startswith("#")):
        return v
    h = v[1:]
    if len(h) == 6:
        h = "FF" + h
    n = int(h, 16)
    return n - (1 << 32) if n >= 1 << 31 else n


def colours(o):
    if isinstance(o, dict):
        return {k: (argb(v) if k in COLOR_KEYS else colours(v)) for k, v in o.items()}
    if isinstance(o, list):
        return [colours(v) for v in o]
    return o


def get(url, data=True):
    req = urllib.request.Request(url, headers={"User-Agent": "itedit-catalog"})
    tok = os.environ.get("GITHUB_TOKEN")
    if tok and "api.github.com" in url:
        req.add_header("Authorization", "Bearer " + tok)
    if not data:
        req.method = "HEAD"
    with urllib.request.urlopen(req, timeout=30) as r:
        return r.read() if data else r.status


def tree(repo):
    return [e["path"] for e in json.loads(get(f"https://api.github.com/repos/{repo}/git/trees/HEAD?recursive=1"))["tree"]]


def title(name):
    return name.replace("-", " ").replace("_", " ").strip().capitalize()


def item(s, p, n, sec, tags):
    return {"s": s, "p": p, "n": n, "sec": sec + (["arabic"] if ARABIC_WORDS.search(p.lower()) else []), "t": tags}


def fluent():
    out = []
    for p in tree("microsoft/fluentui-emoji"):
        m = re.fullmatch(r"assets/([^/]+)/(?:Default/)?3D/[^/]+_3d(?:_default)?\.png", p)
        if m:
            out.append(item("fluent", p[len("assets/"):], m.group(1), ["emoji3d"], [m.group(1).lower()]))
    return out


def icons():
    out = []
    for p in tree("tabler/tabler-icons"):
        m = re.fullmatch(r"icons/(outline|filled)/([a-z0-9-]+)\.svg", p)
        if m:
            name = m.group(2)
            sec = ["social"] if name.startswith("brand-") else ["icons"]
            label = title(name.removeprefix("brand-")) + (" (filled)" if m.group(1) == "filled" else "")
            out.append(item("tabler", p[len("icons/"):], label, sec, [name.replace("-", " ")]))
    for p in tree("phosphor-icons/core"):
        m = re.fullmatch(r"assets/fill/([a-z0-9-]+)-fill\.svg", p)
        if m:
            name = m.group(1)
            sec = ["social"] if name.endswith("-logo") else ["icons"]
            out.append(item("phosphor", p[len("assets/"):], title(name) + " (solid)", sec, [name.replace("-", " ")]))
    return out


def noto():
    """Every fully-qualified emoji from Unicode's list that has an animated Noto version (HEAD each)."""
    text = get("https://unicode.org/Public/emoji/latest/emoji-test.txt").decode()
    cands = []
    for line in text.splitlines():
        m = re.match(r"([0-9A-F ]+)\s*; fully-qualified\s*# \S+ E[\d.]+ (.+)", line)
        if m and "skin tone" not in m.group(2):
            code = "_".join(c.lower() for c in m.group(1).split())
            cands.append((code, m.group(2)))

    def check(c):
        try:
            return c if get(f"https://fonts.gstatic.com/s/e/notoemoji/latest/{c[0]}/lottie.json", data=False) == 200 else None
        except Exception:
            return None

    with concurrent.futures.ThreadPoolExecutor(32) as ex:
        found = [c for c in ex.map(check, cands) if c]
    return [item("noto", f"{code}/lottie.json", name.capitalize(), ["animated"], [name]) for code, name in found]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--builtin")
    ap.add_argument("--full")
    a = ap.parse_args()
    cat = colours(json.load(open(os.path.join(ROOT, "catalog", "curated.json"), encoding="utf-8")))
    if a.builtin:
        json.dump(cat, open(a.builtin, "w", encoding="utf-8"), ensure_ascii=False, separators=(",", ":"))
    if a.full:
        seen = {e["s"] + "/" + e["p"] for e in cat["elements"]}
        for e in noto() + fluent() + icons():
            if e["s"] + "/" + e["p"] not in seen:
                seen.add(e["s"] + "/" + e["p"])
                if not e["t"]:
                    e.pop("t")
                cat["elements"].append(e)
        cat["updated"] = datetime.date.today().isoformat()
        os.makedirs(os.path.dirname(os.path.abspath(a.full)), exist_ok=True)
        json.dump(cat, open(a.full, "w", encoding="utf-8"), ensure_ascii=False, separators=(",", ":"))
        print(len(cat["elements"]), "elements,", len(cat["templates"]), "templates", file=sys.stderr)


if __name__ == "__main__":
    main()
