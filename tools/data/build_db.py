#!/usr/bin/env python3
"""Step 3: builds app/src/main/assets/answers.db from the raw files.

usage: build_db.py OUT.db [--report REPORT.txt] [--only key,key,...]
The build stops when a category definition points to something that does not exist, and prints
categories that came out suspiciously small.
"""
import collections, gzip, hashlib, math, os, re, sqlite3, sys, zlib
from categories import CATS
from common import RAW, load, normalize
from extra import EXTRA, EXTRA_MORE, MORE_FACETS
from synonyms import phrasings
from hand import HAND, RENAME, WRONG

HEB = re.compile("[א-ת]")
LATIN = re.compile("[A-Za-z]")
PAREN = re.compile(r"\s*\([^()]*\)\s*$")
FOLD = str.maketrans("ךםןףץ", "כמנפצ")

# Facet kinds. The numbers are stored in the database and mirrored in Model.kt.
KINDS = dict(country=1, continent=2, region=3, water=4, genre=5, award=6, team=7, sport=8, position=9, occupation=10,
             author=11, director=12, cast=13, performer=14, composer=15, creator=16, maker=17, lang=18, currency=19,
             color=20, material=21, instrument=22, religion=23, field=24, league=25, constellation=26, network=27,
             birthplace=28, party=29, conflict=30, type=31, partof=32, work=33, setting=34, capitalof=35, office=36,
             industry=37, platform=38, founder=39, range=40, mouth=41, ethnic=42, label=43, group=44, discoverer=45,
             participant=46, member=47, border=48)
PROP_KIND = {
    "P17": "country", "P27": "country", "P495": "country", "P1532": "country", "P206": "water", "P136": "genre",
    "P166": "award", "P54": "team", "P641": "sport", "P413": "position", "P106": "occupation", "P50": "author",
    "P57": "director", "P161": "cast", "P175": "performer", "P86": "composer", "P170": "creator", "P178": "maker",
    "P176": "maker", "P407": "lang", "P364": "lang", "P37": "lang", "P38": "currency", "P462": "color",
    "P186": "material", "P1303": "instrument", "P140": "religion", "P101": "field", "P118": "league",
    "P59": "constellation", "P449": "network", "P19": "birthplace", "P102": "party", "P607": "conflict",
    "P361": "partof", "P1441": "work", "P840": "setting", "P1376": "capitalof", "P39": "office", "P452": "industry",
    "P400": "platform", "P112": "founder", "P4552": "range", "P403": "mouth", "P172": "ethnic", "P264": "label",
    "P61": "discoverer", "P1344": "participant", "P463": "member", "P47": "border"}

# Groups of countries people ask about: "names": "members" (titles of Hebrew Wikipedia).
GROUPS = {
    "מרכז אמריקה|אמריקה המרכזית|אמריקה התיכונה|מרכז אמריקאית": "גואטמלה|בליז|אל סלוודור|הונדורס|ניקרגואה|קוסטה ריקה|פנמה",
    "המזרח התיכון|מזרח תיכון|מזרח תיכונית|מזרח תיכוני": "ישראל|מצרים|ירדן|לבנון|סוריה|עיראק|איראן|ערב הסעודית|תימן|עומאן|איחוד האמירויות הערביות|קטר (מדינה)|בחריין|כווית|טורקיה|קפריסין",
    "האיחוד האירופי|איחוד האירופי|החברה באיחוד האירופי|חברה באיחוד האירופי|חברה באיחוד": "אוסטריה|איטליה|אירלנד|אסטוניה|בולגריה|בלגיה|גרמניה|דנמרק|הולנד|הונגריה|יוון|לוקסמבורג|לטביה|ליטא|מלטה|סלובניה|סלובקיה|ספרד|פולין|פורטוגל|פינלנד|צ'כיה|צרפת|קפריסין|קרואטיה|רומניה|שוודיה",
    "סקנדינביה|סקנדינבית|סקנדינבי|נורדית": "שוודיה|נורווגיה|דנמרק|פינלנד|איסלנד",
    "הבלקן|בלקן|הבלקנים|בלקנית": "אלבניה|בוסניה והרצגובינה|בולגריה|יוון|מונטנגרו|מקדוניה הצפונית|סרביה|קוסובו|קרואטיה|סלובניה|רומניה",
    "הקריביים|קריביים|האיים הקריביים|איים הקריביים|קריבית|הים הקריבי|ים הקריבי": "קובה|ג'מייקה|האיטי|הרפובליקה הדומיניקנית|בהאמה|ברבדוס|טרינידד וטובגו|סנט לוסיה|סנט קיטס ונוויס|סנט וינסנט והגרנדינים|אנטיגואה וברבודה|דומיניקה|גרנדה (מדינה)",
    "אמריקה הלטינית|לטינית|לטינו אמריקאית|דרום אמריקאית לטינית": "מקסיקו|גואטמלה|הונדורס|אל סלוודור|ניקרגואה|קוסטה ריקה|פנמה|קובה|הרפובליקה הדומיניקנית|האיטי|קולומביה|ונצואלה|אקוודור|פרו|בוליביה|צ'ילה|ארגנטינה|אורוגוואי|פרגוואי|ברזיל",
    "מרכז אמריקה|אמריקה המרכזית": "גואטמלה|הונדורס|אל סלוודור|ניקרגואה|קוסטה ריקה|פנמה|בליז",
    "ללא מוצא לים|אין לה מוצא לים|בלי מוצא לים|שאין לה מוצא לים|אין לה ים|בלי ים|שאין לה ים|ללא גישה לים|ללא ים": "אוגנדה|אוזבקיסטן|אוסטריה|אזרבייג'ן|אנדורה|אסוואטיני|אפגניסטן|ארמניה|אתיופיה|בהוטן|בוטסואנה|בוליביה|בורונדי|בורקינה פאסו|בלארוס|דרום סודאן|הונגריה|הרפובליקה המרכז-אפריקאית|זמביה|זימבבואה|טג'יקיסטן|טורקמניסטן|לאוס|לוקסמבורג|לסוטו|ליכטנשטיין|מאלי|מולדובה|מונגוליה|מלאווי|מקדוניה הצפונית|נפאל|ניז'ר|סלובקיה|סן מרינו|סרביה|פרגוואי|צ'אד|צ'כיה|קוסובו|קזחסטן|קירגיזסטן|קריית הוותיקן|רואנדה|שווייץ",
    "ערבית|ערביות|מדינה ערבית|הליגה הערבית|ליגה הערבית|העולם הערבי|עולם הערבי": "מצרים|ירדן|לבנון|סוריה|עיראק|ערב הסעודית|תימן|עומאן|איחוד האמירויות הערביות|קטר (מדינה)|בחריין|כווית|לוב|תוניסיה|אלג'יריה|מרוקו|מאוריטניה|סודאן|סומליה|ג'יבוטי|קומורו",
    "המפרץ הפרסי|מפרץ הפרסי|המפרץ|נסיכויות המפרץ": "איראן|עיראק|כווית|בחריין|קטר (מדינה)|איחוד האמירויות הערביות|ערב הסעודית|עומאן",
    "נאטו|חברה בנאטו|ברית נאטו": "ארצות הברית|קנדה|הממלכה המאוחדת|צרפת|גרמניה|איטליה|ספרד|פורטוגל|בלגיה|הולנד|לוקסמבורג|דנמרק|נורווגיה|איסלנד|יוון|טורקיה|פולין|צ'כיה|הונגריה|סלובקיה|סלובניה|רומניה|בולגריה|אסטוניה|לטביה|ליטא|קרואטיה|אלבניה|מונטנגרו|מקדוניה הצפונית|פינלנד|שוודיה",
    "ברית המועצות|ברית המועצות לשעבר|ברהמ|ברהמ לשעבר": "רוסיה|אוקראינה|בלארוס|מולדובה|אסטוניה|לטביה|ליטא|גאורגיה|ארמניה|אזרבייג'ן|קזחסטן|אוזבקיסטן|טורקמניסטן|קירגיזסטן|טג'יקיסטן",
    "יוגוסלביה|יוגוסלביה לשעבר": "סרביה|קרואטיה|סלובניה|בוסניה והרצגובינה|מונטנגרו|מקדוניה הצפונית|קוסובו",
}
CONTINENT_CATS = {"Q15": "מדינות אפריקה", "Q48": "מדינות אסיה", "Q46": "מדינות אירופה"}
# Hebrew Wikipedia has only one category for both Americas and none for Oceania.
CONTINENT_LISTS = {
    "Q18": "ארגנטינה|בוליביה|ברזיל|גיאנה|אקוודור|אורוגוואי|ונצואלה|סורינאם|פרגוואי|פרו|צ'ילה|קולומביה",
    "Q49": "קנדה|ארצות הברית|מקסיקו|גואטמלה|בליז|אל סלוודור|הונדורס|ניקרגואה|קוסטה ריקה|פנמה|קובה|ג'מייקה|האיטי|הרפובליקה הדומיניקנית|איי בהאמה|"
           "ברבדוס|טרינידד וטובגו|גרנדה (מדינה)|דומיניקה|סנט לוסיה|סנט וינסנט והגרנדינים|אנטיגואה וברבודה|סנט קיטס ונוויס",
    "Q55643": "אוסטרליה|ניו זילנד|פפואה גינאה החדשה|פיג'י|איי שלמה|ונואטו|סמואה|טונגה|קיריבטי|טובאלו|נאורו|פלאו|מיקרונזיה|איי מרשל",
}
CONTINENT_NAMES = {
    "Q15": "אפריקה|אפריקאי|אפריקאית|אפריקאים|אפריקאיות|אפריקני|אפריקנית", "Q48": "אסיה|אסייתי|אסייתית|אסיאתי|אסיאתית|אסייתים|אסיאתיים|אסייתיות",
    "Q46": "אירופה|אירופאי|אירופאית|אירופי|אירופית|אירופאים|אירופיות|אירופאיות|היבשת הישנה", "Q18": "דרום אמריקה|אמריקה הדרומית|דרום אמריקאי|דרום אמריקאית|דרום אמריקאיות|אמריקה",
    "Q49": "צפון אמריקה|אמריקה הצפונית|צפון אמריקאי|צפון אמריקאית|אמריקה", "Q55643": "אוקיאניה|אוקיינוסיה",
    "Q51": "אנטארקטיקה", "Q3960": "אוקיאניה"}
