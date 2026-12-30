#!/usr/bin/env python3
"""Extract Hebrew Wikipedia pageviews (human users, last 12 months) from the
official Wikimedia monthly dumps.

The monthly files hold every wiki (about 4 GB each) sorted by wiki code. bzip2
blocks are independent, so we binary-search the file with HTTP range requests
and download only the he.wikipedia slice.

Usage: pageviews.py OUT.tsv.gz YYYY-MM [YYYY-MM ...]
"""
import bz2, collections, gzip, sys, time, urllib.request
from concurrent.futures import ThreadPoolExecutor

BASE = "https://dumps.wikimedia.org/other/pageview_complete/monthly/{y}/{y}-{m}/pageviews-{y}{m}-user.bz2"
UA = {"User-Agent": "RareAnswersDataBuilder/1.0 (offline trivia dataset build)"}
MAGIC = 0x314159265359
WIKI = b"he.wikipedia "


def fetch(url, start=None, end=None, head=False):
    headers = dict(UA)
    if start is not None:
        headers["Range"] = f"bytes={start}-{end}"
    for attempt in range(8):
        try:
            req = urllib.request.Request(url, headers=headers, method="HEAD" if head else "GET")
            with urllib.request.urlopen(req, timeout=120) as r:
                return int(r.headers["Content-Length"]) if head else r.read()
        except Exception as e:  # network hiccup or throttling: back off and retry
            print("retry", url[-28:], e, file=sys.stderr)
            time.sleep(3 * (attempt + 1))
    raise RuntimeError("cannot fetch " + url)


def align(buf):
    """Return a byte-aligned bzip2 stream starting at the first block in buf."""
    # The magic number may start at any bit offset; test the 8 alignments.
    best = None
    window = buf[:3_000_000]
    n = int.from_bytes(window, "big")
    for shift in range(8):
        shifted = ((n << shift) & ((1 << (8 * len(window))) - 1)).to_bytes(len(window), "big")
        i = shifted.find(MAGIC.to_bytes(6, "big"))
        if i >= 0 and (best is None or i * 8 + shift < best):
            best = i * 8 + shift
    if best is None:
        return None
    byte, shift = divmod(best, 8)
    rest = buf[byte:]
    n = int.from_bytes(rest, "big")
    rest = ((n << shift) & ((1 << (8 * len(rest))) - 1)).to_bytes(len(rest), "big")
    return b"BZh9" + rest


def decode(buf):
    data = align(buf)
    if data is None:
        return b""
    d = bz2.BZ2Decompressor()
    out = []
    for i in range(0, len(data), 1 << 18):
        try:
            out.append(d.decompress(data[i:i + (1 << 18)]))
        except (OSError, EOFError):
            break
    return b"".join(out)


def first_line(url, pos, size):
    text = decode(fetch(url, pos, min(size - 1, pos + 2_500_000)))
    lines = text.split(b"\n", 2)
    return lines[1] if len(lines) > 2 else b"\xff"


def month(ym):
    y, m = ym.split("-")
    url = BASE.format(y=y, m=m)
    size = fetch(url, head=True)
    lo, hi = 0, size
    while hi - lo > 4_000_000:  # find the last position whose line sorts before he.wikipedia
        mid = (lo + hi) // 2
        if first_line(url, mid, size) < WIKI:
            lo = mid
        else:
            hi = mid
    views = collections.Counter()
    pos, tail, step, started = lo, b"", 24_000_000, False
    # Overlap chunks by 2 MB so that no block is lost at a boundary; blocks are
    # de-duplicated by remembering the last title processed.
    buf = b""
    raw = bytearray()
    while True:
        raw += fetch(url, pos, min(size - 1, pos + step - 1))
        pos += step
        end = first_line(url, min(pos, size - 3_000_000), size)
        if end > b"he.wikipedia\xff" or pos >= size:
            raw += fetch(url, pos, min(size - 1, pos + 2_000_000)) if pos < size else b""
            break
    for line in decode(bytes(raw)).split(b"\n"):
        if line.startswith(WIKI):
            p = line.split(b" ")
            if len(p) >= 5 and p[-2].isdigit():
                views[p[1].decode("utf-8", "replace")] += int(p[-2])
    print(ym, "titles", len(views), "views", sum(views.values()), file=sys.stderr, flush=True)
    return views


def main():
    """Writes: title, views of all months, and a steady yearly number.

    News, a premiere or a tournament can bring a page a year of visits in one month. The steady number
    leaves out the two highest months, so that such a month does not make an item "well known".
    """
    out, months = sys.argv[1], sys.argv[2:]
    each = []
    with ThreadPoolExecutor(2) as ex:  # the dumps server allows few connections
        each = list(ex.map(month, months))
    total = collections.Counter()
    for v in each:
        total.update(v)
    with gzip.open(out, "wt", encoding="utf-8") as f:
        for t, v in total.most_common():
            by_month = sorted(m[t] for m in each)
            calm = by_month[:-2] if len(by_month) > 4 else by_month
            f.write(f"{t}\t{v}\t{round(sum(calm) * 12 / len(calm))}\n")


if __name__ == "__main__":
    main()
