# betterEpub

A reader that reads a book aloud on the device and marks where the voice is in
the text: the sentence coming next leans in, the sentence being read is full
ink, and an orange marker rides the two or three words being spoken.

Everything happens on the phone — the voice included. No network, no account,
no streaming.

**A Course in Miracles is the first book, not the point.** It is here because
it is long, public domain and unusually hard to read aloud well, which makes it
a good test of everything that follows. The parts that are about *that* book —
the corpus builder, the licence note — are marked as such; the rest is about
reading any book this way.

There are two implementations, which share the corpus, the voice assets and the
design tokens but no code:

| | |
|---|---|
| **iOS** | SwiftUI + AVAudioEngine, Kokoro-82M. This folder. |
| **Android** | Compose + AudioTrack, Supertonic. [`android/`](android/) |

They do not share a voice. On the Android phone this targets, Kokoro
synthesises at 3.8x real time and cannot stream, so that build ships a faster
model and says so in its own interface — [`android/BENCHMARK.md`](android/BENCHMARK.md)
has the measurements.

## Interaction model

| Gesture | Audio | View |
|---|---|---|
| Swipe left / right | untouched — playback continues where it is | browse to the previous / next page |
| Tap a sentence | the audio position jumps there and continues | follows the tapped sentence |
| Play ▶ | resumes / starts | first snaps back to the page the audio is on |
| "Back to page N" | untouched | returns to the audio page |

While you browse away from the audio, the header turns orange and says where the
voice still is. The last position survives relaunch.

## Design

Dieter Rams, applied literally: a warm off-white housing (`#F4F3F0`), near-black
text, Helvetica Neue throughout, an 8pt grid, 0.5pt hairlines instead of cards
or shadows, and **exactly one** signal colour — the Braun orange that marks the
word being spoken and nothing else. Dark mode is the ET66 calculator: matte
near-black with the same orange. All tokens live in `ACIMAudio/Design.swift` and
`android/…/ui/Design.kt`; nothing hardcodes a colour anywhere else.

## The first book

The app **ships the work with it** — `ACIMAudio/Resources/acim.json`, about
2.5 MB — so it opens instantly and works offline.

The text is the **1975 first edition**, taken from the English Wikisource
transcription, which carries it as `{{PD-US-no-notice}}`: the work was
distributed without a copyright notice before publication, and the 1975
registration was held invalid in *Penguin Books USA v. New Christian Church of
Full Endeavor*, 288 F. Supp. 2d 544 (S.D.N.Y. 2003). The later Foundation for
Inner Peace 2nd and 3rd editions are still claimed and are **not** used.

`Tools/build_corpus.py` rebuilds the corpus from Wikisource: it pulls all 461
pages through the API, strips the wikitext, and emits chapters with plain-text
paragraphs. Current contents: 456 chapters (Text 32, Workbook 386, Manual 38),
5,857 paragraphs, ~2.47 M characters. Sentences are split on device with
`NLTokenizer`, so the sentence — the unit the audio speaks and the tap selects —
is segmented by Apple's tokenizer rather than by a regex.

You can still import any `.txt` edition through the Files app; the app will
rebuild the book from it.

## Building and installing

```
./Tools/build-install.sh
```

Builds for a connected iPhone, signs the bundle, and installs it. Xcode refuses
to use an Xcode-managed provisioning profile under manual signing, and automatic
signing needs an Apple ID configured in Xcode — so the script builds unsigned and
signs the bundle itself with the team's wildcard profile and the Apple
Development certificate from the keychain. It finds both on its own and fails
with a clear message if the phone is not attached and unlocked.

The Xcode project is generated:

```
xcodegen generate
```

Edit `project.yml`, never `ACIMAudio.xcodeproj`.

## Architecture (iOS)

The one idea everything rests on: **one sentence is one synthesised clip**, so
the sentence index *is* the audio position. Tapping, resuming and
follow-the-audio cannot drift apart.

- `Models.swift` — sentences (global index = audio position), paragraphs, chapters.
- `CorpusBuilder.swift` — the shipped structured corpus → the flat model.
- `ACIMParser.swift` — sentence segmentation, plus a fallback parser for imported `.txt`.
- `BookLibrary.swift` — prefers the bundled corpus, caches the parsed model.
- `KokoroSynthesizer.swift` — Kokoro-82M through sherpa-onnx, on the phone. Two lexicons, because the shipped one does not know every inflection.
- `ClipCleanup.swift` — takes the int8 model's own artefacts back out of each clip.
- `AudioReader.swift` — look-ahead synthesis, in-flight coalescing, seek, pause/resume, position persistence.
- `SpeechPlayer.swift` — a queue of clips handed to the node before the one ahead ends, so sentences run on without a gap.
- `WordTiming.swift` — where each word falls inside a clip, derived from its duration.
- `ReaderViewModel.swift` — keeps the *audio* position and the *view* position apart and owns the follow/browse state machine.
- `ChapterPaginator.swift` — lays each chapter into page-sized containers against the real viewport, so a page is measured rather than guessed.
- `PageView.swift` — a paragraph is one wrapped `UITextView`; a per-glyph attribute carries the sentence id, so running text wraps like a book and still resolves a tap to exactly one sentence.
- `CarouselPager.swift` — one paging scroll view over a lazy row of all pages.
- `ReaderScreen.swift`, `ChaptersView.swift`, `SettingsView.swift`, `RootView.swift` — the panels.

`CLAUDE.md` holds what any of this cost to learn: the traps, and the rules that
follow from them. Read it before changing the audio path or the reading view.

## Where a second book would go in

Nothing in the reader knows about *A Course in Miracles* except the corpus it
is handed. A book is a structured JSON file plus the sentence segmentation done
on device; `BookLibrary.swift` already prefers a bundled corpus and falls back
to an imported `.txt`. What is missing for a library is a shelf: a list to
choose from, and a reading position per book rather than one global position.

The names still say ACIM — the target, the bundle identifier, the types. That
is deliberate for now: a bundle identifier cannot be changed without orphaning
every installed copy, so it should change once, when a second book actually
arrives, rather than in anticipation of one.
