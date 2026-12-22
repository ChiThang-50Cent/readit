#!/usr/bin/env python3
"""Translate sample chapters with the app's own code and compare the results.

  run.py translate NAME   translate the samples not yet saved as NAME with the current app code
  run.py stats            automatic checks, tokens and cost of every saved result
  run.py page             write the blind reading page (review.html) for complete results

Samples: build/translation-eval/samples/<story>.txt, chapters separated by a line "=====".
Needs GEMINI_API_KEY in the environment or .env. Nothing here is packaged with the app.
"""
import base64, hashlib, json, os, pathlib, random, re, subprocess, sys, tempfile, unicodedata, urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[2]
OUT = ROOT / "build/translation-eval"
PRICE = (0.30, 2.50)  # Gemini 3.5 Flash-Lite, USD per 1M input and output tokens
# Android's own org.json: other versions escape curly quotes, which the model then copies wrongly.
JSON_JAR = ("https://repo.maven.apache.org/maven2/com/vaadin/external/google/android-json/0.0.20131108.vaadin1/android-json-0.0.20131108.vaadin1.jar",
            "dfb7bae2f404cfe0b72b4d23944698cb716b7665171812a0a4d0f5926c0fac79")


def api_key():
    if os.environ.get("GEMINI_API_KEY"): return os.environ["GEMINI_API_KEY"]
    for line in (ROOT / ".env").read_text().splitlines():
        if line.startswith("GEMINI_API_KEY="): return line.split("=", 1)[1].strip().strip("'\"")
    sys.exit("GEMINI_API_KEY missing")


def json_jar():
    path = OUT / "android-json.jar"
    if not path.exists(): path.write_bytes(urllib.request.urlopen(JSON_JAR[0], timeout=60).read())
    if hashlib.sha256(path.read_bytes()).hexdigest() != JSON_JAR[1]: sys.exit(f"SHA-256 mismatch: {path}")
    return str(path)


def translate(name):
    here, java = pathlib.Path(__file__).parent, ROOT / "app/src/main/java/vn/readit"
    files = [java / f"{n}.java" for n in ("Translator", "TranslationCheck", "Gemini", "Passages", "Language", "Reading",
                                          "ErrorCodes", "BudgetInput")]
    files += [ROOT / "tools/tests/translation-reliability/stubs/vn/readit/Library.java", *here.rglob("*.java")]
    (OUT / "results").mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="readit-translation-eval-") as tmp:
        subprocess.run(["javac", "-encoding", "UTF-8", "-proc:none", "-nowarn", "-cp", json_jar(), "-d", tmp, *map(str, files)], check=True)
        for story in stories():
            if (OUT / "results" / f"{story}.{name}.json").exists(): continue
            print(story, flush=True)
            subprocess.run(["java", "-cp", f"{tmp}{os.pathsep}{json_jar()}", "vn.readit.AppRun", str(OUT / "samples" / f"{story}.txt"),
                            str(OUT / "results" / f"{story}.{name}.json")], check=True, env={**os.environ, "GEMINI_API_KEY": api_key()})


def stories(): return sorted(p.stem for p in (OUT / "samples").glob("*.txt"))


def load(story, name):
    path = OUT / "results" / f"{story}.{name}.json"
    return json.loads(path.read_text()) if path.exists() else {"passages": [], "calls": []}


def finished():
    """Results that cover every story completely; a partial one would make the comparison unfair."""
    count = lambda n: [len(load(s, n)["passages"]) for s in stories()]
    names = sorted({p.name.split(".")[1] for p in (OUT / "results").glob("*.json")})
    return [n for n in names if count(n) == [max(column) for column in zip(*map(count, names))]]


ENGLISH = set("the and was were you your with that this have has not but for from they their what who will would could".split())


# Vietnamese syllable = optional onset + rime (tone removed). Catches garbled output such as "ngưối", "dỳ", "Thḑc".
ONSET = "ngh|ng|nh|gh|gi|kh|ph|th|tr|ch|qu|[bcdđghklmnprstvx]"
RIME = ("a|ac|ach|ai|am|an|ang|anh|ao|ap|at|au|ay|ăc|ăm|ăn|ăng|ăp|ăt|âc|âm|ân|âng|âp|ât|âu|ây|e|ec|em|en|eng|eo|ep|et|ê|êch|êm|"
        "ên|ênh|êp|êt|êu|i|ia|ich|iêc|iêm|iên|iêng|iêp|iêt|iêu|im|in|inh|ip|it|iu|o|oa|oac|oach|oai|oam|oan|oang|oanh|oao|oat|oay|"
        "oăc|oăm|oăn|oăng|oăt|oc|oe|oen|oeo|oet|oi|om|on|ong|oong|ooc|op|ot|ô|ôc|ôi|ôm|ôn|ông|ôp|ôt|ơ|ơi|ơm|ơn|ơng|ơp|ơt|u|ua|uân|uâng|uât|"
        "uây|uc|uê|uêch|uênh|ui|um|un|ung|uôc|uôi|uôm|uôn|uông|uôt|uơ|up|ut|uy|uya|uych|uyên|uyêt|uynh|uyt|uyu|ư|ưa|ưc|ưi|ưng|ươc|ươi|"
        "ươm|ươn|ương|ươp|ươt|ươu|ưt|ưu|y|yêm|yên|yêng|yêt|yêu")