# Demonyms that Wikidata lacks or that people actually type.
DEMONYMS = {
    "ישראל": "ישראלי|ישראלית|ישראלים|ישראליות|ישראליים|הארץ|ארץ ישראל|כחול לבן", "ארצות הברית": "אמריקאי|אמריקאית|אמריקאים|אמריקאיות|אמריקני|אמריקנית|ארהב|אמריקאיים|usa",
    "הממלכה המאוחדת": "בריטי|בריטית|בריטים|בריטיות|בריטניה|בריטניה הגדולה", "צרפת": "צרפתי|צרפתית|צרפתים|צרפתיות", "גרמניה": "גרמני|גרמנית|גרמנים|גרמניות",
    "איטליה": "איטלקי|איטלקית|איטלקים|איטלקיות", "ספרד": "ספרדי|ספרדית|ספרדים|ספרדיות", "רוסיה": "רוסי|רוסית|רוסים|רוסיות", "יפן": "יפני|יפנית|יפנים|יפניות", "הרפובליקה העממית של סין": "סין|סיני|סינית|סינים|סיניות|הרפובליקה העממית של סין",
    "הודו": "הודי|הודית|הודים", "ברזיל": "ברזילאי|ברזילאית|ברזילאים", "ארגנטינה": "ארגנטינאי|ארגנטינאית|ארגנטינאים", "קנדה": "קנדי|קנדית|קנדים", "אוסטרליה": "אוסטרלי|אוסטרלית|אוסטרלים",
    "הולנד": "הולנדי|הולנדית|הולנדים", "בלגיה": "בלגי|בלגית|בלגים", "שווייץ": "שוויצרי|שוויצרית|שוויצרים|שווייצרי|שווייצרית|שוויץ|שוייץ", "אוסטריה": "אוסטרי|אוסטרית|אוסטרים", "שוודיה": "שוודי|שוודית|שוודים|שבדיה|שבדי|שבדית",
    "נורווגיה": "נורווגי|נורווגית|נורבגיה|נורבגי|נורבגית", "דנמרק": "דני|דנית|דנים", "פינלנד": "פיני|פינית|פינים", "אירלנד": "אירי|אירית|אירים", "סקוטלנד": "סקוטי|סקוטית|סקוטים", "יוון": "יווני|יוונית|יוונים", "טורקיה": "טורקי|טורקית|טורקים|תורכיה|תורכי|תורכית",
    "מצרים": "מצרי|מצרית|מצריים", "ירדן": "ירדני|ירדנית", "לבנון": "לבנוני|לבנונית", "סוריה": "סורי|סורית", "איראן": "איראני|איראנית|פרס|פרסי|פרסית", "עיראק": "עיראקי|עיראקית", "פולין": "פולני|פולנית|פולנים", "אוקראינה": "אוקראיני|אוקראינית|אוקראינים", "הונגריה": "הונגרי|הונגרית|הונגרים",
    "רומניה": "רומני|רומנית|רומנים", "בולגריה": "בולגרי|בולגרית", "צ'כיה": "צכי|צכית|צכים", "סרביה": "סרבי|סרבית", "קרואטיה": "קרואטי|קרואטית|קרואטים", "פורטוגל": "פורטוגלי|פורטוגלית|פורטוגזי|פורטוגזית|פורטוגזים", "מקסיקו": "מקסיקני|מקסיקנית|מקסיקנים", "קולומביה": "קולומביאני|קולומביאנית", "אורוגוואי": "אורוגוואי|אורוגוואית|אורוגואי",
    "צ'ילה": "צילאני|צילאנית", "פרו": "פרואני|פרואנית", "דרום קוריאה": "קוריאני|קוריאנית|דרום קוריאני|דרום קוריאנית|קוריאה הדרומית", "צפון קוריאה": "צפון קוריאני|צפון קוריאנית|קוריאה הצפונית", "אתיופיה": "אתיופי|אתיופית", "מרוקו": "מרוקאי|מרוקאית|מרוקאים|מרוקני", "תאילנד": "תאילנדי|תאילנדית|תאי", "וייטנאם": "וייטנאמי|וייטנאמית",
    "דרום אפריקה": "דרום אפריקאי|דרום אפריקאית|דרום אפריקני", "ג'מייקה": "גמייקני|גמייקנית", "קובה": "קובני|קובנית", "ניגריה": "ניגרי|ניגרית", "קניה": "קנייתי|קנייתית|קניה", "ניו זילנד": "ניו זילנדי|ניו זילנדית", "איחוד האמירויות הערביות": "איחוד האמירויות|האמירויות|אמירויות|אמירתי", "ערב הסעודית": "סעודי|סעודית|סעודיה"}
