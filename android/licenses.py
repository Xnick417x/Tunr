#!/usr/bin/env python3
# Lists the open-source software in the app with its license texts, for the credits screen.
import hashlib, json, pathlib, subprocess, sys, time, urllib.error, urllib.request

here = pathlib.Path(__file__).resolve().parent
fonts = here.parent / "assets/fonts"
texts, items = [], []
seen = {}


def text(body):
    body = "\n".join(line.rstrip() for line in body.replace("\r", "").split("\n")).strip()
    key = hashlib.sha256(" ".join(body.split()).encode()).hexdigest()
    if key not in seen:
        seen[key] = len(texts)
        texts.append(body)
    return seen[key]


meta = json.loads(subprocess.run(["cargo", "metadata", "--format-version=1", "--locked", "--filter-platform=aarch64-linux-android"], cwd=here / "engine", check=True, capture_output=True, text=True).stdout)
nodes = {n["id"]: n for n in meta["resolve"]["nodes"]}
todo, used = [meta["resolve"]["root"]], set()
while todo:
    at = todo.pop()
    if at in used:
        continue
    used.add(at)
    todo += [d["pkg"] for d in nodes[at]["deps"] if any(k["kind"] is None for k in d["dep_kinds"])]
apache = None
missing = []
for p in sorted((p for p in meta["packages"] if p["id"] in used and p["source"]), key=lambda p: p["name"].lower()):
    root = pathlib.Path(p["manifest_path"]).parent
    files = sorted(f for f in root.iterdir() if f.is_file() and f.name.lower().startswith(("license", "licence", "copying", "copyright", "notice", "unlicense")))
    # The JavaScript engine's own license lies beside its C code.
    files += sorted(root.glob("quickjs/LICENSE*"))
    found = [text(f.read_text(errors="replace")) for f in files]
    if apache is None:
        apache = next((i for f, i in zip(files, found) if f.name == "LICENSE-APACHE" and "TERMS AND CONDITIONS" in texts[i]), None)
    if not found:
        missing.append(p["name"])
    items.append({"name": f'{p["name"]} {p["version"]}', "license": p["license"] or "See text", "link": p["repository"] or f'https://crates.io/crates/{p["name"]}', "texts": found})
if apache is None:
    raise SystemExit("no Apache license text found")
homes = {i["link"]: i["texts"] for i in items if i["texts"]}
for i in items:
    if not i["texts"]:
        i["texts"] = homes.get(i["link"], [])
    if not i["texts"] and "Apache-2.0" in i["license"]:
        i["texts"] = [apache]
left = [i["name"] for i in items if not i["texts"]]
print("without a license file:", ", ".join(missing) or "none", "| without any text:", ", ".join(left) or "none", file=sys.stderr)

android = {
    "AndroidX and Jetpack Compose": "https://developer.android.com/jetpack",
    "Media3 and ExoPlayer": "https://github.com/androidx/media",
    "Kotlin, coroutines and serialization": "https://github.com/JetBrains/kotlin",
    "Coil": "https://github.com/coil-kt/coil",
    "OkHttp and Okio": "https://github.com/square/okhttp",
    "Guava": "https://github.com/google/guava",
}
libs = [{"name": n, "license": "Apache-2.0", "link": u, "texts": [apache]} for n, u in android.items()]
names = {"dmsans": "DM Sans", "figtree": "Figtree", "googlesansflex": "Google Sans Flex", "instrumentsans": "Instrument Sans", "inter": "Inter", "lucide": "Lucide icons"}
faces = [{"name": names[k], "license": "ISC" if k == "lucide" else "OFL-1.1", "texts": [text((fonts / f"LICENSE-{k}.txt").read_text())]} for k in names]
# Code inside the desktop app's own sources: its script solver, and the moving background.
parts = [("yt-dlp/ejs", "0.9.0", "LICENSE", "Unlicense"), ("meriyah/meriyah", "v7.4.2", "LICENSE.md", "ISC"), ("davidbonnet/astring", "v1.9.0", "LICENSE", "MIT"), ("better-lyrics/kawarp", "master", "LICENSE", "MIT")]
inside = []


# GitHub's file server is overloaded now and then.
def fetch(url, tries=5):
    for n in range(tries):
        try:
            with urllib.request.urlopen(url, timeout=30) as r:
                return r.read().decode()
        except urllib.error.URLError as e:
            if n == tries - 1 or getattr(e, "code", 500) < 500:
                raise
            time.sleep(5 * 2**n)


for repo, tag, file, kind in parts:
    inside.append({"name": repo.split("/")[1], "license": kind, "link": f"https://github.com/{repo}", "texts": [text(fetch(f"https://raw.githubusercontent.com/{repo}/{tag}/{file}"))]})
gpl = {"license": "GPL-3.0", "texts": [text((here.parent / "LICENSE").read_text())]}
apps = [{"name": "Tunr", "link": "https://github.com/Xnick417x/Tunr", **gpl}, {"name": "Aeri", "link": "https://github.com/grapedjuice/ytm-rs", **gpl}]
json.dump({"items": apps + faces + libs + inside + items, "texts": texts}, sys.stdout, ensure_ascii=False, separators=(",", ":"))
