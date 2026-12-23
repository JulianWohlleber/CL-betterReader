# Where this stands

Written for whoever picks this up next — a person, or a Claude Code session
starting cold. It says what is true today, what was measured rather than
assumed, and what the next piece of work is. `CLAUDE.md` is the other half: it
holds the traps and the invariants, and should be read before touching the
audio path or the reading view. This file holds the *state*.

Repository: https://github.com/JulianWohlleber/CL-betterReader
Working copy on the machine this was built on: `/Users/julianwohlleber/ACIM-Reader`

## 1. What exists

Three things, in three states.

| | What it is | State |
|---|---|---|
| **iOS** | SwiftUI reader, Kokoro-82M + Piper through sherpa-onnx. `ACIMAudio/` | **Works.** Installed on the owner's iPhone, last from `00b1cbc`. |
| **Android (phone)** | Compose reader, Supertonic through sherpa-onnx. `android/` | **Worked in November** on a Nokia G22. Not rebuilt since; no phone attached to this machine now. |
| **Android (e-ink)** | A build for the Mudita Kompakt. | **Not started.** Specified in §5. |

`web/index.html` is an early browser prototype from before the iOS app. It is
dead: nothing reads it, nothing builds it. Kept only because it is where the
page-and-marker idea was first tried.

## 2. What the iOS app actually does today

More than the architecture section of any older document claims, so take this
list as the current one.

- **A library, not an app with a book in it.** `Shelf.swift` holds the books,
  `LibraryView.swift` is the floor the app stands on, and a book opens out of
  its own cover. *A Course in Miracles* and *Faust I* ship with it.
- **EPUB import.** `Epub.swift` (1 080 lines, and the hardest part of the
  codebase) reads the container, the OPF and either TOC flavour, and falls back
  to a structure scan for books that declare none — which is how a scanned
  Bible ends up cut at its 66 books rather than at arbitrary lengths. It carries
  its own minimal ZIP reader because iOS ships no public one.
- **Reading position and progress per book.** `ReadingProgress.swift` keeps one
  bit per sentence rather than a furthest-point mark, because tapping into the
  middle of a chapter leaves real gaps behind that a high-water mark would
  claim as read.
- **Chapter standing.** The index shows Read / Resume / Play again, with a
  repeat mark for a chapter already heard through.
- **Word-level page turning.** The page turns when the *word about to be
  spoken* is on the next page, one word ahead of the voice, not when the next
  sentence starts there (`AudioReader.readingEdge`, `PageTurner`).
- **Superscript marks set as type.** Verse and footnote numbers are rendered as
  plain digits at 0.62× with a baseline offset, one character for one
  character, because HelveticaNeue has glyphs for ¹²³ but none for ⁰⁴–⁹ and iOS
  substituted another face for those digits only — which is what made the tens
  and the ones sit at different heights.
- **Five voices**: three English from Kokoro (Clara, Arthur, Ellis) and two
  German Piper models (Dii, Thorsten). German books get a German voice.

Everything runs on the phone. There is no network call anywhere in either app.

## 3. Branches, and a warning about `main`

```
main                        2d75e8b   stale until PR #5 is merged (see below)
vibe/library                HEAD      the iOS reader as it stands, plus Android (merged here)
vibe/acim-android-reader    7a8d153   the Android reader; now merged into vibe/library
vibe/acim-audio-reader      18183fa   superseded
vibe/acim-progress          c4f6fdb   superseded
```

**Branch from `vibe/library`, not from `main` — for now.** `main` is a merge
from October and predates the library, the EPUB importer, the player panel and
the whole Android build. That is about to change: see the pull request below.