SYLLABLE = re.compile(f"(?:{ONSET})?(?:{RIME})")
TONES = dict.fromkeys(map(ord, "\u0300\u0301\u0303\u0309\u0323"))


def garbled(text):
    """Words carrying Vietnamese diacritics that are not possible Vietnamese syllables."""
    bad = []
    for word in re.findall(r"[^\W\d_]+", unicodedata.normalize("NFC", text)):
        if word.isascii() or len(word) == 1: continue  # single letters are stutters: "Đ-đúng"
        plain = unicodedata.normalize("NFC", unicodedata.normalize("NFD", word.lower()).translate(TONES))
        if re.fullmatch(r"[hmu]?[ưu]m+|.*(.)\1\1.*", plain): continue  # interjections: "Hừm", "Áaaa"
        if not SYLLABLE.fullmatch(plain): bad.append(word)
    return bad


def stats():
    for n in finished():
        calls = [c for s in stories() for c in load(s, n)["calls"]]
        items = [(s, p["index"], a, b) for s in stories() for p in load(s, n)["passages"] for a, b in zip(p["paragraphs"], p["translation"])]
        chars = sum(len(a) for _, _, a, _ in items)
        cost = sum(c["input"] * PRICE[0] + c["output"] * PRICE[1] for c in calls) / 1e6
        seconds = sorted(c["seconds"] for c in calls)
        english = [b for *_, b in items if len(ENGLISH & set(re.findall(r"[a-z]+", b.lower()))) >= 2]
        odd = [(a, b) for *_, a, b in items if len(a) > 60 and not 0.6 < len(b) / len(a) < 1.6]
        broken = [(s, i, garbled(b)) for s, i, _, b in items if garbled(b)]
        speech = [(a, b) for *_, a, b in items if re.search('[“"]', a)]
        unquoted = sum(not re.search('[“”"«»]|^[-–—]', b) for _, b in speech)
        print(f"{n}: requests={len(calls)} "
              f"in={sum(c['input'] for c in calls)} out={sum(c['output'] for c in calls)} thinking={sum(c['thinking'] for c in calls)} "
              f"cost=${cost:.4f} per_1.2M_chars=${cost / chars * 1.2e6:.2f} "
              f"seconds median={seconds[len(seconds) // 2]} max={seconds[-1]} length_ratio={sum(len(b) for *_, b in items) / chars:.3f} "
              f"english={len(english)} odd_length={len(odd)} "
              f"garbled_paragraphs={len(broken)} garbled_words={sum(len(w) for *_, w in broken)} lost_quotes={unquoted}/{len(speech)}")
        for story, i, words in broken: print("   GARBLED:", story, "passage", i, " ".join(words[:12]))
        for x in english: print("   EN:", x[:160])
        for a, b in odd: print("   LEN:", a[:110], "=>", b[:110])


def tail(text, limit):
    flat = " ".join(text.split())
    return flat if len(flat) <= limit else flat[-limit:].split(" ", 1)[1]


def excerpts():
    """Two consecutive passages each; per story part, the two with the most dialogue. Orders are shuffled per excerpt."""
    rng, out, names = random.Random(20261222), [], finished()
    for story in stories():
        data = {n: load(story, n)["passages"] for n in names}
        base = data[names[0]]
        for part in sorted({p["part"] for p in base}):
            ids = [i for i, p in enumerate(base) if p["part"] == part]
            pairs = [ids[i:i + 2] for i in range(0, len(ids) - 1, 2)]
            pairs = sorted(sorted(pairs, key=lambda q: -sum(len(re.findall('[“"]', base[i]["source"])) for i in q))[:2])
            for q in pairs:
                order = list(names); rng.shuffle(order)
                join = lambda n, key: "\n\n".join(x for i in q for x in data[n][i][key])
                out.append(dict(id=len(out) + 1, story=story, part=part + 1, source=join(names[0], "paragraphs"),
                                before=tail(base[q[0] - 1]["source"], 300) if q[0] else "",
                                order=order, texts=[join(n, "translation") for n in order]))
    return out


def page():
    items = excerpts()
    (OUT / "key.json").write_text(json.dumps({e["id"]: dict(zip("ABCD", e["order"])) for e in items}, indent=1))
    blind = [{k: v for k, v in e.items() if k != "order"} for e in items]
    (OUT / "blind.json").write_text(json.dumps(blind, ensure_ascii=False, indent=1))
    payload = [dict(e, order=base64.b64encode(json.dumps(e["order"]).encode()).decode()) for e in items]
    html = pathlib.Path(__file__).with_name("review.html").read_text()
    data = json.dumps(payload, ensure_ascii=False).replace("<", "\\u003c")
    (OUT / "review.html").write_text(html.replace("/*DATA*/[]", data))
    print(OUT / "review.html", len(items), "excerpts")


if __name__ == "__main__":
    command = sys.argv[1] if len(sys.argv) > 1 else ""
    if command == "translate" and len(sys.argv) == 3: translate(sys.argv[2])
    elif command == "stats": stats()
    elif command == "page": page()
    else: sys.exit(__doc__)
