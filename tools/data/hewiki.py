#!/usr/bin/env python3
"""Step 1: every Hebrew Wikipedia article that has a Wikidata item.

Reads the official hewiki SQL dumps plus the pageview file and writes items.json.gz:
  qid -> [title, views, [redirect titles], [category names]]
and subcats.json.gz: category -> [parent categories].
"""
import collections, gzip, os, re
from common import RAW, save

ROW = re.compile(r"\((\d+),((?:'(?:[^'\\]|\\.)*'|[^'()])*)\)")
STR = re.compile(r"'((?:[^'\\]|\\.)*)'|([^,']+)")


def rows(name):
    path = os.path.join(RAW, f"hewiki-latest-{name}.sql.gz")
    with gzip.open(path, "rt", encoding="utf-8", errors="replace") as f:
        for line in f:
            if line.startswith("INSERT INTO") or line.startswith("("):
                for m in ROW.finditer(line):
                    yield int(m[1]), [
                        s.replace("\\'", "'").replace('\\"', '"').replace("\\\\", "\\") if s or not o else o
                        for s, o in STR.findall(m[2])]


def main():
    qid = {}
    hidden = set()
    for page, (prop, value, *_) in ((p, v) for p, v in rows("page_props") if len(v) >= 2):
        if prop == "wikibase_item":
            qid[page] = value
        elif prop == "disambiguation":
            hidden.add(page)
    title, redirect, cat_title = {}, {}, {}
    for page, v in rows("page"):
        if v[0] == "0":
            (redirect if v[2] == "1" else title)[page] = v[1]
        elif v[0] == "14":
            cat_title[page] = v[1]
    target = {}
    for page, v in rows("redirect"):
        if v[0] == "0" and page in redirect:
            target[redirect[page]] = v[1] if len(v) < 4 or v[3] in ("", "NULL") else None
    views = collections.Counter()
    with gzip.open(os.path.join(RAW, "pageviews.tsv.gz"), "rt", encoding="utf-8") as f:
        for line in f:
            t, _, n = line.rstrip("\n").split("\t")  # the steady number, see pageviews.py
            # Visits through a redirect count for the article itself.
            views[target.get(t) or t] += int(n)
    names = collections.defaultdict(list)
    for r, t in target.items():
        if t:
            names[t].append(r.replace("_", " "))
    lt = {i: v[1] for i, v in rows("linktarget") if v[0] == "14"}
    cats, parents = collections.defaultdict(list), collections.defaultdict(list)
    for page, v in rows("categorylinks"):
        c = lt.get(int(v[-1]))
        if c:
            if page in title:
                cats[page].append(c)
            elif page in cat_title:
                parents[cat_title[page]].append(c)
    items = {}
    for page, t in title.items():
        q = qid.get(page)
        if q and page not in hidden:
            items[q] = [t.replace("_", " "), views[t], names.get(t, []), cats[page]]
    print("articles", len(title), "items", len(items), "categories", len(parents))
    save("items.json.gz", items)
    save("subcats.json.gz", parents)


if __name__ == "__main__":
    main()
