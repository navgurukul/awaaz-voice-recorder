"""Word error rate of tools/speech_eval.sh's log: python3 speech_score.py refs.tsv log.jsonl"""
import collections, json, re, sys, unicodedata

def words(s):
    s = unicodedata.normalize("NFC", s.lower()).replace("\u093c", "")  # nukta is often left out in writing
    return re.sub(r"[^\w\s\u0900-\u0d7f]|[।॥_]", " ", s.replace("'", "").replace("’", "")).split()

def errors(a, b):
    row = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        prev, row[0] = row[0], i
        for j, y in enumerate(b, 1):
            prev, row[j] = row[j], min(row[j] + 1, row[j - 1] + 1, prev + (x != y))
    return row[-1]

refs = dict(l.rstrip("\n").split("\t", 1) for l in open(sys.argv[1], encoding="utf-8") if "\t" in l)
sets = collections.defaultdict(lambda: collections.Counter())
for l in open(sys.argv[2], encoding="utf-8"):
    e = json.loads(l)
    if "rank" in e: print(" ", l.strip()); continue
    if "clip" not in e: print("  flow:", e["at"], e["flow"]); continue
    lang, ref, s = e["clip"].split("-")[0], refs.get(e["clip"], ""), sets[e["clip"].rsplit("-", 1)[0]]
    r = words(ref)
    s.update(n=1, heard=e["heard"].split("-")[0] == lang, words=len(r), file=errors(r, words(e["text"])), live=errors(r, words(e["live"])),
             sec=e["sec"], ms=e["ms"], hear=e["hearMs"]); s["mb"] = max(s["mb"], e["mb"])
    if "-v" in sys.argv or not ref: print(" ", e["clip"], "heard", e["heard"], "|", e["text"], "| ref:", ref)
for k, s in sorted(sets.items()):
    w = max(1, s["words"])
    print(f"{k}: {s['n']} clips, language right {s['heard']}/{s['n']}, WER recording {s['file']/w:.3f}, voice typing {s['live']/w:.3f}, "
          f"{s['ms']/1000/s['sec']:.2f} s of work per second of sound, hearing {s['hear']/s['n']:.0f} ms, native heap up to {s['mb']} MB")
