# Progress

- [x] Milestone 1: the bubble reads and shows the question from the browser (no answers yet)
- [x] Milestone 2: categories end to end (question, category + filters, answers by rarity)
- [x] Milestone 3: 549 categories, about 192,000 items, built from Wikidata and Hebrew Wikipedia
- [x] Learning (belts, accepted / rejected, export / import), practice mode, live Wikidata, in-app updates
- [x] 395 sample questions, 394 understood; page text to answer: under 100 ms
- [x] Emulator check of the complete app: page text, image questions, panel with an open keyboard
- [x] First test on a real Galaxy A35 (Android 16): failed, questions were not read and no answers came
- Fixing round 2:
  - [x] Self-update: check at start and from settings, dialog, progress, system installer, same signing key checked in every build
  - [x] Check screen with a report to copy, bubble state always visible, smooth dragging, comes back after the system closed the app
  - [x] Reading: all windows and nodes, pixel-art text recognition, area marking, stability, tap to fix
        (56 imitation pictures: 94% to the right answer; 56 more in unseen letter styles: 87%)
  - [x] Answers: database checked in the build, closest level said plainly, closest categories always offered
        (all 549 categories answer; 542 tested with a level and a first letter; 180 of the 200 largest with a place)
  - [x] Bug review and full path tests on images
        (time limit for reading a picture, screenshots that never come back, blank pages, pages that split text into letters;
        with the real recognition library on the Android 16 emulator: 54 of 56 pictures to the right answer)
  - [ ] Test cases from the user's own screenshots (the files did not arrive with the message)

- Fixing round 3 (understanding and rarity):
  - [x] Rarity: levels over the full list of answers that match, a better measure of fame, every city in Israel, default level 6
        (130 of 140 hand-picked famous and little-known names are in the expected levels)
  - [x] Understanding: cleaning, thing and conditions separately, synonym table plus sentence model, unknown parts always shown
  - [x] A tapped category is remembered for good; list of questions that were not understood, with "copy all"
  - [x] 678 questions, checked in every build (`ExamTest`):

        | percent correct | category | conditions | answers | rarity |
        |---|---|---|---|---|
        | kept aside, old code | 85 | 72 | 70 | not measured |
        | kept aside, first full result | 97 | 90 | 91 | 90 |
        | 100 newer questions, first run | 100 | 97 | 89 | 97 |

        After these results were written down, the failures were read and mostly fixed, so both files are now development questions too.
        On them the app now gets 99/96/96/96 and 100/98/97/98, which is no longer an independent result.
        The failures led to a real gap: about 2,500 cities were missing (Los Angeles, Athens, Cairo, Seville), because Wikidata
        files them only as "municipality" or "big city". The Hebrew Wikipedia city pages now complete the list.

  - [ ] Real questions from the game (the list in the message was empty)

## Layout

- `app/src/main/java/com/rareanswers/app/core`: pure Kotlin logic (text, question detection, panel placing)
- `.../engine`: question parser, answer engine, learning, live Wikidata lookup, practice
- `.../live`: accessibility service, screen reader, OCR, overlay
- `.../data`, `.../ui`: settings and app screens
- `tools/data`: Python scripts that build the answer database
- `app/src/test/resources/screens`: imitation pictures of the game, drawn by `tools/mock/make_images.js`
- `tools/mock`: made-up game page and the CI emulator smoke test (workflow "Emulator smoke test")
- `tools/model`: the sentence model and its examples
- `signing`: the fixed signing key (committed on purpose, personal project)

## Data

`app/src/main/assets/answers.db` is a generated SQLite file. See `tools/data/README.md` for how to rebuild it.
An item is "sure" when Wikidata's class and the Hebrew Wikipedia categories agree.

## Known gaps

- Countries on two continents (Russia, Turkey): their cities and rivers have no continent, so they are never offered for "in Europe".
- Songs by foreign artists are few: a song needs a Hebrew name and a Wikidata performer.
- Books, films and series with only a Latin title are not in the database.
- Questions drawn as an image: on the CI emulator, recognition alone took 0.1 to 0.3 seconds in the middle and 0.6 to 2.1 at most. The whole way, with the screenshot and the wait for a stable picture, took 0.6 to 2.5 seconds in most runs and 2 to 7 in the slowest one. The 1 second goal is only met for page text, and there not always on a slow machine.
- A heading whose letters are separate boxes reaches us from Chrome as "ת נ ו ש ם", without word borders. It is read from the picture instead.
- Very narrow, heavy letters that touch each other (the font "karantina20" in the test pictures) are mostly not read.
- Not checked on a real phone: the real game page, Samsung Internet, Samsung's battery limits, the system installer, speed.