**Pull request [#5](https://github.com/JulianWohlleber/CL-betterReader/pull/5)
brings `main` up to date.** It originally merged `vibe/library` into
`vibe/acim-progress` — a branch this file lists as superseded — which would have
moved the current work into a dead branch and left `main` exactly as stale as it
was. It was **retargeted to `main` on the owner's instruction** on 2026-12-23.

`main` is a direct ancestor of `vibe/library`: 38 commits ahead, none behind, so
the merge is a fast-forward with nothing to resolve. GitHub reports it
`MERGEABLE` / `CLEAN`, 72 files, +9 942 / −699. **Once it is merged, `main`
becomes the branch to start from** and the sentence above stops applying — the
merge itself is the owner's to press, as is every merge in this repository.

## 4. What is not in the repository

Two large things are fetched rather than committed, and a clone does not build
without them.

```
./Tools/fetch-voices.sh              # iOS: Kokoro ~126 MB, two Piper voices ~80 MB each, espeak tables
cd android && ./tools/fetch-libs.sh  # Android: the sherpa-onnx AAR, ~50 MB
cd android && ./tools/fetch-voice.sh # Android: Supertonic, 92 MB
```

Also absent from this machine as of today: **a JDK**. `java -version` fails,
though `openjdk`, `openjdk@17` and `openjdk@21` are installed under Homebrew
and not linked. The Android Gradle Plugin wants 17. `android/tools/build-install.sh`
sets `JAVA_HOME` to the Homebrew JDK 17 itself, so it should still work — but a
bare `./gradlew` from a shell will not.

The Android SDK is at `~/Library/Android/sdk` with platform 35 and build-tools
34/35. There is **no NDK**, which is fine: nothing here compiles native code,
the AAR ships its own `.so` files.

## 5. The next piece of work: a Mudita Kompakt build

The owner's ask, in his words: an Android version for the Mudita Kompakt, built
specifically for an e-ink screen — no swipes, no animations, clearly structured
screens, **no grey-scale: black and white only**, using stroke weights and
similar to separate things. Delivered as an APK he can sideload. Processing
speed must be sufficient *and* the voice must stay good and the sound clean.

### 5.1 The hardware

| | |
|---|---|
| Display | 4.3″ E Ink, 800 × 480 |
| Chipset | MediaTek MT6761V/WBA — Helio A22, **4 × Cortex-A53** |
| OS | MuditaOS K, de-Googled; one review says the base is Android 12 — **unconfirmed** |

Sources: the Mudita store listing and a Techaeris review. Treat the Android
version and the ABI list as unknown until read off the device:

```
adb shell getprop ro.build.version.release
adb shell getprop ro.product.cpu.abilist
adb shell getprop ro.sf.lcd_density
```

The ABI matters: if the system is 32-bit only, the AAR must carry
`armeabi-v7a`. Ship both ABIs rather than guess.

### 5.2 The engine problem, which is the real work

This is where the existing measurements earn their keep. Read
[`android/BENCHMARK.md`](android/BENCHMARK.md) in full before choosing
anything. The short form:

- **Kokoro-82M int8 is out.** On a Nokia G22 (Unisoc T606: 2 × A75 + 6 × A55)
  it synthesises at **RTF 3.8** — a median sentence takes sixteen seconds to
  make and four and a half to say — and more threads do not help, because the
  limit is memory bandwidth in the int8 kernels. No look-ahead depth fixes
  RTF > 1: the deficit grows without bound. The Kompakt's A22 is *weaker* than
  the G22, so this is settled.
- **Supertonic int8 streams, at RTF 0.48 on the G22** — but that number is from
  a chip with two A75 cores. Four A53s at 2.0 GHz with single-channel memory
  should be expected to land somewhere around **0.7–1.2**, which is on the
  wrong side of the line to assume. *This is an estimate, not a measurement.*
- **Supertonic is English-only**, and the shipped library includes *Faust I*,
  which is German. So Supertonic alone does not cover the books this reader has.

That last point is the one the November build never had to face, and it reopens
the engine question:

- **sherpa-onnx 2.x has no phonemiser.** It converts text to tokens from a
  lexicon or not at all, which is why every `vits-piper-*` voice returns zero
  samples under it. The Android build pinned **2.0.2** and therefore could not
  use Piper at all.
- **The iOS build pins 1.13.8 on purpose**, which still has the espeak-ng
  frontend — and that is exactly how it speaks German. So the unexplored lever
  is an Android build on **sherpa-onnx 1.x with `espeak-ng-data`**, which opens
  up the Piper voices: `de_DE-thorsten`, `de_DE-dii`, and the English `low` and
  `medium` models, which are far lighter than either Kokoro or Supertonic and
  should comfortably outrun real time on an A53.

Verify that a 1.x Android AAR is actually published before committing to it —
that was not checked. If it is, the likely answer is Piper for both languages,
with Supertonic kept for English if it measures better.

### 5.3 Measuring it without the device

No phone is attached to this machine, and the owner sideloads the APK himself.
So the usual loop — build, install, `adb logcat` — is not available for the
target.

Two things make this tractable, and both already exist in some form:

- `BenchmarkActivity` and `PlaybackCheckActivity` print RTF per sentence length
  and `AudioTrack.getUnderrunCount()` to logcat. **Add a plain self-test screen
  inside the app** that runs the same measurement and shows the numbers on the
  e-ink screen, so the owner can read them off without a cable. On this device
  that is not a nicety; it is the only channel.
- `underruns=0` across a run is the hardware's own statement that the reading
  was gapless. Do not settle "does it stutter" by listening.

If the speed turns out to be marginal, say so plainly with the number rather
than shipping something that falls behind.

### 5.4 What e-ink actually changes

Not a theme. These are different constraints, and two of them bite hard.

- **The word marker at 30 Hz is wrong here.** The iOS reader republishes the
  marker thirty times a second. On e-ink every move is a partial refresh, and
  continuous partial refreshes build up ghosting. Mark the **sentence** by
  default — it changes every few seconds — and treat a word-level marker as an
  option, drawn as a thin underline so the dirty rectangle stays small. Plan a
  full refresh every N partial ones to clear the ghosting.
- **No grey-scale means the four strengths cannot be ported.** The iOS page
  carries body grey, a leaning mid-tone, full ink and a translucent orange
  band. On black and white, inversion (white type in a black box) and rule
  weight are what is left. The current sentence as an inverted block is the
  obvious first thing to try, with a margin rule as the quieter alternative.
- **No animation.** No `AnimatedVisibility`, no crossfade, no pager fling, and
  turn the ripple off (`LocalIndication`). A page change is a state swap and
  one redraw.
- **No swipes.** The volume rocker is the natural page turn on a device like
  this; large explicit tap zones are the fallback. Note that the whole
  browse-versus-follow state machine, and the Compose pager bug that cost a day
  in November, both came from swipe handling — without swipes that complexity
  may simply not be needed. Do not port it reflexively.
- **Thin strokes smear.** Hairlines are an iOS idiom; here they want weight.

### 5.5 Where it should live

Same repository — the owner was explicit about that. Whether it is a variant of
`android/` or a sibling module is the first real decision. The reader logic
(`data/`, `audio/`) is almost certainly shared; `ui/` is almost certainly not,
since nearly every rule above contradicts the phone UI.

## 6. Loose ends, none of them urgent

- **An OCR glyph cleaner for scanned EPUBs.** Measured over the first 600 pages
  of a scanned Bible: 2 861 lone `|` characters that are all `I`, and 1 218
  stray glyphs sitting between a verse number and a capital — `4` (416), `q`
  (211), `1` (178), `{` (85) — which are one thing, the printed **¶** that the
  scanner could not read and guessed at differently each time. The trap: `So`
  (60), `O` (35) and `Of` (15) occupy the same position and are real text, so
  the rule must be "a single character that cannot be a word", and it must run
  **only** on the structureless-scan path, never on a normal EPUB where `|` may
  be a table. Discussed in detail, never built.
- **`BookCover`/`AddCover` sit at the bottom of `LibraryView.swift` and `Marks`
  at the end of `Models.swift`** because the pbxproj is not
  file-system-synchronised and a new `.swift` file is silently left out of the
  build. They belong in their own files once `project.yml` and `xcodegen` are
  run for them.
- **Supertonic's three voices have no pace correction**, unlike the Kokoro ones
  which were calibrated in words per minute. All three run at 1.0.
- **Compose has no paragraph-spacing property**, so the Android build indents
  the first line where iOS uses a gap.

## 7. How anything here gets settled

The one working habit worth inheriting: **measure instead of reasoning.** Every
number in this file and in `BENCHMARK.md` came from a recording, a frame
extraction, a pitch measurement or a hardware counter. The marker bug was
chased for three rounds on argument alone and ended with one screenshot and one
log line. The uneven superscripts were settled by counting ink rows in a
screenshot. The tick colour was checked by sampling pixels.

A locked phone — either platform — gives no screenshot and refuses remote
launch. That is a security boundary, not a broken setup.
