#!/usr/bin/env python3
# Writes the app's strings from the desktop's translations, for the ids the app uses.
import pathlib, re, html

here = pathlib.Path(__file__).parent
locales = here.parent / "locales"
res = here / "app/src/main/res"
own = set(re.findall(r'name="(\w+)"', (res / "values/strings.xml").read_text()))
used = set()
for f in (here / "app/src/main/kotlin").rglob("*.kt"):
    used |= set(re.findall(r"\bR\.string\.(\w+)", f.read_text()))
used -= own


def messages(folder):
    out = {}
    for f in sorted(folder.glob("*.ftl")):
        for m in re.finditer(r"^([a-z][\w-]*) = (.+(?:\n[ ]+(?![.\[*}]).+)*)", f.read_text(), re.M):
            out[m[1].replace("-", "_")] = re.sub(r"\s*\n\s*", " ", m[2]).strip()
    return out


english = messages(locales / "en-US")
missing = sorted(used - english.keys())
if missing:
    raise SystemExit("no such text: " + ", ".join(missing))


# Android numbers the values in a text; English decides which is which.
def android(key, text):
    names = re.findall(r"\{ \$(\w+) \}", english[key])
    for n, name in enumerate(names, 1):
        text = text.replace("{ $%s }" % name, f"%{n}$s")
    if re.search(r"\{", text):
        return None
    if "source" in key:
        text = text.replace("Aeri", "Tunr")
    return html.escape(text, quote=False).replace("\\", "\\\\").replace("'", "\\'").replace('"', '\\"')


tags = {"he": "iw", "id": "in"}
found = []
for folder in sorted(p for p in locales.iterdir() if p.is_dir()):
    lang, _, region = folder.name.partition("-")
    texts = messages(folder)
    rows = [(k, android(k, texts[k])) for k in sorted(used) if k in texts]
    rows = [(k, v) for k, v in rows if v and v != "%1$s"]
    if folder.name == "en-US":
        name = "values"
        gone = used - {k for k, _ in rows}
        if gone:
            raise SystemExit("not plain text: " + ", ".join(sorted(gone)))
    else:
        both = lang in ("pt", "zh")
        name = f"values-{tags.get(lang, lang)}" + (f"-r{region}" if both else "")
    found.append(folder.name if lang in ("pt", "zh", "en") else lang)
    body = "".join(f'    <string name="{k}">{v}</string>\n' for k, v in rows)
    out = res / name / "shared.xml"
    out.parent.mkdir(exist_ok=True)
    out.write_text(f'<?xml version="1.0" encoding="utf-8"?>\n<resources>\n{body}</resources>\n')
rows = "".join(f'    <locale android:name="{t}" />\n' for t in found)
(res / "xml/locales.xml").write_text(f'<?xml version="1.0" encoding="utf-8"?>\n<locale-config xmlns:android="http://schemas.android.com/apk/res/android">\n{rows}</locale-config>\n')
print(len(used), "texts in", len(found), "languages")
