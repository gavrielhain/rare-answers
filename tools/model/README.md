# Sentence model

Compares a question with example questions of every category, for phrasings that the synonym table does not have.
It runs on the phone with ONNX Runtime (MIT license). Nothing is sent anywhere.

Model: [intfloat/multilingual-e5-small](https://huggingface.co/intfloat/multilingual-e5-small), MIT license, 384 numbers per sentence.
`prune.py` cut the vocabulary from 250,000 pieces to the 7,424 that Hebrew questions need, and the weights were quantized to 8 bits: 24 MB.

Chosen by a test on 298 Hebrew questions (the right category is first / among the first four):

| model | first | first four |
|---|---|---|
| multilingual-e5-small | 88.9% | 98.3% |
| the same, cut and quantized | 89.6% | 98.3% |
| potion-multilingual | 83.8% | 96.0% |
| paraphrase-multilingual-MiniLM-L12 | 72.7% | 86.9% |
| granite-embedding-107m-multilingual | 72.1% | 91.6% |

Files in `app/src/main/assets/model`: `questions.onnx`, `pieces.tsv` (vocabulary), `examples.bin` (vectors of the examples).

- `embed.py`: writes `examples.bin`. Run it after every change of `categories.py`, `synonyms.py` or `missing.py`.
- `check_file.py`: writes the file that `ModelTest` compares the Kotlin version with.
- `missing.py`: questions about things that the database has no category for.

The examples come from `tools/data/synonyms.py`. Every category has at least 15, but only some are written by hand:
478 of the 549 categories have fewer than 15 real phrasings, and the rest is the same names after other opening words.