# Parts of the United Kingdom, which play and compete on their own.
# The name of a city is also used for the larger area around it: the Tower Bridge is "in London".
SAME_PLACE = {"Q23306": "Q84", "Q18288160": "Q220", "Q3940419": "Q220"}
UK_PARTS = {"Q21": "אנגליה|אנגלי|אנגלית|אנגלים|אנגליות", "Q22": "סקוטלנד|סקוטי|סקוטית|סקוטים|סקוטיות",
            "Q25": "ויילס|וויילס|ולשי|ולשית|ולשים|ולשיות|וולשי|וולשית|וולשים", "Q26": "צפון אירלנד|צפון אירי|צפון אירית|צפון אירים"}


# Areas of Israel, which people ask about but which are not official districts.
# names -> (words in Hebrew Wikipedia categories, districts and sub-districts)
AREAS = {
    "צפון|הצפון|צפון הארץ|צפון ישראל": ((), ("מחוז הצפון",)),
    "דרום|הדרום|דרום הארץ|דרום ישראל": ((), ("מחוז הדרום",)),
    "מרכז|המרכז|מרכז הארץ|מרכז ישראל": ((), ("מחוז המרכז", "מחוז תל אביב")),
    "נגב|הנגב": (("הנגב", "בנגב", "נגב"), ("נפת באר שבע",)),
    "גליל|הגליל": (("הגליל", "בגליל"), ("נפת צפת", "נפת עכו")),
    "גולן|הגולן|רמת הגולן": (("הגולן", "בגולן"), ("נפת גולן",)),
    "עמק יזרעאל|העמק": (("יזרעאל",), ()),
    "שרון|השרון": (("השרון", "בשרון"), ()),
    "כרמל|הכרמל": (("הכרמל", "בכרמל"), ()),
    "ערבה|הערבה": (("הערבה", "בערבה"), ()),
    "שפלה|השפלה": (("השפלה", "בשפלה"), ()),
    "מדבר יהודה": (("יהודה מדבר",), ()),
}


def nationalities(d, demonym):
    """Hebrew Wikipedia category -> countries that its words mention: "מלחינים רוסים" -> Russia.

    Wikidata gives Tchaikovsky the Russian Empire and Rembrandt the Dutch Republic. The plural word in
    the category is what people mean by "a Russian composer".
    """
    words, plural = collections.defaultdict(set), collections.defaultdict(set)
    for q in list(d.countries) + list(UK_PARTS):
        title = PAREN.sub("", SHOWN.get(d.items[q][0], d.items[q][0]))
        for n in {title} | demonym.get(q, set()):
            m = normalize(n)
            if len(m) > 2:
                words[m].add(q)
                stem = m[:-1] if m.endswith("ת") else m
                if stem.endswith("י"):
                    plural[stem + "ם"].add(q)
                    plural[stem + "ים"].add(q)
                    plural[stem + "ות"].add(q)
                if m.endswith(("ים", "יות")):
                    plural[m].add(q)
    for bad in ("פרסים", "קטרים", "ערבים", "מערביים"):
        plural.pop(bad, None)
    known = {}
    def look(category):
        if category not in known:
            ts = normalize(category.replace("_", " ")).split()
            people, any_ = set(), set()
            for n in (1, 2, 3):
                for k in range(len(ts) - n + 1):
                    w = " ".join(ts[k:k + n])
                    before = ts[k - 1] if k else ""
                    # "צפון קוריאנים" is not South Korea; "רבנים ספרדים" is not Spain; "מחברי רומנים" is not Romania.
                    if w in plural and before not in ("דרום", "צפון", "מרכז", "מחברי", "כותבי", "סופרי") and \
                            not (w in ("ספרדים", "ליטאים", "הודים") and any(t.startswith(("רבנ", "יהוד", "חכמ", "חזנ", "פוסק", "דיינ")) for t in ts)):
                        people |= plural[w]
                        any_ |= plural[w]
                    any_ |= words.get(w, set())
                    if w[0] in "במהל" and not w.endswith(("י", "ית")):  # "in England", but not "links in English".
                        any_ |= words.get(w[1:], set())
            known[category] = (people, any_)
        return known[category]
    return look


def facts(name):
    path = os.path.join(RAW, "facts", name + ".tsv.gz")
    if not os.path.exists(path):
        raise SystemExit("missing raw file: " + path)
    with gzip.open(path, "rt", encoding="utf-8") as f:
        for line in f:
            a, _, b = line.rstrip("\n").partition("\t")
            yield a, b


UPKEEP = ("ויקיפדיה:", "ויקינתונים", "ערכים_", "דפים_", "קישורי_", "ציטוט_", "שגיאות_", "בקרת_זהויות", "קצרמר", "מדינות_וטריטוריות_דוברות")


class Data:
    def __init__(self):
        self.items = load("items.json.gz")
        for v in self.items.values():  # Maintenance categories say nothing about the subject.
            v[3] = [c for c in v[3] if not c.startswith(UPKEEP)]
        self.sub = load("subcats.json.gz")
        self._p = {}
        self.title = {v[0]: q for q, v in self.items.items()}
        self.redirect = {}
        for q, v in self.items.items():
            for r in v[2]:
                self.redirect.setdefault(r, q)
        self.members, self.children = collections.defaultdict(set), collections.defaultdict(set)
        for q, v in self.items.items():
            for c in v[3]:
                self.members[c.replace("_", " ")].add(q)
        for c, parents in self.sub.items():
            for p in parents:
                self.children[p.replace("_", " ")].add(c.replace("_", " "))
        self.subclass = collections.defaultdict(set)   # class -> direct subclasses
        self.taxa = collections.defaultdict(set)
        for f in ("P279", "tree_P279", "tree_occ", "tree_office", "tree_sub", "tree_genre"):
            for a, b in facts(f):
                self.subclass[b].add(a)
        for f in ("P171", "tree_P171"):
            for a, b in facts(f):
                self.taxa[b].add(a)
        self._desc = {}

    def p(self, prop):
        if prop not in self._p:
            d = collections.defaultdict(list)
            for a, b in facts(prop):
                d[a].append(b)
            self._p[prop] = d
        return self._p[prop]

    def desc(self, roots, tree=None):
        """All classes below the given ones, including themselves."""
        key = (roots, tree is None)
        if key not in self._desc:
            tree_ = self.subclass if tree is None else tree
            seen, todo = set(roots.split()), list(roots.split())
            while todo:
                for c in tree_[todo.pop()]:
                    if c not in seen:
                        seen.add(c)
                        todo.append(c)
            self._desc[key] = seen
        return self._desc[key]

    def cat(self, spec):
        """Members of category names; "name*N" walks N levels of sub-categories."""
        out = set()
        for part in spec.split("|"):
            name, _, depth = part.partition("*")
            level, seen = {name}, {name}
            for _ in range(int(depth or 0) + 1):
                for c in level:
                    out |= self.members.get(c, set())
                level = {x for c in level for x in self.children.get(c, ()) if x not in seen}
                seen |= level
        return out

    def also(self, cats, inside=None, name=None):
        """Members of all the category pages that match [cats]; they must also be in a page [inside] or have a [name] like this."""
        r = re.compile(cats)
        out = {q for c, m in self.members.items() if r.search(c) for q in m}
        if inside:
            out &= {q for c in inside.split("|") for q in self.members.get(c, ())}
        return {q for q in out if q in self.items and (not name or re.search(name, self.items[q][0]))}

    def exists(self, cat):
        return cat in self.members or cat in self.children

    def find(self, name):
        shown, _, title = name.partition("=")
        q = self.title.get(title or shown) or self.redirect.get(title or shown)
        return shown, q

    def having(self, prop, values):
        return {q for q, vs in self.p(prop).items() if not values.isdisjoint(vs)}


