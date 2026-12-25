# betterReader

A reader that reads a book aloud on the device and marks where the voice is in
the text: the sentence coming next leans in, the sentence being read is full
ink, and an orange marker rides the two or three words being spoken. The page
turns when the word *about to be spoken* is on the next one.

Everything happens on the phone — the voice included. No network, no account,
no streaming. There is no `INTERNET` permission in the Android manifest and no
network call anywhere in the iOS target.

**A Course in Miracles is the first book, not the point.** It is here because it
is long, public domain and unusually hard to read aloud well, which makes it a
good test of everything that follows. The parts that are about *that* book —
the corpus builder, the licence note below — are marked as such; the rest is
about reading any book this way. *Faust I* ships beside it, and any EPUB can be
imported.

**New here?** Read [`HANDOVER.md`](HANDOVER.md) first: it says what state each
piece is in, which branch to start from, and what is next. `CLAUDE.md` holds
the traps and the invariants — read it before touching the audio path or the
reading view.

## The two implementations

They share the corpus, the voice assets and the design tokens. They share no
code.

| | | |
|---|---|---|
| **iOS** | SwiftUI + `AVAudioEngine`, Kokoro-82M and Piper through sherpa-onnx | `ACIMAudio/` |
| **Android** | Compose + `AudioTrack`, Supertonic through sherpa-onnx | [`android/`](android/) |

They do not share a voice, and the reason is measured rather than chosen. On the
Android phone that build targets, Kokoro-82M int8 synthesises at **3.8× real
time** and cannot stream at all; Supertonic runs at **0.48×** and outruns its own
speech. [`android/BENCHMARK.md`](android/BENCHMARK.md) has the numbers, including
why every Piper and icefall VITS voice is unusable under sherpa-onnx 2.x. Read it
before changing an engine.

## The one idea everything rests on

**One sentence is one synthesised clip**, so the sentence index *is* the audio
position. Tapping, resuming and follow-the-audio cannot drift apart as long as
that holds — and almost every rule in `CLAUDE.md` exists to keep it holding.

## Interaction model (iOS)

| Gesture | Audio | View |
|---|---|---|
| Swipe left / right | untouched — playback continues where it is | browse to the previous / next page |
| Tap a sentence | the audio position jumps there and continues | follows the tapped sentence |
| Play ▶ | resumes / starts | first snaps back to the page the audio is on |
| Drag the player panel | untouched | runs through the chapter |

While you browse away from the audio, the header says where the voice still is.
The last position survives relaunch, per book.

## Design

Dieter Rams, applied literally: a warm off-white housing (`#F4F3F0`), near-black
text, Helvetica Neue throughout, an 8 pt grid, 0.5 pt hairlines instead of cards
or shadows, and **exactly one** signal colour — the Braun orange that marks the
word being spoken and nothing else. Dark mode is the ET66 calculator: matte
near-black with the same orange. All tokens live in `ACIMAudio/Design.swift` and
`android/…/ui/Design.kt`; nothing hardcodes a colour anywhere else.

## The first book, and its licence

The app ships the work with it — `ACIMAudio/Resources/acim.json`, about 2.5 MB —
so it opens instantly and works offline.

The text is the **1975 first edition**, taken from the English Wikisource
transcription, which carries it as `{{PD-US-no-notice}}`: the work was
distributed without a copyright notice before publication, and the 1975
registration was held invalid in *Penguin Books USA v. New Christian Church of
Full Endeavor*, 288 F. Supp. 2d 544 (S.D.N.Y. 2003). The later Foundation for
Inner Peace 2nd and 3rd editions are still claimed and are **not** used.

`Tools/build_corpus.py` rebuilds the corpus from Wikisource: it pulls all 461
pages through the API, strips the wikitext, and emits chapters with plain-text
paragraphs. `Tools/build_faust.py` does the same for *Faust I*.

## Building and installing

Neither platform builds from a bare clone: the voice models are too large to
commit and are fetched instead.

**iOS**

```
./Tools/fetch-voices.sh
./Tools/build-install.sh
```

`build-install.sh` builds unsigned and signs the bundle itself, because Xcode
refuses an Xcode-managed profile under manual signing while automatic signing
wants an Apple ID configured in Xcode. It signs **every** piece of nested code
wherever it sits, longest path first — a Debug build puts `ACIM.debug.dylib` at
the bundle root rather than in `Frameworks/`, and missing it makes the app die
the instant you tap it.

The Xcode project is generated. Edit `project.yml` and run `xcodegen generate`;
never edit `ACIMAudio.xcodeproj`. **A new `.swift` file that skips this step is
silently not in the build.**

**Android**

```
cd android
./tools/fetch-libs.sh
./tools/fetch-voice.sh
./tools/build-install.sh
```

The Gradle wrapper is checked in and fetches its own Gradle. `JAVA_HOME` is set
by the script to the Homebrew JDK 17 that AGP needs — there is no linked `java`
on this machine, so a bare `./gradlew` from a shell will not work.

## Architecture (iOS)

**Text and books**

- `Models.swift` — sentences (global index = audio position), paragraphs,
  sections, chapters; and `Marks`, the superscript handling.
- `Shelf.swift` / `BookStore.swift` / `LibraryView.swift` — the books, the
  loading, and the shelf they stand on. A book opens out of its own cover.
- `Epub.swift` — container, OPF, both TOC flavours, a structure scan for books
  that declare none, and a minimal ZIP reader, because iOS ships no public one.
- `CorpusBuilder.swift`, `ACIMParser.swift` — the shipped corpus → the flat
  model, and sentence segmentation.
- `ReadingProgress.swift` — one bit per sentence, not a furthest-point mark.

**Audio**

- `KokoroSynthesizer.swift` — Kokoro-82M and the Piper models through
  sherpa-onnx, on the phone. Two lexicons, because the shipped one does not know
  every inflection.
- `ClipCleanup.swift` — takes the int8 model's own artefacts back out of each
  clip: a 4 800 Hz tone and a DC offset.
- `AudioReader.swift` — look-ahead synthesis, in-flight coalescing, seek,
  pause/resume, position persistence, and the reading edge one word ahead of the
  voice.
- `SpeechPlayer.swift` — a queue of clips handed to the node before the one
  ahead ends, so sentences run on without a gap.
- `WordTiming.swift` — where each word falls inside a clip.
- `Voice.swift` — five voices: three English from Kokoro, two German Piper
  models.

**The reading view**

- `ReaderViewModel.swift` — keeps the *audio* position and the *view* position
  apart and owns the follow/browse state machine.
- `ChapterPaginator.swift` — lays each chapter into page-sized containers
  against the real viewport, so a page is measured rather than guessed.
- `PageView.swift` — a paragraph is one wrapped `UITextView`; a per-glyph
  attribute carries the sentence id, so running text wraps like a book and still
  resolves a tap to exactly one sentence.
- `CarouselPager.swift` — one paging scroll view over a lazy row of all pages.
- `ReaderScreen.swift`, `ChaptersView.swift`, `PlayerOverlay.swift`,
  `SettingsView.swift`, `RootView.swift`, `Design.swift` — the panels and the
  tokens.

The Android tree mirrors this; its own `README` lists the equivalents file for
file.
