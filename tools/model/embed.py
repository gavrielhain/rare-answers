"""Turns the example questions of every category into vectors for the app.

Run after build_db.py: python3 tools/model/embed.py. Needs numpy and onnxruntime.
Writes assets/model/examples.bin: count and dimension (little endian int32), then the category number of every
example (int16, 0 = "no such category"), then the vectors (int8, the real value times SCALE).
"""
import os, sqlite3, struct, sys
import numpy as np
import onnxruntime as ort

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "data"))
from categories import CATS
from common import normalize
from missing import MISSING
from synonyms import examples

ASSETS = os.path.join(HERE, "..", "..", "app", "src", "main", "assets", "model")
SCALE = 400


class Embedder:
    """The same steps as SentenceModel.kt."""

    def __init__(self, folder=ASSETS):
        lines = open(os.path.join(folder, "pieces.tsv"), encoding="utf-8").read().split("\n")
        self.prefix = [int(x) for x in lines[0].split("\t")[1].split()]
        self.pieces = {}
        for i, line in enumerate(lines[1:]):
            if line:
                piece, score = line.split("\t")
                self.pieces[piece] = (i, float(score))
        self.longest = max(map(len, self.pieces))
        self.unknown = min(s for _, s in self.pieces.values()) - 10
        options = ort.SessionOptions()
        options.intra_op_num_threads = 1
        self.session = ort.InferenceSession(os.path.join(folder, "questions.onnx"), options)

    def tokens(self, text):
        t = "\u2581" + text.replace(" ", "\u2581")
        n = len(t)
        best, back = [0.0] + [-1e9] * n, [None] * (n + 1)
        for i in range(n):
            for size in range(1, min(self.longest, n - i) + 1):
                x = self.pieces.get(t[i:i + size])
                if x and x[0] > 3 and best[i] + x[1] > best[i + size]:
                    best[i + size], back[i + size] = best[i] + x[1], (i, x[0])
            if best[i] + self.unknown > best[i + 1]:
                best[i + 1], back[i + 1] = best[i] + self.unknown, (i, 3)
        out, i = [], n
        while i > 0:
            i, k = back[i]
            if not (k == 3 and out and out[-1] == 3):
                out.append(k)
        return [0] + self.prefix + out[::-1] + [2]

    def __call__(self, text):
        ids = np.array([self.tokens(text)], dtype=np.int64)
        feed = {"input_ids": ids, "attention_mask": np.ones_like(ids), "token_type_ids": np.zeros_like(ids)}
        y = self.session.run(None, feed)[0][0].mean(0)
        return y / np.linalg.norm(y)


def rows():
    out = [(n, normalize(t)) for n, c in enumerate(CATS, 1) for t in examples(c)] + [(0, normalize(t)) for t in MISSING]
    return list(dict.fromkeys(out))


def main():
    from multiprocessing import Pool
    todo = rows()
    with Pool(4) as pool:
        vectors = np.array(pool.map(work, [t for _, t in todo], chunksize=100))
    data = np.clip(np.round(vectors * SCALE), -127, 127).astype(np.int8)
    with open(os.path.join(ASSETS, "examples.bin"), "wb") as f:
        f.write(struct.pack("<ii", *data.shape))
        f.write(np.array([n for n, _ in todo], dtype="<i2").tobytes())
        f.write(data.tobytes())
    print(data.shape, "largest", np.abs(vectors).max())


_model = None


def work(text):
    global _model
    _model = _model or Embedder()
    return _model(text)


if __name__ == "__main__":
    main()