# Ranks that are groups of species rather than an animal one would name.
BIG_RANKS = set("Q37517 Q36602 Q38348 Q36732 Q5867959 Q2889003 Q713623 Q5867051 Q2136103 Q35409 Q164280 Q227936 "
                "Q1153785 Q5868144 Q6462265 Q10861678 Q21061732 Q2007442 Q2752679 Q3491997 Q1763205 Q2981883 "
                "Q6311258 Q21074316 Q3504061 Q3965313 Q14817220 Q2568288 Q19858692 Q4150646 Q5481039 Q6054237 "
                "Q2361851 Q3238261 Q6054535 Q112082101".split())


EXTRA_OF = collections.defaultdict(list)
for _keys, _names in [*EXTRA.items(), *EXTRA_MORE.items()]:
    for _k in _keys.split():
        EXTRA_OF[_k] += _names.split("|")
MORE_NAMES = collections.defaultdict(set)
# Things whose name is not translated: "Abbey Road". Elsewhere a name without Hebrew letters is left out.
LATIN_OK = set("song album band rock_band pop_band software app website video_game clothing_chain fashion social".split())
# The kind of thing, when it is written before the name but is not a part of it.
SHORT = {"cat_breed": "חתול ", "tractate": "מסכת ", "plague": "מכת ", "parasha": "פרשת ", "tribe": "שבט ", "street": "(רחוב|שדרות|שדרת) ", "street_il": "(רחוב|שדרות|שדרת) "}
# A general category that must hold everything in the special ones.
CONTAINS = {"town_il": "city_il kibbutz moshav moshava local_council arab_town_il settlement"}
# Wikipedia describes a lion as "a big cat", not as "a mammal": here one source is enough, and the answer is only marked as less sure.
ONE_SOURCE = set("mammal bird fish reptile feline butterfly dinosaur amphibian turtle whale tree flower plant arab_town_il bible_person "
                 "goalkeeper striker defender midfielder football_club board_game card_game string_inst currency orchestra phone "
                 "animated cake tank waterfall disaster moon".split())

FILMS = {"Q11424", "Q5398426", "Q7725634", "Q571", "Q482994", "Q7366"}  # film, series, book, album, song


def select(d, rule, report, group=None, names=(), cat_key=None):
    P31, P279 = d.p("P31"), d.p("P279")
    strong, weak, fixed, shown = set(), set(), set(), {}
    if "inst" in rule:
        strong |= d.having("P31", d.desc(rule["inst"]))
    if "direct" in rule:  # without subclasses, where Wikidata's class tree is too wide
        strong |= d.having("P31", set(rule["direct"].split()))
    if "sub" in rule:
        strong |= (d.desc(rule["sub"]) & d.items.keys()) - set(rule["sub"].split())
    if "occ" in rule:
        strong |= d.having("P106", d.desc(rule["occ"]))
    if "office" in rule:
        strong |= d.having("P39", d.desc(rule["office"]))
    if "taxon" in rule:
        for t in rule["taxon"].split("|"):
            _, q = d.find(t)
            if not q:
                raise SystemExit("unknown taxon " + t)
            strong |= (d.desc(q, d.taxa) & d.items.keys()) - {q}
    if "award" in rule:
        strong |= d.having("P166", d.desc(rule["award"]) | d.having("P31", d.desc(rule["award"])))
    for key, prop in (("industry", "P452"), ("party", "P102"), ("league", "P118"), ("genre", "P136"),
                      ("position", "P413"), ("heritage", "P1435")):
        if key in rule:
            strong |= d.having(prop, d.desc(rule[key]))
    if rule.get("human") and not strong and "cats" not in rule and "titles" not in rule:
        strong |= d.having("P31", {"Q5"})
    if rule.get("capital"):
        strong |= {v for q in d.countries for v in d.p("P36").get(q, ())}
    if "cats" in rule:
        for part in rule["cats"].split("|"):
            if not d.exists(part.split("*")[0]):
                report.append(f"  note: category page missing: {part}")
        weak |= d.cat(rule["cats"])
    if "also" in rule:  # Wikidata's type is too narrow: "municipality of Spain" says nothing of a city
        also = d.also(rule["also"], rule.get("also_in"), rule.get("also_name"))
        report.append(f"  also {len(also - strong)}")
        weak |= also
    else:
        also = set()
    if "need" in rule:
        need = d.desc(rule["need"])
        ok = {q for q in weak | strong if not need.isdisjoint(P31.get(q, ())) or not need.isdisjoint(P279.get(q, ())) or q in need}
        weak &= ok
        if any(k in rule for k in ("genre", "league", "taxon")):
            strong &= ok
    if rule.get("hebrew_work"):
        strong &= d.having("P407", {"Q9288"}) | d.having("P364", {"Q9288"}) | d.having("P495", {"Q801"}) | \
            {q for q, vs in d.p("P175").items() if any("Q801" in d.p("P27").get(v, ()) for v in vs)}
    out = (strong | weak) & d.items.keys()

    if rule.get("human"):
        out &= d.having("P31", {"Q5"})
    if "need_cats" in rule:
        out &= d.cat(rule["need_cats"])
    if "need_office" in rule:
        out &= d.having("P39", d.desc(rule["need_office"]))
    if "need_facet" in rule:  # only used for Hebrew first names
        pass
    if "country" in rule:
        c = {rule["country"]}
        out &= d.having("P17", c) | d.having("P27", c) | d.having("P495", c) | d.having("P1532", c) | also
    if not rule.get("human") and group in ("גאוגרפיה", "טבע", "בעלי חיים", "אוכל", "מדע", "טכנולוגיה", "מותגים", "שפה ועוד"):
        out -= d.having("P31", {"Q5"}) | d.having("P31", FILMS)
    if rule.get("ancient"):
        out = {q for q in out if (year_of(d.p("P569").get(q, ())) or -1) < 100}
    if rule.get("alive"):
        out -= d.p("P576").keys()
    if "notinst" in rule:
        out -= d.having("P31", d.desc(rule["notinst"]))
    if "notcats" in rule:
        out -= d.cat(rule["notcats"])
    if "nottaxon" in rule:
        for t in rule["nottaxon"].split("|"):
            _, q = d.find(t)
            if not q:
                raise SystemExit("unknown taxon " + t)
            out -= d.desc(q, d.taxa)
    if rule.get("species"):
        out -= d.having("P105", BIG_RANKS)
        out = {q for q in out if not re.search("(יים|אים|ניות|יות)$", PAREN.sub("", d.items[q][0]).split(" ")[0])}
    if rule.get("food"):
        out -= d.having("P31", {"Q5"} | d.desc("Q4830453") | d.desc("Q783794") | d.desc("Q43229"))
        out = {q for q in out if not re.search("^(המטבח|מטבח|תזונת|רשימת|מאכלי|קינוחי)", d.items[q][0])}
    if rule.get("singular"):
        out = {q for q in out if not re.search("(ים|יות)$", PAREN.sub("", d.items[q][0]).split(" ")[0])}
    if "notre" in rule:
        r = re.compile(rule["notre"])
        out = {q for q in out if not r.search(PAREN.sub("", d.items[q][0]))}
    if "need_name" in rule:
        r = re.compile(rule["need_name"])
        out = {q for q in out if r.search(d.items[q][0])}
    if "minviews" in rule:
        out = {q for q in out if d.items[q][1] >= rule["minviews"]}
    out = {q for q in out if not re.match("^(רשימת|רשימה|תולדות|היסטוריה של) ", d.items[q][0])}
    out -= {d.find(t)[1] for t in rule.get("drop", "").split("|") if t}
    for t in WRONG.get(cat_key, "").split("|"):
        bad = {q for q in out if t and (PAREN.sub("", d.items[q][0]) == t or hebrew_name(d, q) == t)}
        out -= bad
    # "עופות דורסים" is not a bird of prey: no category name or Wikipedia category is an answer to itself.
    own = {normalize(t) for t in names} | {normalize(t.split("*")[0]) for t in rule.get("cats", "").split("|")
                                                if re.search("(ים|ות|[ ].*)$", t.split("*")[0])} - {""}
    itself = {q for q in out if normalize(PAREN.sub("", d.items[q][0])) in own}
    if itself:
        print("ITSELF", names[0], " | ".join(d.items[q][0] for q in itself))
    out -= itself
    for t in "|".join(x for x in (rule.get("titles"), HAND.get(rule.get("hand", ""))) if x).split("|"):
        if t:
            name, q = d.find(t)
            if not q:
                print("title not found:", t)
                continue
            fixed.add(q)
            shown[q] = PAREN.sub("", name)
    for t in EXTRA_OF.get(cat_key, ()):
        name, q = d.find(t)
        if not q:
            print("extra not found:", cat_key, t)
            continue
        fixed.add(q)
        if normalize(shown.setdefault(q, name)) != normalize(name):
            MORE_NAMES[q].add(name)  # "תרנגול" and "תרנגולת" share one article.
    return out | fixed, strong | fixed, shown


