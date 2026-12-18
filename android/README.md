# ACIM Reader (Android)

The same reader as the iOS app in `ACIMAudio/`, built again rather than ported:
Compose instead of SwiftUI, `AudioTrack` instead of `AVAudioEngine`. It reads
*A Course in Miracles* aloud with a neural voice running entirely on the phone —
no network, no account. There is no `INTERNET` permission in the manifest.

What carries over unchanged is the **data** — `ACIMAudio/Resources/acim.json`,
read straight out of the iOS resources folder so there is one copy in the
repository — and the **design**: one sentence per clip, look-ahead synthesis
with in-flight coalescing, gapless queueing, speech-window word timing. Those
were paid for once on iOS and `CLAUDE.md` records what each one cost.

## The one thing that is different

**The voice is not Kokoro.** On the target phone Kokoro-82M int8 synthesises at
**3.8x real time** — a median sentence takes sixteen seconds to make and four
and a half to say — and no look-ahead depth fixes a deficit that grows without
bound. The default engine is **Supertonic int8** at **0.48x**, which outruns its
own speech. Kokoro is still in the app and still selectable, labelled with what
it costs.

The full measurements, including why every piper and icefall VITS voice is
unusable with sherpa-onnx 2.0, are in [BENCHMARK.md](BENCHMARK.md). Read that
before changing the engine.

## Building and installing

```
./tools/build-install.sh
```

Fetches the two things that are not in the repository (the sherpa-onnx AAR,
50 MB, and the voice, 92 MB), builds, and installs on every attached phone.

There is no Android Studio and no `gradle` on PATH here. The Gradle wrapper is
checked in and fetches its own Gradle 8.11.1; `JAVA_HOME` defaults to the
Homebrew JDK 17 that AGP needs. The APK is ~292 MB because it carries both
models; `adb install` takes about seven seconds over USB.

**The phone must be unlocked.** A locked Android phone refuses `screencap`
outright and pauses the activity, exactly as a locked iPhone refuses
`devicectl`'s power assertion. This is a security boundary, not a broken setup.

## Interaction model

| Gesture | Audio | View |
|---|---|---|
| Swipe left / right | untouched — playback continues where it is | browse to the previous / next page |
| Tap a sentence | the audio position jumps there and continues | follows the tapped sentence |
| Play | resumes / starts | first snaps back to the page the audio is on |
| Tap the orange rule | untouched | returns to the audio page |

While you browse away from the voice, the header says where the voice still is.
The last position survives relaunch.

The page marks four strengths: the text at rest is grey, the sentence coming
next leans in, the sentence being read is full ink, and a translucent orange
band rides the two or three words being spoken — a wash, with the words keeping
their own ink.

## Architecture

```
data/
  Models.kt          sentences (global index = audio position), paragraphs, sections, chapters
  Corpus.kt          acim.json -> the flat model; sentence splitting with ICU BreakIterator
  BookCache.kt       the parsed book, flattened, so six seconds of ICU is paid once
  VoiceAssets.kt     model files out of the APK and onto disk, where onnxruntime can mmap them
audio/
  ModelSpec.kt       which engine, which files — and why there is more than one
  SpeechEngine.kt    sherpa-onnx offline TTS, one sentence in, one clip out
  Clip.kt            a clip, and the speech window measured inside it
  ClipCleanup.kt     two notches and a DC blocker, for the int8 Kokoro artefacts
  WordTiming.kt      words laid across the speech window, and the 2-3 word marker span
  SpeechPlayer.kt    one AudioTrack in MODE_STREAM, never stopped between sentences
  AudioReader.kt     look-ahead, in-flight coalescing, seek, the position of record
  Voice.kt           three voices, chosen by measured pitch
ui/
  Design.kt          the Rams tokens, ported value for value from ACIMAudio/Design.swift
  ChapterPaginator.kt  the chapter measured into page-sized groups of real line boxes
  MarkedPage.kt      four strengths and the marker; watches the reader directly
  ReaderScreen.kt    heading, pager, control strip
  ChaptersSheet.kt   chapters and their sub-chapters
  VoiceSheet.kt      voice, speed, type size, engine
```

### The invariants, and where they live

- **One sentence is one clip, and the sentence index *is* the audio position.**
  `AudioReader`. Tapping, resuming and follow-the-audio cannot drift while this
  holds.
- **Never synthesise a sentence twice.** `AudioReader.synthesize` awaits the
  request already in flight rather than issuing a second one. The engine is
  serial, so a duplicate queues behind the original and repeats all of its work
  — audible as a stutter at exactly the boundary where the wait was already
  longest.
- **Hand the next clip over before the current one ends.** `SpeechPlayer` holds
  a single `AudioTrack` in `MODE_STREAM` that is never stopped between
  sentences; a writer thread pushes the next sentence into the buffer while the
  one before it is still sounding. Writes are non-blocking so a seek can abandon
  a clip mid-write.
- **The position comes from the hardware.** Every clip is recorded with the
  frame it starts at, and both "which sentence is sounding" and "how far into
  it" are read off `getPlaybackHeadPosition`. Nothing is counted twice, so
  nothing can drift.
- **Lay the words across the speech window, not the clip.** Kokoro pads every
  clip with silence; spreading words across the whole clip puts the marker ahead
  of the voice from the first word on.
- **Pass both lexicons to Kokoro**, comma-separated, or 2.2 % of the book's
  words are dropped from the audio in silence.
- **The page watches the reader itself.** `MarkedPage` collects
  `currentWordRange` directly, so only the page recomposes when the marker
  moves. On iOS the equivalent mistake meant the marker reached the screen only
  when some *other* value changed — it appeared, correctly placed, the moment
  you pressed pause, and was missing while the voice ran.
- **Nothing changes a font metric while reading.** Colour and background only. A
  heavier cut is wider, which re-breaks the line and makes the paragraph twitch
  word by word as the marker travels.

## Checking it without listening

A locked phone gives no screenshot, and "does it stutter" is a bad thing to
settle by opinion anyway. Two activities measure it:

```
# RTF per sentence length, engine load, and speaker pitch
adb shell am start -n com.julianwohlleber.acimreader/.BenchmarkActivity \
  --es kind supertonic --ei threads 4 --ez speakers true

# plays a run of sentences and reports AudioTrack underruns
adb shell am start -n com.julianwohlleber.acimreader/.PlaybackCheckActivity \
  --ei from 0 --ei count 6

adb logcat -s ACIMBench:I ACIMCheck:I ACIMReader:D
```

`underruns=0` across a run is the hardware's own statement that the reading was
gapless. `--ez debug true` turns on sherpa's native diagnostics, which is how
the missing phonemiser was found.

## Known gaps

- The shipped `acim.json` is the **Text only** (32 chapters). `Tools/build_corpus.py`
  can produce the Workbook and Manual as well; the reader will show whatever the
  file contains.
- Supertonic's styles have no per-voice pace correction, unlike the Kokoro ones
  which were calibrated in words per minute. All three use 1.0.
- Paragraphs are set with an indented first line rather than a gap: Compose has
  no paragraph-spacing property. The iOS build uses spacing.
- The first swipe *away* from the voice can still cost a page while the voice is
  turning pages underneath it — three swipes travelled two pages rather than
  three. Once browsing, paging is exact (three swipes, three pages).
