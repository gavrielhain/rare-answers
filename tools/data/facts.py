#!/usr/bin/env python3
"""Step 2: Wikidata facts for every item that has a Hebrew Wikipedia article.

Uses the public QLever endpoint, which holds a full copy of Wikidata (CC0) and answers one
"whole property" query in a few seconds. The server gives every client a time budget and says how
long to wait when it is used up; we wait exactly as told. Each query is saved as one file, so the
script can be stopped and started again.
"""
import gzip, os, re, sys, time, urllib.error, urllib.parse, urllib.request
from common import RAW, UA

URL = "https://qlever.dev/api/wikidata"
OUT = os.path.join(RAW, "facts")
PREFIX = """PREFIX wd: <http://www.wikidata.org/entity/> PREFIX wdt: <http://www.wikidata.org/prop/direct/>
PREFIX p: <http://www.wikidata.org/prop/> PREFIX psn: <http://www.wikidata.org/prop/statement/value-normalized/>
PREFIX wikibase: <http://wikiba.se/ontology#> PREFIX schema: <http://schema.org/>
PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#> PREFIX skos: <http://www.w3.org/2004/02/skos/core#>
"""
ART = "?s schema:isPartOf <https://he.wikipedia.org/> ; schema:about ?i . "

PROPS = """P31 P279 P106 P171 P17 P27 P495 P30 P131 P21 P166 P569 P570 P571 P576 P577 P136 P57 P50 P175 P86 P161
P54 P641 P413 P1303 P407 P364 P1376 P462 P1082 P112 P452 P178 P176 P170 P140 P39 P101 P1532 P118 P59 P186 P138 P206
P264 P19 P449 P37 P38 P102 P607 P1344 P172 P400 P2094 P1435 P1441 P361 P61 P840 P141 P183 P105 P1411 P463 P123 P366
P246 P1086 P403 P4552 P58 P800 P1546 P1412 P47 P36 P580 P585""".split()
# Values whose Hebrew names are needed even when they have no Hebrew article.
NAMED = "P166 P54 P136 P413 P641 P118 P17 P495 P131 P206 P452 P39 P101 P140 P462 P186 P449 P102 P37 P38 P400 P407".split()

QUERIES = {p: f"SELECT ?i ?v WHERE {{ {ART} ?i wdt:{p} ?v }}" for p in PROPS}
QUERIES |= {
    "tree_P279": f"SELECT DISTINCT ?i ?v WHERE {{ {ART.replace('?i', '?x')} ?x wdt:P31/wdt:P279* ?i . ?i wdt:P279 ?v }}",
    "tree_occ": f"SELECT DISTINCT ?i ?v WHERE {{ {ART.replace('?i', '?x')} ?x wdt:P106/wdt:P279* ?i . ?i wdt:P279 ?v }}",
    "tree_office": f"SELECT DISTINCT ?i ?v WHERE {{ {ART.replace('?i', '?x')} ?x wdt:P39/wdt:P279* ?i . ?i wdt:P279 ?v }}",
    "tree_sub": f"SELECT DISTINCT ?i ?v WHERE {{ {ART.replace('?i', '?x')} ?x wdt:P279/wdt:P279* ?i . ?i wdt:P279 ?v }}",
    "tree_genre": f"SELECT DISTINCT ?i ?v WHERE {{ {ART.replace('?i', '?x')} ?x wdt:P136/wdt:P279* ?i . ?i wdt:P279 ?v }}",
    "tree_P171": f"SELECT DISTINCT ?i ?v WHERE {{ {ART.replace('?i', '?x')} ?x wdt:P171+ ?i . ?i wdt:P171 ?v }}",
    "tree_P131": f"SELECT DISTINCT ?i ?v WHERE {{ {ART.replace('?i', '?x')} ?x wdt:P131+ ?i . ?i wdt:P131 ?v }}",
    "links": "SELECT ?i ?v WHERE { " + ART + " ?i wikibase:sitelinks ?v }",
    "alias": "SELECT ?i ?v WHERE { " + ART + " ?i skos:altLabel ?v . FILTER(LANG(?v) = \"he\") }",
    "label": "SELECT ?i ?v WHERE { " + ART + " ?i rdfs:label ?v . FILTER(LANG(?v) = \"he\") }",
    "demonym": "SELECT ?i ?v WHERE { ?i wdt:P1549 ?v . FILTER(LANG(?v) = \"he\") }",
}
QUERIES |= {f"num_{p}": f"SELECT ?i ?v WHERE {{ {ART} ?i p:{p}/psn:{p}/wikibase:quantityAmount ?v }}"
            for p in ("P2043", "P2044", "P2046", "P2048")}
QUERIES |= {f"name_{p}": f"SELECT DISTINCT ?i ?v WHERE {{ {ART.replace('?i', '?x')} ?x wdt:{p} ?i . "
            f"?i rdfs:label|skos:altLabel ?v . FILTER(LANG(?v) = \"he\") }}" for p in NAMED}


def fetch(query):
    data = urllib.parse.urlencode({"query": PREFIX + query}).encode()
    while True:
        req = urllib.request.Request(URL, data=data, headers={"User-Agent": UA, "Accept": "text/tab-separated-values"})
        try:
            with urllib.request.urlopen(req, timeout=170) as r:
                return r.read().decode("utf-8")
        except urllib.error.HTTPError as e:
            body = e.read().decode("utf-8", "replace")
            wait = re.search(r"retry in (\d+)", body)
            if e.code != 429 and not wait:
                raise RuntimeError(body[:400])
            seconds = int(wait[1]) + 5 if wait else 60
            print("budget used up, waiting", seconds, "s", flush=True)
            time.sleep(seconds)


def clean(v):
    v = v.strip()
    if v.startswith("<"):
        return v[1:-1].rsplit("/", 1)[-1]
    if v.startswith('"'):
        return v[1:v.rindex('"')].replace('\\"', '"').replace("\\\\", "\\")
    return v


def save(name, lines):
    path = os.path.join(OUT, name + ".tsv.gz")
    with gzip.open(path + ".tmp", "wt", encoding="utf-8", compresslevel=4) as f:
        for line in lines:
            f.write(line + "\n")
    os.rename(path + ".tmp", path)


def main():
    """Several properties go into one request: the server counts requests against its time budget."""
    os.makedirs(OUT, exist_ok=True)
    todo = [n for n in QUERIES if not os.path.exists(os.path.join(OUT, n + ".tsv.gz"))]
    simple = [n for n in todo if not n.startswith("tree_")]
    batches = [simple[i:i + 12] for i in range(0, len(simple), 12)] + [[n] for n in todo if n.startswith("tree_")]
    for batch in batches:
        start = time.time()
        parts = []
        for name in batch:
            body = QUERIES[name].split("WHERE", 1)[1].strip()
            parts.append('{ ' + body[1:-1] + f' BIND("{name}" AS ?p) }}')
        try:
            lines = fetch("SELECT DISTINCT ?p ?i ?v WHERE { " + " UNION ".join(parts) + " }").split("\n")[1:]
        except Exception as e:
            print("FAILED", batch, repr(e)[:300], flush=True)
            time.sleep(5)
            continue
        out = {name: [] for name in batch}
        for line in lines:
            if line.count("\t") >= 2:
                p, a, b = line.split("\t", 2)
                out[clean(p)].append(f"{clean(a)}\t{clean(b)}")
        for name, rows in out.items():
            save(name, rows)
        print({k: len(v) for k, v in out.items()}, f"{time.time() - start:.1f}s", flush=True)
        time.sleep(1)
    print("facts done", flush=True)


if __name__ == "__main__":
    main()