# Names people really type, instead of the official article title.
SHOWN = {"הרפובליקה העממית של סין": "סין"}


FINALS = str.maketrans("ךםןףץ", "כמנפצ")
ENDINGS = ("יות", "ים", "ות", "אית", "אי", "ת", "ה", "י")


def stem(word):
    """Rough Hebrew stem, enough to match "שחקנית" with "שחקני קולנוע"."""
    word = word.translate(FINALS)
    for e in ENDINGS:
        e = e.translate(FINALS)
        if word.endswith(e) and len(word) - len(e) >= 3:
            return word[:-len(e)]
    return word


def tokens(line):
    return line.replace("_", " ").replace('"', "").replace("'", "").replace("-", " ").translate(FINALS).split()


def confirmed(d, words, ids, strong, weak, fixed):
    """Items that both sources agree on: Wikidata's class, and the title or categories in Hebrew Wikipedia.

    Skipped when Hebrew Wikipedia rarely uses the word, because then its absence says nothing.
    """
    phrases = {tuple(stem(w) for w in normalize(n.split("=")[0]).split()) for n in words}
    def fits(token, st):
        if len(st) <= 2:
            return token in (st, "ה" + st, "ב" + st, st + "ימ", st + "ות", st + "י", "ה" + st + "ימ")
        return token.startswith(st) or token[1:].startswith(st) and token[0] in "הבלומש"
    known = {}  # Many items share the same categories.
    def matches(line):
        if line not in known:
            ts = tokens(line)
            known[line] = any(all(any(fits(t, st) for t in ts) for st in ph) for ph in phrases)
        return known[line]
    seen = {q for q in ids if matches(d.items[q][0]) or any(map(matches, d.items[q][3]))}
    share = len(seen) / max(1, len(ids))
    return (seen if share >= 0.35 else (strong or weak) & ids) | (fixed & ids), share, seen


def people_names(d):
    """Hebrew first names and surnames, counted among Israeli people who have an article."""
    first, last = collections.defaultdict(list), collections.Counter()
    sex = d.p("P21")
    for q in d.having("P27", {"Q801"}) & d.having_human & d.items.keys():
        words = PAREN.sub("", d.items[q][0]).replace(",", " , ").split()
        if len(words) < 2 or "," in words or not all(re.fullmatch("[א-ת'\\-]+", w) for w in words):
            continue
        if words[0] in ("הרב", "רבי", "אבו", "דוקטור", "סמי") and words[0] != "סמי" or "-" in words[0]:
            continue
        first[words[0]].append("F" if "Q6581072" in sex.get(q, ()) else "M")
        if len(words) == 2:
            last[words[1]] += 1
        elif words[-2] in ("בן", "בר", "אבו", "בת"):
            last[" ".join(words[-2:])] += 1
        elif words[-2] not in ("אל", "דה", "ואן", "פון"):
            last[words[-1]] += 1
    out = {"first_name": {}, "surname": {}}
    def new(kind, name, n):
        q = f"Q{1_000_000_000 + zlib.crc32((kind + name).encode()) % 1_000_000_000}"
        d.items[q] = (name, n * 700, [], [])
        out[kind][q] = name
        return q
    for name, people in first.items():
        if len(people) >= 4 and len(name) > 1:
            q = new("first_name", name, len(people))
            women = people.count("F") / len(people)
            if women > 0.85 or women < 0.15:
                sex[q] = {"Q6581072" if women > 0.5 else "Q6581097"}
    for name, n in last.items():
        if n >= 4 and len(name) > 1 and len(first.get(name, ())) < 2 * n:
            new("surname", name, n)
    return out


def fame(d):
    """How well known each item is, as "visits a year" that three witnesses agree on.

    Visits to Hebrew Wikipedia are the main witness, but they also count people who looked for something
    else with the same name, or a film of this month. So they are weighed with the visits that items with
    as many Wikipedia languages usually get, and for places also as many inhabitants. Israeli items are
    compared with each other, because abroad few write about them.
    """
    links = collections.defaultdict(int)
    for q, n in facts("links"):
        links[q] = int(n)
    local = {q for p in ("P17", "P27", "P495", "P1532") for q, vs in d.p(p).items() if "Q801" in vs}
    people = d.having("P31", {"Q5"})
    pops = {}
    for q, vs in d.p("P1082").items():
        n = [float(v) for v in vs if re.match(r"^\+?[\d.]+$", v)]
        if q in d.items and q not in people and n and max(n) >= 1:
            pops[q] = math.log(max(n))
    out = {}
    for own in (True, False):
        some = [q for q in d.items if (q in local) == own]
        seen = {q: math.log(d.items[q][1] + 20) for q in some}
        by_links, guess, spread = line([(math.log(links[q] + 1), seen[q]) for q in some])
        by_people, _, _ = line([(pops[q], seen[q]) for q in some if q in pops])
        for q in some:
            x = math.log(links[q] + 1)
            usual = by_links(x)
            v = min(seen[q], guess(x) + (3 if own else 2) * spread)
            if q in pops:
                x = 0.5 * v + 0.2 * usual + 0.3 * by_people(pops[q])
            else:
                x = 0.85 * v + 0.15 * usual if own else 0.7 * v + 0.3 * usual
            out[q] = max(1, round(math.exp(x)) - 20)
    return out


