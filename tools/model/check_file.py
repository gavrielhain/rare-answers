"""Writes the file that ModelTest compares with: what the Python version of the model makes of real questions."""
import os, sys
from embed import Embedder, HERE, normalize

TESTS = os.path.join(HERE, "..", "..", "app", "src", "test", "resources")
e = Embedder()
texts = []
for name in ("questions_dev.txt", "questions_more.txt"):
    for line in open(os.path.join(TESTS, name), encoding="utf-8"):
        if line.strip() and not line.startswith("#"):
            texts.append(normalize(line.split(";")[0]))
texts += ["", "abc xyz", "漢字 בעברית", "ק", "סטרפטוקוקוס פניאומוניה ראש ראשון 1948"]
with open(os.path.join(TESTS, "model_check.tsv"), "w", encoding="utf-8") as f:
    for i, t in enumerate(dict.fromkeys(texts)):
        vector = " ".join(f"{x:.3f}" for x in e(t)) if i % 10 == 0 else ""
        f.write(t + "\t" + " ".join(map(str, e.tokens(t))) + "\t" + vector + "\n")
