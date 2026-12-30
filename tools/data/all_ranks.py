#!/usr/bin/env python3
"""Step 2b: earlier values of a few properties, such as the former teams of a player.

facts.py reads only the preferred value, which for an active player is the current team alone. Here all
values that are not marked as wrong are added to the files that facts.py saved. Wikidata's own query
service (CC0) is asked in batches of the items that are known to have the property.
"""
import gzip, os, sys, time, urllib.error, urllib.parse, urllib.request
from concurrent.futures import ThreadPoolExecutor
from common import RAW, UA

URL = "https://query.wikidata.org/sparql"
PROPS = "P54 P102 P39 P463 P166".split()


def ask(p, items):
    query = "SELECT ?i ?v WHERE { VALUES ?i { " + " ".join("wd:" + i for i in items) + " } " + \
        f"?i p:{p} ?s . ?s ps:{p} ?v ; wikibase:rank ?r . FILTER(?r != wikibase:DeprecatedRank) }}"
    data = urllib.parse.urlencode({"query": query}).encode()
    for attempt in range(8):
        try:
            req = urllib.request.Request(URL, data=data, headers={"User-Agent": UA, "Accept": "text/tab-separated-values"})
            with urllib.request.urlopen(req, timeout=70) as r:
                lines = r.read().decode("utf-8").split("\n")[1:]
            return [tuple(x.strip("<>").rsplit("/", 1)[-1] for x in line.split("\t")) for line in lines if "\t" in line]
        except urllib.error.HTTPError as e:
            time.sleep(int(e.headers.get("Retry-After") or 5 * (attempt + 1)) + 1)
        except OSError:
            time.sleep(5)
    sys.exit("failed " + p)


def main():
    for p in PROPS:
        path = os.path.join(RAW, "facts", p + ".tsv.gz")
        with gzip.open(path, "rt", encoding="utf-8") as f:
            old = [tuple(line.rstrip("\n").split("\t")) for line in f]
        items = sorted({a for a, _ in old})
        with ThreadPoolExecutor(2) as pool:
            parts = pool.map(lambda i: ask(p, items[i:i + 1500]), range(0, len(items), 1500))
            rows = list(dict.fromkeys(old + [r for part in parts for r in part if r[1].startswith("Q")]))
        with gzip.open(path + ".tmp", "wt", encoding="utf-8") as f:
            f.writelines(f"{a}\t{v}\n" for a, v in rows)
        os.rename(path + ".tmp", path)
        print(p, len(old), "->", len(rows), flush=True)


if __name__ == "__main__":
    main()