def line(points):
    """For points (x, y): the y that stands as high among all y as x does among all x, the best guess of y
    (least squares, which is always closer to the average), and the usual distance from that guess."""
    n = len(points)
    mx, my = sum(x for x, _ in points) / n, sum(y for _, y in points) / n
    sx = math.sqrt(sum((x - mx) ** 2 for x, _ in points) / n) or 1
    sy = math.sqrt(sum((y - my) ** 2 for _, y in points) / n)
    slope = sum((x - mx) * (y - my) for x, y in points) / n / sx ** 2
    guess = lambda x: my + slope * (x - mx)
    return lambda x: my + sy / sx * (x - mx), guess, math.sqrt(sum((y - guess(x)) ** 2 for x, y in points) / n)


def hebrew_name(d, q):
    if d.items[q][0] in SHOWN:
        return SHOWN[d.items[q][0]]
    if d.items[q][0] in RENAME:
        return RENAME[d.items[q][0]]
    title, _, redirects, _ = d.items[q]
    name = PAREN.sub("", title).strip()
    if HEB.search(name) and not re.search("[A-Za-z]{4,}", name):
        return name
    for r in [d.label.get(q, "")] + sorted(redirects, key=len):
        r = PAREN.sub("", r).strip()
        if HEB.search(r) and not LATIN.search(r) and len(r) > 1:
            return r
    return name if HEB.search(name) else None


