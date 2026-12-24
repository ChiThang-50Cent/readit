#!/usr/bin/env bash
# Checks that every English text has a Vietnamese translation with the same placeholders, and that
# none is left over. Needs Python 3; no Android SDK or device is used.
set -euo pipefail
cd "$(dirname "$0")/../../.."
python3 - <<'PY'
import glob, re, sys
import xml.etree.ElementTree as ET

def load(folder):
    out, problems = {}, []
    for path in sorted(glob.glob(f"app/src/main/res/{folder}/strings*.xml")):
        for node in ET.parse(path).getroot():
            if node.get("translatable") == "false":
                continue
            key = (node.tag, node.get("name"))
            if key in out:
                problems.append(f"{folder}: {key[1]} is defined twice")
            items = {i.get("quantity"): i.text or "" for i in node} if node.tag == "plurals" else {"other": node.text or ""}
            out[key] = items
            for text in items.values():
                if not text.strip():
                    problems.append(f"{folder}: {key[1]} is empty")
                if re.search(r"(?<!\\)['\"]", text):
                    problems.append(f"{folder}: {key[1]} has an unescaped quote")
    return out, problems

def placeholders(text):
    return sorted(set(re.findall(r"%\d+\$[-.0-9]*[a-z]", text)))

en, problems = load("values")
vi, more = load("values-vi")
problems += more
problems += [f"values-vi: {n} is missing" for t, n in en.keys() - vi.keys()]
problems += [f"values-vi: {n} is not in English" for t, n in vi.keys() - en.keys()]
for key in en.keys() & vi.keys():
    if placeholders(en[key]["other"]) != placeholders(vi[key]["other"]):
        problems.append(f"{key[1]}: placeholders differ")
    if key[0] == "plurals" and set(en[key]) != {"one", "other"}:
        problems.append(f"{key[1]}: English needs one and other")

code = "\n".join(open(p, encoding="utf-8").read() for p in glob.glob("app/src/main/java/vn/readit/*.java"))
used = set(re.findall(r"R\.(string|plurals)\.(\w+)", code))
untranslated = {("string", "app_language_en"), ("string", "app_language_vi")}
problems += [f"{n} is never used" for t, n in en.keys() - used]
problems += [f"{n} is used but not defined" for t, n in used - en.keys() - untranslated]
if problems:
    sys.exit("\n".join(sorted(problems)))
print(f"strings: ALL PASS ({len(en)} texts)")
PY
