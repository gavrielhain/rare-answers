# Progress

- [x] Milestone 1: the bubble reads and shows the question from the browser (no answers yet)
- [ ] Milestone 2: 10 categories end to end
- [ ] Milestone 3: 150+ categories
- [ ] Learning, practice mode, live Wikidata, in-app updates
- [ ] 300+ question test set, at least 90% understood; response-time tests

## Layout

- `app/src/main/java/com/rareanswers/app/core`: pure Kotlin logic (text, question detection, panel placing)
- `.../live`: accessibility service, screen reader, OCR, overlay
- `.../data`, `.../ui`: settings and app screens
- `tools/data`: Python scripts that build the answer database
- `tools/mock`: made-up game page and the CI emulator smoke test (workflow "Emulator smoke test")
- `signing`: the fixed signing key (committed on purpose, personal project)