def main():
    out_path = sys.argv[1]
    report_path = sys.argv[sys.argv.index("--report") + 1] if "--report" in sys.argv else None
    if "--only" in sys.argv:
        keys = sys.argv[sys.argv.index("--only") + 1].split(",")
        CATS[:] = [c for c in CATS if c["key"] in keys]
    d = Data()
    d.label = dict(facts("label"))
    aliases = collections.defaultdict(list)
    for q, a in facts("alias"):
        aliases[q].append(a)
    country_rule = next(c for c in CATS if c["key"] == "country")["rule"]
    d.countries = set()
    d.countries = select(d, country_rule, [])[0]
    d.having_human = d.having("P31", {"Q5"})
    views = fame(d)
    people = people_names(d)
    for ids in people.values():  # Names have no article; their fame is the number of people who have them.
        views.update({q: d.items[q][1] for q in ids})

    report, chosen, strong_of, shown_as = [], {}, {}, {}
    for c in CATS:
        notes = []
        if c["key"] in people:
            ids = set(people[c["key"]])
            strong, shown = ids, {}
        else:
            ids, strong, shown = select(d, c["rule"], notes, c["group"], c["names"], c["key"])
        names = {}
        for q in ids:
            n = shown.get(q) or hebrew_name(d, q)
            if not n and c["key"] in LATIN_OK:
                n = shown[q] = PAREN.sub("", d.items[q][0]).strip()
            head = SHORT.get(c["key"])
            if n and head and re.match(head, n) and len(n) - re.match(head, n).end() > 1:
                MORE_NAMES[q].add(n)  # A portion that starts with נ is "נח", not "פרשת נח". Both spellings stay known.
                n = shown[q] = n[re.match(head, n).end():]
            if n:
                names[q] = n
        # One entry per name: the best known item wins.
        best = {}
        for q, n in names.items():
            k = normalize(n)
            if k and (k not in best or views[q] > views[best[k]]):
                best[k] = q
        ids = set(best.values())
        if len(ids) > 400:
            ids = {q for q in ids if views[q] >= 25 or q in shown}
        chosen[c["key"]] = ids
        agree = c["rule"].get("agree")
        sure, share, seen = confirmed(d, agree.split("|") if agree else c["names"], ids, strong, ids - strong, set(shown))
        if agree:
            ids &= seen | set(shown)
        elif share >= 0.35 and len(sure) >= 60:
            # Enough answers that both sources agree on.
            lost = sorted(ids - sure, key=lambda q: -views[q])
            notes.append(f"  dropped {len(lost)}: " + "; ".join(names[q] for q in lost[:25]))
            if c["key"] not in ONE_SOURCE:
                ids &= sure
        strong_of[c["key"]] = sure & ids
        chosen[c["key"]] = ids
        shown_as.update({q: names[q] for q in ids if q in shown})
        order = sorted(ids, key=lambda q: -views[q])
        mid = order[len(order) // 3: len(order) // 3 + 8]
        fmt = lambda l: "; ".join(names[q] + ("" if q in strong_of[c["key"]] else "*") for q in l)
        report.append(f"## {c['key']} ({c['names'][0]}) {len(ids)} agree {share:.0%} sure {len(strong_of[c["key"]])}\n  top: {fmt(order[:22])}\n  mid: {fmt(mid)}\n  low: {fmt(order[-14:])}")
        report += notes
        if len(ids) < 5:
            print("SMALL", c["key"], len(ids))
    for key, parts in CONTAINS.items():
        for part in parts.split():
            chosen[key] |= chosen[part]
            strong_of[key] |= strong_of[part]
    if "--choose" in sys.argv:
        open(report_path, "w").write("\n".join(report))
        return
    if report_path:
        open(report_path, "w").write("\n".join(report))

    used = set().union(*chosen.values())
    print("items used", len(used))

    demonym = collections.defaultdict(set)
    for q, n in facts("demonym"):
        demonym[q].add(n)
    for name, forms in DEMONYMS.items():
        _, q = d.find(name)
        if not q:
            raise SystemExit("unknown country " + name)
        demonym[q].update(forms.split("|"))
    for q, forms in UK_PARTS.items():
        demonym[q] = set(forms.split("|"))
    look = nationalities(d, demonym)

    # --- facets ---
    fac = collections.defaultdict(set)  # (kind, value) -> items
    def add(kind, value, q):
        if not re.fullmatch(r"Q\d+", value):  # "unknown value" and "no value" are blank nodes.
            return
        fac[(KINDS[kind], int(value[1:]))].add(q)

    for prop, kind in PROP_KIND.items():
        for q, vs in d.p(prop).items():
            if kind == "country" and len(set(vs)) > 1 and q in used and q not in d.having_human and q not in d.countries:
                # Several countries: trust those that Hebrew Wikipedia mentions too.
                mentioned = set().union(*(look(c)[1] for c in d.items[q][3])) if d.items[q][3] else set()
                vs = [v for v in vs if v in mentioned] or vs
            if q in used and (kind != "border" or q in d.countries):
                for v in vs:
                    if v[:1] == "Q" and v[1:].isdigit():
                        add(kind, v, q)
    for q, vs in d.p("P161").items():  # "an actor who played in ..."
        for v in vs:
            if v in used:
                add("work", q, v)
    for q in used:
        if q in d.countries:
            continue
        for c in d.items[q][3]:
            people, any_ = look(c)
            for x in people if q in d.having_human else any_ & UK_PARTS.keys():
                add("country", x, q)
    # Continents: taken from the curated category tree, because Wikidata lists overseas territories too.
    cont = collections.defaultdict(set)
    for c, cats in CONTINENT_CATS.items():
        for q in d.cat(cats) & d.countries:
            cont[q].add(c)
    for c, titles in CONTINENT_LISTS.items():
        for t in titles.split("|"):
            q = d.find(t)[1]
            if q not in d.countries:
                print("CONTINENT", c, "not a country:", t)
            cont[q].add(c)
    languages = chosen.get("language", set())
    for q in used:
        if q in d.countries:
            for c in cont[q]:
                add("continent", c, q)
            continue
        own = [c for c in d.p("P30").get(q, ()) if c in CONTINENT_NAMES]
        homes = {x for prop in ("P17", "P27", "P1532", "P495") for x in d.p(prop).get(q, ()) if x in d.countries}
        got = set(own)
        if not own:
            for h in homes:
                if len(cont[h]) == 1:
                    got |= cont[h]
            if q in languages and (len(got) > 1 or any(len(cont[h]) > 1 for h in homes)):
                got = set()  # Wikidata lists every country with a few speakers.
        for c in got:
            add("continent", c, q)
    areas = {}
    for n, (words, districts) in enumerate(AREAS.values()):
        for t in districts:
            q = d.find(t)[1]
            if not q:
                print("AREA not found:", t)
            areas.setdefault(q, set()).add(-(100 + n))
    parents = collections.defaultdict(set)
    for f in ("P131", "tree_P131"):
        for a, b in facts(f):
            parents[a].add(b)
    for q in used:
        if q in parents and q not in d.having_human:
            seen, todo = set(), [q]
            while todo and len(seen) < 25:
                for x in parents.get(todo.pop(), ()):
                    if x not in seen and x not in d.countries:
                        seen.add(x)
                        todo.append(x)
            seen |= {SAME_PLACE[x] for x in seen if x in SAME_PLACE}
            for x in seen:
                add("region", x, q)
                for n in areas.get(x, ()):
                    fac[(KINDS["group"], n)].add(q)
                if x in UK_PARTS:
                    add("country", x, q)
    for q in used:
        if q not in d.having_human and "Q801" in d.p("P17").get(q, ()):
            ts = {w for c in d.items[q][3] for w in normalize(c.replace("_", " ")).split()}
            text = " | ".join(c.replace("_", " ") for c in d.items[q][3])
            for n, (words, _) in enumerate(AREAS.values()):
                if ts.intersection(words) or words == ("יהודה מדבר",) and "מדבר יהודה" in text:
                    fac[(KINDS["group"], -(100 + n))].add(q)
    # Kinds: the classes above each item, three levels up at most.
    up = collections.defaultdict(set)
    for b, subs in d.subclass.items():
        for a in subs:
            up[a].add(b)
    for q in used:
        level = set(d.p("P31").get(q, ())) | set(d.p("P279").get(q, ()))
        seen = set(level)
        for _ in range(2):
            level = {x for y in level for x in up.get(y, ())} - seen
            seen |= level
        for x in seen:
            if x != "Q5":
                add("type", x, q)
    for kv in [kv for kv, qs in fac.items() if kv[0] == KINDS["type"] and len(qs) > 8000]:
        del fac[kv]  # "legal person", "work": too general to ask about.
    group_ids = {-(100 + n): names for n, names in enumerate(AREAS)}
    for n, (names, cats) in enumerate(GROUPS.items()):
        members = set()
        for t in cats.split("|"):
            q = d.find(t)[1]
            if q not in d.countries:
                print("GROUP", names.split("|")[0], "not a country:", t)
            members.add(q)
        group_ids[-(n + 1)] = names
        for q in used:
            if q in members or members.intersection(d.p("P17").get(q, ())):
                fac[(KINDS["group"], -(n + 1))].add(q)
    for color, qid in (("צהובים", "Q943"), ("לבנים", "Q23444"), ("סגולים", "Q3257809"), ("ורודים", "Q429220"),
                       ("כחולים", "Q1088"), ("אדומים", "Q3142"), ("ירוקים", "Q3133")):
        for q in d.cat(f"פרחים {color} בארץ ישראל") & used:
            add("color", qid, q)

    # Which regional council a village belongs to: Wikidata knows only some of them.
    council = {d.items[q][0]: q for q in chosen["regional_council"]}
    for q in used:
        for c in d.items[q][3]:
            if c.startswith("מועצה_אזורית_") and (x := council.get(c.replace("_", " "))) and "Q801" in d.p("P17").get(q, ()):
                add("region", x, q)
    # "The Eastern Front" is a part of the second world war, so its battles are too.
    whole = d.p("P361")
    for q in used:
        seen, todo = set(), list(whole.get(q, ()))
        while todo and len(seen) < 12:
            x = todo.pop()
            if x not in seen:
                seen.add(x)
                todo += whole.get(x, ())
        for x in seen:
            add("partof", x, q)
    fac.pop((KINDS["type"], 212434), None)  # Wikidata calls airsoft an Olympic sport; extra.py has the real list
    for n, ((kind, names), titles) in enumerate(MORE_FACETS.items()):
        group_ids[-(1000 + n)] = names
        for t in titles.split("|"):
            q = d.find(t)[1]
            if q and q in used:
                fac[(KINDS[kind], -(1000 + n))].add(q)
            else:
                print("more facets: not in the database:", names.split("|")[0], t)

    # --- names of facet values ---
    value_names = collections.defaultdict(set)
    extra = collections.defaultdict(set)
    for prop in PROP_KIND:
        path = os.path.join(RAW, "facts", f"name_{prop}.tsv.gz")
        if os.path.exists(path):
            for q, n in facts("name_" + prop):
                extra[q].add(n)
    kinds_by_id = {v: k for k, v in KINDS.items()}
    HEADS = ("סרט", "סרטי", "סדרת", "סדרה", "מוזיקת", "משחק", "משחקי", "ספר", "ספרות", "ספרי", "שיר", "שירי", "תוכנית", "מוזיקה", "רומן", "להקת")
    MAKERS = ("author", "director", "cast", "performer", "composer", "creator", "discoverer", "founder")
    famous = {}
    rows_name = set()
    for (kind, value) in fac:
        k = kinds_by_id[kind]
        if value < 0:
            names = set(group_ids[value].split("|"))
        else:
            q = f"Q{value}"
            names = set(extra.get(q, ()))
            if q in d.items:
                title = PAREN.sub("", d.items[q][0])
                names.add(title)
                if k in MAKERS and q in d.having_human and " " in title and "," not in title:
                    last = title.split()[-1]
                    if len(last) > 2 and famous.get((k, last), (0,))[0] < views.get(q, 0):
                        famous[k, last] = (views.get(q, 0), value)
                names.update(PAREN.sub("", r) for r in d.items[q][2][:12])
                names.update(aliases.get(q, ())[:8])
            if q in UK_PARTS:
                names = set(UK_PARTS[q].split("|"))
            if k == "country":
                names |= demonym.get(q, set())
            if k == "continent":
                names |= set(CONTINENT_NAMES.get(q, "").split("|"))
            if k == "genre":
                names |= {n.split(" ", 1)[1] for n in list(names) if " " in n and n.split(" ", 1)[0] in HEADS}
            if k == "award":
                for n in list(names):
                    w = n.split()
                    cut = next((i for i, x in enumerate(w) if i and x.startswith("ל") and len(x) > 3), len(w))
                    names.add(" ".join(w[:cut]))
                    if w[0] == "פרס" and cut > 1:
                        names.add(" ".join(w[1:cut]))
                        names.add(" ".join(w[1:]))
        for n in names:
            m = normalize(n)
            if max(m, default="") > "\uffff":
                continue
            if len(m) > 1 and HEB.search(m) or m.isalnum() and len(m) > 1:
                rows_name.add((m, kind, value))
                if kind == KINDS["office"] and re.match("(ה?שר|סגן שר) ", m):  # "שר החינוך של ישראל" is asked as "שר החינוך".
                    rows_name.add((re.sub(" (הישראלי|של ישראל|ישראל|בממשלת ישראל)$", "", m), kind, value))
    # "ורדי" alone means the best known Verdi among the composers.
    for (k, last), (_, value) in famous.items():
        rows_name.add((normalize(last), KINDS[k], value))
    named = {(k, v) for _, k, v in rows_name}
    fac = {kv: qs for kv, qs in fac.items() if kv in named}
    print("facet values", len(fac), "links", sum(map(len, fac.values())), "names", len(rows_name))

    write(out_path, d, chosen, strong_of, shown_as, fac, rows_name, aliases, views, used)


def year_of(values):
    ys = [int(m[1]) for v in values if (m := re.match(r"^(-?\d{1,4})-", v))]
    return min(ys) if ys else None


def write(path, d, chosen, strong_of, shown_as, fac, rows_name, aliases, views, used):
    if os.path.exists(path):
        os.remove(path)
    db = sqlite3.connect(path)
    db.executescript("""
    PRAGMA page_size=4096; PRAGMA journal_mode=OFF;
    CREATE TABLE meta(k TEXT PRIMARY KEY, v TEXT) WITHOUT ROWID;
    CREATE TABLE item(id INTEGER PRIMARY KEY, name TEXT NOT NULL, fame INTEGER NOT NULL, len INTEGER NOT NULL,
      gender INTEGER, birth INTEGER, death INTEGER, year INTEGER, population INTEGER, size REAL);
    CREATE TABLE category(id INTEGER PRIMARY KEY, key TEXT NOT NULL, name TEXT NOT NULL, grp TEXT NOT NULL, size INTEGER NOT NULL,
      classes TEXT NOT NULL);
    CREATE TABLE cat_name(norm TEXT NOT NULL, cat INTEGER NOT NULL, gender INTEGER, doubtful INTEGER NOT NULL, adds TEXT,
      PRIMARY KEY(norm, cat)) WITHOUT ROWID;
    CREATE TABLE member(cat INTEGER NOT NULL, item INTEGER NOT NULL, sure INTEGER NOT NULL, PRIMARY KEY(cat, item)) WITHOUT ROWID;
    CREATE TABLE facet(kind INTEGER NOT NULL, value INTEGER NOT NULL, item INTEGER NOT NULL, PRIMARY KEY(kind, value, item)) WITHOUT ROWID;
    CREATE TABLE facet_name(norm TEXT NOT NULL, kind INTEGER NOT NULL, value INTEGER NOT NULL, PRIMARY KEY(norm, kind, value)) WITHOUT ROWID;
    CREATE TABLE alias(norm TEXT NOT NULL, item INTEGER NOT NULL, PRIMARY KEY(norm, item)) WITHOUT ROWID;
    """)
    P = d.p
    size = {}
    for prop in ("P2043", "P2044", "P2046", "P2048"):  # length, elevation, area, height in SI units
        for q, v in facts("num_" + prop):
            try:
                size.setdefault(q, float(v))
            except ValueError:
                pass
    # Heights for mountains and lengths for rivers matter more than areas.
    for prop, cats in (("P2044", ("mountain", "volcano", "mountain_il")), ("P2043", ("river", "bridge", "canal")), ("P2046", ("country", "lake", "island", "us_state", "sea")), ("P2048", ("skyscraper", "tower"))):
        ids = set().union(*(chosen.get(c, ()) for c in cats))
        for q in ids:
            size.pop(q, None)
        for q, v in facts("num_" + prop):
            if q in ids:
                size[q] = max(float(v), size.get(q, 0))
    rows = []
    for q in used:
        name = shown_as.get(q) or hebrew_name(d, q)
        pops = [int(float(v)) for v in P("P1082").get(q, ()) if re.match(r"^\+?[\d.]+$", v)]
        sex = P("P21").get(q, ())
        rows.append((int(q[1:]), name, views[q], sum(ch.isalnum() for ch in normalize(name)),
                     2 if "Q6581072" in sex or "Q1052281" in sex else 1 if "Q6581097" in sex else None,
                     year_of(P("P569").get(q, ())), year_of(P("P570").get(q, ())) or (9999 if P("P570").get(q) else None),
                     next((y for p in ("P577", "P571", "P580", "P585") if (y := year_of(P(p).get(q, ()))) is not None), None), max(pops) if pops else None, size.get(q)))
    db.executemany("INSERT INTO item VALUES(?,?,?,?,?,?,?,?,?,?)", sorted(rows))
    for n, c in enumerate(CATS, 1):
        r = c["rule"]
        classes = " ".join(("P106:" + x for x in r["occ"].split()) if "occ" in r else ("P31:" + x for x in r.get("inst", "").split()))
        db.execute("INSERT INTO category VALUES(?,?,?,?,?,?)",
                   (n, c["key"], c["names"][0].split("=")[0], c["group"], len(chosen[c["key"]]), classes))
        women = any(x.endswith("=gender:f") for x in c["names"])
        for text, flt, doubtful in phrasings(c):
            gender = {"gender:f": 2, "gender:m": 1}.get(flt)
            if not flt and women and not re.search("(ים|ות|[^א]י)$", text.split()[0]):
                gender = 1  # "סופר" is a man; "סופרים" can be anyone.
            db.execute("INSERT OR IGNORE INTO cat_name VALUES(?,?,?,?,?)",
                       (normalize(text), n, gender, int(doubtful), flt if flt and gender is None else None))
        db.executemany("INSERT INTO member VALUES(?,?,?)",
                       sorted((n, int(q[1:]), int(q in strong_of[c["key"]])) for q in chosen[c["key"]]))
    db.executemany("INSERT INTO facet VALUES(?,?,?)", sorted((k, v, int(q[1:])) for (k, v), qs in fac.items() for q in qs))
    db.executemany("INSERT INTO facet_name VALUES(?,?,?)", sorted(rows_name))
    al = set()
    for q in used:
        names = {shown_as.get(q) or hebrew_name(d, q), PAREN.sub("", d.items[q][0]), *d.items[q][2][:10], *aliases.get(q, ())[:6], *MORE_NAMES.get(q, ())}
        for n in names:
            m = normalize(PAREN.sub("", n))
            if m and max(m) < "\uffff" and "\u0307" not in m:  # A Turkish capital İ becomes two characters here only. Android and Java see two characters beyond that.
                al.add((m, int(q[1:])))
    db.executemany("INSERT INTO alias VALUES(?,?)", sorted(al))
    db.execute("INSERT INTO meta VALUES('created', date('now'))")
    db.commit()
    db.execute("ANALYZE")
    db.commit()
    db.execute("VACUUM")
    digest = hashlib.sha256()
    for t in ("item", "category", "cat_name", "member", "facet", "facet_name", "alias"):
        for row in db.execute(f"SELECT * FROM {t}"):
            digest.update(repr(row).encode())
    db.execute("INSERT INTO meta VALUES('hash', ?)", (digest.hexdigest()[:16],))
    db.commit()
    db.close()
    open(path + ".version", "w").write(digest.hexdigest()[:16])
    print("database", os.path.getsize(path) // 1024, "KB")


if __name__ == "__main__":
    main()
