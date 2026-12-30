# Answer database

Five steps, all with the Python standard library only. Raw files go to `$RAW_DIR` (default `./raw`, about 3 GB, not committed).

1. `pageviews.py`: Hebrew Wikipedia views of the last 12 months, from the monthly dumps of dumps.wikimedia.org.
2. `hewiki.py`: titles, redirects and categories of Hebrew Wikipedia, from the public SQL dumps.
3. `facts.py`: Wikidata facts (CC0) for every item with a Hebrew article, from the public QLever copy of Wikidata.
   Then `all_ranks.py`: earlier teams, parties, offices and memberships, from the Wikidata query service.
4. `build_db.py ../../app/src/main/assets/answers.db --report report.txt`: applies `categories.py` and `hand.py`.

5. `../model/embed.py`: the examples for the sentence model, needed after every change of the category names.

`synonyms.py` holds the phrasings of every category, `extra.py` members and facts that Wikidata misses.

`report.txt` lists the most viewed, middle and least viewed items of every category, for checking by eye.
The app tests (`gradle testDebugUnitTest`) run against the finished database.
