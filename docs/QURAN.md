# Quran verse captions (Q-01)

Rule: **the verse text is never written, corrected or paraphrased by speech recognition or AI.** It comes from one
bundled, verified source and stays locked.

- **Source:** Tanzil Project, Uthmani script (`quran-uthmani.txt`, v1.1, with its copyright block), licence CC BY 3.0,
  verbatim copies only, source clearly indicated with a link to tanzil.net. The file is bundled unchanged in
  `core/project/src/main/resources/quran/`; `QuranTest` pins its SHA-256, so any edit fails CI. Surah names and verse
  counts: Tanzil Quran Metadata (same licence), `surahs.tsv`. The sheet shows the credit (`Quran.CREDIT`).
- **Basmala:** Tanzil prefixes it to verse 1 of most surahs; `Quran.parse` drops that prefix (compared by letters,
  surahs 95 and 97 spell it differently) and keeps 1:1 as is. Nothing else is touched.
- **Finding the verse:** `QuranMatcher` compares what auto captions heard (letter skeleton, edit-distance tolerant,
  bigram votes then alignment) and returns up to 5 candidates with a score; the sheet labels them Likely / Possible /
  Weak and the surah and verses can always be typed. Simulated noisy recognition (marks dropped, 12% words dropped,
  12% garbled; `findsVersesFromNoisyRecognition`) finds the right verse first 95% and in the top 3 98% of the time.
  Real Whisper Arabic quality on recitation is NOT measured yet: needs Ismail's phone test.
- **Timing:** `QuranCaptions.build` reuses `ScriptAlign` (script wording, heard words as anchors), lines of 4 to 10
  words, repeated phrases in the audio are skipped as extra heard words. Aligned words replace the stored spoken words
  in the window so word-synced styles follow the recitation. No speech stored: words are spread evenly (adjust by hand).
- **Locked captions:** `ProjectDocument.quranCaptions` (caption media id to "surah:verse"). `Captions.setText`, text
  find/replace, split, merge, `rawCues`/`replaceCues` tools and AI cleanup/translation skip them.
- **Font:** Amiri Quran (OFL, `raw.githubusercontent.com/google/fonts`) is fetched once into the font library.
- **Not done yet:** optional translation line (needs a source with suitable terms), per-word marks for stops/sajdah,
  verses repeated as a whole in the audio (add them again for the second span), Kashida word effect still stretches
  letters visually (text unchanged).
