"""Shared helpers of the data pipeline."""
import gzip, json, os, re, sys, time, unicodedata, urllib.error, urllib.parse, urllib.request

RAW = os.environ.get("RAW_DIR") or os.path.join(os.path.dirname(os.path.abspath(__file__)), "raw")
UA = "RareAnswersDataBuilder/1.0 (offline trivia dataset build)"

_DROP = re.compile("[\u0591-\u05BD\u05BF\u05C1\u05C2\u05C4\u05C5\u05C7\"'\u05F3\u05F4\u2019\u2018\u201C\u201D`\u00B4"
                   "\u200B-\u200F\u202A-\u202E\u2066-\u2069\uFEFF]")


def normalize(text):
    """Must stay identical to HebrewText.normalize() in the app."""
    text = _DROP.sub("", text)
    text = "".join(c.lower() if (c.isalpha() or unicodedata.category(c) == "Nd") else " " for c in text)
    return " ".join(text.split())


def sparql(query, timeout=70, tries=6):
    """Runs a query on the Wikidata Query Service and returns rows of dicts."""
    data = urllib.parse.urlencode({"query": query}).encode()
    for attempt in range(tries):
        try:
            req = urllib.request.Request(
                "https://query.wikidata.org/sparql", data=data,
                headers={"User-Agent": UA, "Accept": "text/tab-separated-values"})
            with urllib.request.urlopen(req, timeout=timeout) as r:
                lines = r.read().decode("utf-8").split("\n")
            head = [h.lstrip("?") for h in lines[0].split("\t")]
            return [dict(zip(head, map(_value, l.split("\t")))) for l in lines[1:] if l]
        except Exception as e:
            print("sparql retry", attempt, repr(e)[:120], file=sys.stderr, flush=True)
            time.sleep(5 * (attempt + 1))
    raise RuntimeError("query failed: " + query[:200])


def _value(v):
    if v.startswith("<"):
        return v[1:-1].replace("http://www.wikidata.org/entity/", "").replace("http://www.wikidata.org/prop/direct/", "")
    if v.startswith('"'):
        body = v[1:v.rindex('"')]
        return body.replace('\\"', '"').replace("\\t", " ").replace("\\n", " ").replace("\\\\", "\\")
    return v


def load(name):
    with gzip.open(os.path.join(RAW, name), "rt", encoding="utf-8") as f:
        return json.load(f)


def save(name, obj):
    with gzip.open(os.path.join(RAW, name), "wt", encoding="utf-8", compresslevel=4) as f:
        json.dump(obj, f, ensure_ascii=False)
