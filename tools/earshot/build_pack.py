"""Renders every Earshot design once into a pack the app downloads on demand (Earshot add-on).

Usage: python tools/earshot/build_pack.py OUT_DIR   (needs `pip install earshot` from github.com/Leonxlnx/earshot)
Writes OUT_DIR/index.json ([{id, desc, ms}]), OUT_DIR/s/<id with / as __>.ogg and OUT_DIR/CREDITS.md.
Earshot is MIT; its learned sounds come from CC0 / public-domain recordings (credits file lists each).
"""
import json, re, subprocess, sys, shutil, pathlib, concurrent.futures as cf, importlib.util

out = pathlib.Path(sys.argv[1])
(out / "s").mkdir(parents=True, exist_ok=True)
lines = subprocess.run(["earshot", "sounds"], capture_output=True, text=True, check=True).stdout.splitlines()
items = []
for ln in lines:
    m = re.match(r"^(\S+)\s+([\d.]+) s\s+(.*)$", ln)
    if m: items.append({"id": m[1], "ms": int(float(m[2]) * 1000), "desc": m[3].strip()})
print(len(items), "designs")

failed = []

def render(it):
    f = out / "s" / (it["id"].replace("/", "__") + ".ogg")
    r = subprocess.run(["earshot", "make", "--sound", it["id"], "--mono", "-o", str(f)], capture_output=True, text=True)
    if r.returncode == 0 and f.is_file() and f.stat().st_size > 0: return it
    if len(failed) < 3: failed.append(it["id"]); print("FAILED", it["id"], r.returncode, (r.stderr or r.stdout)[-600:], flush=True)
    return None

with cf.ThreadPoolExecutor(max_workers=2) as ex:
    done = [r for r in ex.map(render, items) if r]
print(len(done), "rendered")
if not items or len(done) < len(items) * 0.9: sys.exit("too many designs failed")
(out / "index.json").write_text(json.dumps(done, ensure_ascii=False, separators=(",", ":")))
spec = importlib.util.find_spec("earshot")
credits = []
for p in sorted(pathlib.Path(spec.submodule_search_locations[0]).rglob("CREDITS.md")):
    credits.append(f"## {p.parent.name}\n\n" + p.read_text(errors="ignore"))
(out / "CREDITS.md").write_text("# Credits (Earshot, MIT, github.com/Leonxlnx/earshot)\n\nLearned sounds come from recordings in the public domain (CC0). Listed per family below.\n\n" + "\n\n".join(credits))
