#!/usr/bin/env python3
# Prints the player clients of an innertube.rs as JSON for a signed fix: clients.py <file>
# With a second file, only those that differ from the ones in it.
import json, re, sys


def clients(path):
    text = open(path, encoding="utf-8").read()
    words = dict(re.findall(r'const (\w+): &str = "([^"]*)";', text))
    found = {}
    for body in re.findall(r"const \w+: Client = Client \{(.*?)\};", text, re.S):
        # Aeri's have no maker of their own: all are Apple's.
        c = {"make": "Apple"}
        for key, said, number, name in re.findall(r'(\w+): (?:"([^"]*)"|Some\((\d+)\)|(\w+))', body):
            if number:
                c[key] = int(number)
            elif name and name != "None":
                c[key] = words[name]
            elif not name:
                c[key] = said
        missing = {"name", "id", "version", "ua", "model", "os", "os_version"} - c.keys()
        if missing:
            sys.exit(f"{path}: a client lacks {', '.join(sorted(missing))}")
        found[c["name"]] = c
    if not found:
        sys.exit(f"{path}: no clients found")
    return found


theirs = clients(sys.argv[1])
ours = clients(sys.argv[2]) if len(sys.argv) > 2 else {}
print(json.dumps([c for name, c in theirs.items() if ours.get(name) != c]))
