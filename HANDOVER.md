# Where this stands

Written for whoever picks this up next — a person, or a Claude Code session
starting cold. It says what is true today, what was measured rather than
assumed, and what the next piece of work is. `CLAUDE.md` is the other half: it
holds the traps and the invariants, and should be read before touching the
audio path or the reading view. This file holds the *state*.

Repository: https://github.com/JulianWohlleber/CL-betterReader
Working copy on the machine this was built on: `/Users/julianwohlleber/betterReader`

## 1. What exists

Three things, in three states.

| | What it is | State |
|---|---|---|
| **iOS** | SwiftUI reader, Kokoro-82M + Piper through sherpa-onnx. `BetterReader/` | **Works.** Installed on the owner's iPhone, last from `00b1cbc`. |
| **Android (phone)** | Compose reader, Supertonic through sherpa-onnx. `android/` | **Worked in November** on a Nokia G22. Not rebuilt since; no phone attached to this machine now. |
| **Android (e-ink)** | A build for the Mudita Kompakt. `android/eink/` | **Built, not yet on the device.** APK ready to sideload; runs end to end on an emulator at the Kompakt's geometry. §5. |

`web/index.html` is an early browser prototype from before the iOS app. It is
dead: nothing reads it, nothing builds it. Kept only because it is where the
page-and-marker idea was first tried.

## 2. What the iOS app actually does today

More than the architecture section of any older document claims, so take this
list as the current one.

- **A library, not an app with a book in it.** `Shelf.swift` holds the books,
  `LibraryView.swift` is the floor the app stands on, and a book opens out of
  its own cover. Nine free books ship with it (§5.13).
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

## 3. Branches

```
main                        9a1c9bf   current — start here
vibe/library                f375bb5   merged into main; the e-ink work continues here
vibe/acim-android-reader    7a8d153   the Android phone reader; merged into vibe/library
vibe/acim-audio-reader      18183fa   superseded
vibe/acim-progress          c4f6fdb   superseded
```

**Start from `main`.** For two months it was not the place to start: it stood at
a merge from October that predated the library, the EPUB importer, the player
panel and every line of Android code. Earlier drafts of this file therefore said
to branch from `vibe/library` instead. That is no longer true.

**Pull request [#5](https://github.com/JulianWohlleber/CL-betterReader/pull/5)
closed the gap.** It was first aimed at `vibe/acim-progress` — a branch this file
lists as superseded — which would have moved the current work into a dead branch
and left `main` exactly as stale as it was. It was retargeted to `main` on
2026-12-23 and **merged on 2026-12-25 as `9a1c9bf`**: 47 commits, 100 files,
+13 932 / −699, a clean fast-forward with nothing to resolve. `main` now holds
everything described in this file, the e-ink build included.

`vibe/library` was deliberately **not deleted**. The Mudita Kompakt work (§5) is
still running on it, so anything newer than `9a1c9bf` lives there until it is
merged in turn — and merges in this repository are the owner's to press.

## 4. What is not in the repository

The models and the speech library are fetched rather than committed, and a
clone does not build without them.

```
./Tools/fetch-voices.sh                    # iOS: Kokoro ~126 MB, two piper voices ~80 MB each, espeak tables
cd android && ./tools/fetch-libs.sh        # the sherpa-onnx 1.13.8 AAR, 48 MB → android/core/libs/
cd android && ./tools/fetch-voice.sh       # Supertonic, 92 MB, for :app
cd android && ./tools/fetch-eink-voices.sh # four piper voices, 63 MB each, for :eink
```

`android/eink/` also needs the books and `espeak-ng-data` from
`BetterReader/Resources/`. The books are in the repository, `Tools/fetch-voices.sh`
provides the tables, and the Gradle build copies both in itself.

Also absent from this machine as of today: **a JDK**. `java -version` fails,
though `openjdk`, `openjdk@17` and `openjdk@21` are installed under Homebrew
and not linked. The Android Gradle Plugin wants 17. `android/tools/build-install.sh`
sets `JAVA_HOME` to the Homebrew JDK 17 itself, so it should still work — but a
bare `./gradlew` from a shell will not.

The Android SDK is at `~/Library/Android/sdk` with platform 35 and build-tools
34/35. There is **no NDK**, which is fine: nothing here compiles native code,
the AAR ships its own `.so` files.

## 5. The Mudita Kompakt build

Built in December 2026. The owner's ask, in his words: an Android version for
the Mudita Kompakt, built specifically for an e-ink screen — no swipes, no
animations, clearly structured screens, **no grey-scale: black and white
only**, using stroke weights and similar to separate things. Delivered as an
APK he can sideload. Processing speed must be sufficient *and* the voice must
stay good and the sound clean.

**What to do with it:** sideload it, open Einstellungen → Selbsttest, press
Messen, and read the RTF off the screen. That number is the one thing about
this build that could not be measured here. §5.3 says what to expect and what
to do if it is worse.

### 5.1 The hardware

**Read off the phone on 25.12.2026, not from a spec sheet.** It was on a cable.

| | |
|---|---|
| Display | 4.3″ E Ink, 480 × 800 at density 213 → **601 × 361 dp** |
| Chipset | MediaTek **MT6761V/WBB** — Helio A22, **4 × Cortex-A53 at 2.0 GHz** |
| OS | **MuditaOS K 2.0.0**, base **Android 12 (API 31)**, patch 2026-11-16 |
| RAM | 2.86 GB, 1.35 GB available |
| ABIs | arm64-v8a, armeabi-v7a, armeabi |
| Navigation bar | **none** — physical keys; the app gets the whole screen |
| Free storage | 6.4 GB |

Three things the project had been guessing are settled: four A53, 2.0 GHz, and
Android 12. The store listing's "WBA" is wrong, the phone says **WBB**.

Because both 64- and 32-bit ABIs are present the APK carries **both**
`arm64-v8a` and `armeabi-v7a`; `minSdk` is 26. The self-test screen prints the
device's own answers, so any future phone settles itself.

### 5.2 The engine: piper through sherpa-onnx 1.13.8

The open question was whether a sherpa-onnx **1.x** Android AAR exists at all,
since 1.x still carries the espeak-ng phonemiser and 2.x does not. It does —
48 MB, four ABIs, `CallPhonemizeEspeak` in the `.so`. That decided the build.

| | |
|---|---|
| Library | sherpa-onnx **1.13.8** (was 2.0.2 on the phone build) |
| English | `en_US-lessac-medium`, and `en_US-amy-low` as the fast tier |
| German | `de_DE-thorsten-medium`, and `de_DE-thorsten-low` as the fast tier |
| Phonemes | one shared trimmed `espeak-ng-data`, 1.8 MB |

**Why piper and not Supertonic**, as a number rather than an argument: on the
same binary, the same sentence ladder and matched thread counts, across two
microarchitectures, piper *medium* runs at **1.02–1.07×** Supertonic's RTF and
piper *low* at **0.75–0.80×**. Piper therefore costs no speed, and unlike
Supertonic it speaks German, which *Faust I* requires. Kokoro remains out: it
measures RTF 3.94 on the stand-in cores against 3.77 measured on the real
Nokia G22 — the one cross-check that makes the stand-in trustworthy.
`de_DE-thorsten-high`, the voice iOS ships, is 7× slower than medium and is
deliberately not carried over. Full tables, method and error bars:
[`android/BENCHMARK.md`](android/BENCHMARK.md) §8.

Two traps found on the way back to 1.x, both now fixed in the code: Kokoro
needs a `dataDir` under 1.x that it did not need under 2.x, or it silently
returns zero samples; and `threadCount()` was
`max(2, min(4, cores - 2))`, which gives 4 on the G22's eight cores but **2**
on a four-core A53 — it is now `max(1, min(4, cores))`.

### 5.3 What is measured, and what is not

Measured, on an arm64 emulator at the Kompakt's geometry: both books of the time parse,
both voices load (≈ 0.5 s), German and English synthesis both run,
`underruns=0` across every run, the self-test screen works end to end. That
proves the path. **It says nothing about speed** — the host is an M1.

**Now measured, on the phone, 25.12.2026** — see §5.8 and `android/BENCHMARK.md`
§8.9. Mean RTF **0.621** English and **0.609** German at four threads, worst
sentence 0.765, `underruns=0` over a 2½-minute read. The extrapolated 0.4–0.8
held and landed mid-band. The paragraph below is kept because the ladder it
describes is still the right response if a future voice or phone comes out
tight.

Was not measured before that: the Kompakt's own RTF. Scaling the two measured
anchors to 4 × A53 at 2.0 GHz gave an expected **0.4–0.8 mean**, but the last
leg of that was arithmetic, not a measurement. This is exactly why the
self-test is in the app.

If the self-test says the worst sentence is near or above 1.0, the ladder in
order: switch the voice to the **leicht** tier in Einstellungen (0.75× the
work), and if that is still short, the remaining lever is a smaller piper
model — not a different engine, because the three serious engines have all now
been measured against each other.

### 5.4 What e-ink changed, and what it cost

Every rule here held, with one correction that came from looking at a
screenshot rather than from reasoning.

- **There is one marker and it is not a setting.** The inverted sentence and
  the word underline were both built, both offered, and both removed. The
  inverted sentence reads as "selected" over a long *Faust* period — twelve
  lines of reversed-out text, the same failure `CLAUDE.md` records for the iOS
  marker. The word underline moved several times a second even debounced to
  450 ms. A 3 dp bar in the gutter rewrites no letter, and on a panel where
  every change is a refresh it is not worth a choice. The owner's words: all
  of the marker settings were unnecessary.
- **The rule under the status line is the progress bar.** Solid through the
  part of the chapter already behind you, a hairline through the rest — two
  stroke weights on a line that had to be drawn anyway, so it costs no element
  and no extra refresh.
- **"Nur lesen" is the other way of using this app**, not a tidier version of
  the first. It stops the voice and removes everything the voice leaves on the
  page: the controls, the progress rule and the marker. What stays is the book
  and the folio, because knowing where you are in a chapter is part of reading
  and not chrome. Nothing on the page moves at all until a page is turned —
  which is the one state electronic paper was built for. A tap brings the
  controls back; it does not start the voice again. It is a button in the line
  as well as a menu entry: the first version had it in the menu alone and the
  owner's first question about it was how to reach it. Android's own navigation bar stays: hiding it was built and
  measured, and the system puts up a grey full-screen notice *every* time the
  bar goes, not once. On electronic paper that is a mid-grey modal over the
  page twice a session. Forty-eight dp is the cheaper price.
- **One rule decides which page a sentence is on.** The counter and the text
  box each had their own — "the last page starting at or before it" against
  "the first page ending at or after it". They agree about every sentence
  except one that spans a page break, which is exactly the sentence a page
  turn lands on: the counter moved and the text stood still. The view now
  publishes a *range* per page, not just its first sentence, and everything
  derives the page from that one rule.
- **The page-turn zones down the sides are 44 dp, not 18.** 18 dp is 24 px on
  this panel — five per cent of the width, missed with a thumb every time.
  They now overlap the outer end of each line of type, and that is the right
  way round: a page turn is the commonest thing anyone does in a book.
- **Turning back onto the page the voice is on resumes following.** Before, one
  page turn stopped it until a second control was pressed.
- **No grey anywhere.** `Paper` has two colours and no third. Distinctions are
  rule weight, inversion and type weight.
- **No animation, no swipe, no fling, no ripple, no spinner.** Waiting is said
  in words. The window theme sets `windowAnimationStyle` to null.
- **All of the chrome is one line, and it is at the foot.** The transport bar
  the phone build carries was built first and then removed: on 601 × 361 dp it
  took a fifth of the screen, and the page fell from sixteen lines of type to
  twelve. One line now holds the chapter, the folio, "Nur lesen", play and the
  menu — at the bottom, where the thumb already is. Measured on the same
  passage of *Faust* at 21 pt: **12 lines before, 16 after**, and the Zueignung
  went from five pages to four.
- **The menu lies over the foot of the page; it is not a screen.** The first
  version was a screen, on the reasoning that a panel costs two writes and so
  does a screen. That was wrong: a panel over the lower third rewrites a
  *third* of the panel twice, a screen rewrites all of it twice. The page also
  stays readable above it. It stops short of the line of controls rather than
  covering it, because the hand that opened the menu reaches back to the same
  spot to shut it — and over the panel that spot was "Bibliothek". No scrim: a
  scrim is grey.
- **The system status bar is hidden.** Its clock repaints once a minute, and
  every repaint is a partial refresh nobody asked for — 24 dp and a recurring
  smear, for a clock. The navigation bar stays: this phone's own keys are
  unknown, and an app that cannot be left is worse than one 48 dp shorter.
- **Nothing on the page changes size.** Not the status line while the voice
  loads, not when the page is away from the voice, not while a sentence is
  being made. Each of those used to add or remove a line, and a text box that
  changes height re-breaks and rewrites the whole page. They now write into
  slots that are always there — including a reserved, usually empty 48 dp box
  for the return-to-voice glyph.
- **Glyphs are drawn, not imported**, on a `Canvas` with explicit stroke
  weights, because an imported vector's hairlines smear.
- **The browse/follow state machine was not ported**, as §5.4 of the plan
  advised. Without swipes it was not needed: the page index falls out of the
  paginator, and "Zurück zur Stimme" appears only when the two differ.
- **The volume rocker turns pages**, through a global key stack in `Keys.kt`
  where only the frontmost screen is offered a key — the house rule about
  foreground elements owning the keyboard, applied generically rather than per
  screen.
- **Ghosting is the one thing here that is reasoned, not measured.** A
  full-screen black frame every 12 partial refreshes, with the interval on a
  dial in the settings and a "Jetzt auffrischen" button in the self-test.
  Nobody has watched this screen ghost. `Panel.kt` says so in its own header.

### 5.5 Where it lives

Same repository, as the owner asked. The split is three Gradle modules:

| module | what is in it |
|---|---|
| `android/core/` | `data/`, `audio/`, `ChapterPaginator` — shared, no UI |
| `android/app/` | the November phone reader, unchanged in behaviour |
| `android/eink/` | the Kompakt build: its own UI, its own voices |

`:core` compiles against the AAR with `compileOnly`, because a library module
may not bundle a local `.aar`; each application module packages it. The books
and the espeak tables are copied out of the iOS resources at build time by
`prepareSharedAssets` rather than pointed at, so the 300 MB of iOS-only weights
in that folder stay out of the APK.

**Building it:**

```
cd android
export ANDROID_HOME="$HOME/Library/Android/sdk"
export JAVA_HOME=/opt/homebrew/opt/openjdk@21   # no system Java on this Mac
tools/fetch-libs.sh          # the 48 MB AAR, not in the repository
tools/fetch-eink-voices.sh   # the four piper voices, not in the repository
./gradlew :eink:assembleRelease
```

The APK lands at `android/eink/build/outputs/apk/release/eink-release.apk`,
about 300 MB — four 63 MB voices and the books. It is signed with the debug key, so
it installs by sideload and will not update over a differently signed copy.

### 5.6 What the device said, once it was on the device

The APK was sideloaded on 25.12.2026 and the owner read with it. Three things
came back, and the third was not one he reported — it was found while
reproducing the first two.

**1. The reading was not media.** It did not appear among the phone's media
players, so it could not be paused from the shade, the lock screen or a
headset. The app made sound and told Android nothing about it. Android builds
that panel out of a notification in `MediaStyle` naming a `MediaSession`, and
there was neither.

`PlaybackService` now holds both. It is a foreground service of type
`mediaPlayback`, which is also what keeps the voice alive once the screen goes
off — without one, an audiobook on a phone is at the mercy of the next memory
sweep. The framework's own `MediaSession` is used, not a support library: the
class has been in Android since API 21 and `minSdk` here is 26, so the
dependency would buy nothing. `NowPlaying` is the one place the view model and
the service meet; the service never touches the reader or its 63 MB of weights.
Skip-to-track is the chapter, because a chapter is the only thing in a book
that answers to a track.

Verified on the emulator: the session is the system's *media button session*,
`state=PLAYING`, metadata `Nacht · Johann Wolfgang von Goethe · Faust I`.
`cmd media_session dispatch pause` stopped the voice — nothing read for ten
seconds afterwards — `dispatch play` started it again, `dispatch next` moved
from *Vorspiel auf dem Theater* to *Nacht*, and `KEYCODE_MEDIA_PLAY_PAUSE`, the
headset button, paused it. Closing the book takes the service, the session and
the notification away; all three were counted as gone.

**2. The volume could not be changed.** Not a routing problem — the track has
always carried `USAGE_MEDIA`. The page had simply claimed the rocker for
turning pages, so the two keys with a printed purpose did nothing else. The
rocker is now decided on release: **a tap turns the page, a hold changes the
volume**, with the system's own slider. Deciding on release is what keeps a
hold from turning a page first, which on electronic paper would be a full
redraw before the slider even appeared. `volumeControlStream` is set to
`STREAM_MUSIC`, so any volume the system handles itself goes to the stream the
voice plays on. Measured: tap 4 → 4 and the page went 7/42 → 8/42; hold down
4 → 3; hold up 3 → 4.

**3. The screen went black and stayed black.** Found while reproducing the
other two, and the worst of the three. The full-refresh black frame was timed
inside the same `LaunchedEffect` that noticed the redraw, and that effect is
keyed on the sentence being spoken. The next sentence cancelled it mid-`delay`,
`endFlash` never ran, and the frame stayed up for good — about a minute of
reading aloud was enough. Everything after it happened on a black screen.

The timing now belongs to `Panel`, in a scope of its own, and the page only
reports that it redrew. Verified: 70 seconds of reading, one full refresh in
the log, page legible afterwards.

Audio focus was still missing at this point. It was built afterwards — §5.9.

### 5.7 Checked again on the right Android

Everything in 5.6 was first checked on an Android 15 emulator. That was the
wrong platform: the Kompakt runs MuditaOS K, and Mudita say it "started from
AOSP 12" with no plan to move to 13 or 14. Three major versions, in exactly the
area 5.6 touches — foreground services, notification permissions and media
controls changed in 13, 14 and 15. So it was redone on
`system-images;android-31;default;arm64-v8a`: AOSP 12, no Google services,
which is as close to MuditaOS K as an emulator gets. Same 480 × 800 at 213 dpi.

Measured there, with the real media keys rather than `cmd media_session`
(API 31's version of that command needs a package name and refuses without
one):

| check | Android 12 |
|---|---|
| foreground service, type `mediaPlayback` | up, notification posted |
| the system's *media button session* | ours |
| `KEYCODE_MEDIA_PLAY` (126) | `PLAYING`, 3 sentences read |
| `KEYCODE_MEDIA_PAUSE` (127) | `PAUSED`, nothing read for 10 s |
| `KEYCODE_MEDIA_NEXT` (87) | → *Prolog im Himmel* |
| `KEYCODE_MEDIA_PREVIOUS` (88) | → *Vorspiel auf dem Theater* |
| rocker tapped | volume 5 → 5, page 2/19 → 3/19 |
| rocker held down / up | 5 → 4 → 5 |
| 75 s of reading | 2 full refreshes, page legible, `underruns=0` |

**No notification permission was asked for, and none was needed** —
`POST_NOTIFICATIONS` is API 33, so on 12 the media controls simply appear. The
permission and its one-time request stay in for a later MuditaOS on a newer
AOSP; on this one they are dead code that costs nothing.

Two things fell out of using the right version:

- **The page is 17 lines, not 15.** This image has no navigation bar at all, so
  the reading page gets all 800 px. The Android 15 emulator had one, and that
  is where the 48 dp went.
- **The reason the navigation bar was left visible may not apply.** It was left
  there because Android 15 put up a grey "Viewing full screen" panel every
  single time it was hidden. That behaviour is Android 15's;
  `immersive_mode_confirmations` is unset here and AOSP 12 shows its
  confirmation once per app at most. Worth revisiting on the device — it is
  nearly two lines of type. Not changed here, because this emulator has no
  navigation bar to hide, so there is nothing to measure.

**Building the emulator again.** The Android 15 AVD was deleted to make room —
the Mac was at 100 % with 3.3 GB free and the emulator wants 7.4 GB, a fixed
hurdle that `-partition-size` does not move.

```
sdkmanager "system-images;android-31;default;arm64-v8a"
avdmanager create avd -n kompakt12 -k "system-images;android-31;default;arm64-v8a"
# then in ~/.android/avd/kompakt12.avd/config.ini:
#   hw.lcd.width=480  hw.lcd.height=800  hw.lcd.density=213  hw.ramSize=2048
emulator -avd kompakt12 -no-snapshot-load -no-boot-anim
```

What this still does not answer is the speed on four Cortex-A53. An emulator on
an M1 says nothing about it. That is what the self-test on the device is for.

### 5.8 Measured on the phone, 25.12.2026

The owner attached the Kompakt over USB. Everything here is first-hand; the
full tables are in `android/BENCHMARK.md` §8.9.

**Speed**, the app's own self-test, threads on "auto" which picks 4:

| voice | mean RTF | worst sentence | load |
|---|---|---|---|
| Lessac, English | **0.621** | 0.765 | 5550 ms |
| Thorsten, German | **0.609** | 0.708 | 5143 ms |

Two threads give 0.782, and **one thread gives 1.363, which would stall**. Four
threads are the condition on this phone, not a nicety. If something else ever
takes the cores, that is where the trouble will come from — not from the mean.

**Gapless.** Faust I read aloud for 2 min 34 s, 38 sentences:
`underruns=0` on every one, `queued=1` throughout. The hardware's own counter,
not an impression.

**Media keys.** `keyevent 127` paused it on the real device. The framework
media session works outside the emulator.

**A defect this found, and the fix.** Backing out of the self-test or the
settings when they had been opened **from the library** sent the app to the
reading screen with no book loaded, which then sat on "Das Buch wird geöffnet"
for ever — 0 % CPU, waiting on a book that was never coming. `back()` in
`ReaderModel.kt` had one unconditional `else -> Screen.READING`. It now falls
to the library whenever no book is open. Both the arrow and the hardware key
go through that one function, so one fix covers both; checked on the phone in
both directions, including that backing out of settings *with* a book open
still returns to the page.

**Not measured.** Ghosting over a long read, battery, and behaviour when the
four cores are busy with something else.

### 5.9 Audio focus, 25.12.2026

The reading used to be deaf to the rest of the phone: a call came in and the
voice carried on underneath it. `AudioFocus.kt` in `:core` now asks the system
for the right to be heard before speaking and hands it back when it stops;
`AudioReader` drives it. Both apps get it, since it sits in the shared module.

**It pauses, it does not duck.** The polite default for music is to drop the
volume while something short plays over it. For spoken word that is useless —
speech at a third of its volume under other speech is not quieter, it is
unintelligible, and the sentence is lost either way. So the request carries
`setWillPauseWhenDucked(true)`: the system hands the app a transient loss
instead of quietly turning it down.

**The one piece of state:** `pausedByFocus`, set only when something else took
the speaker, cleared by every explicit play, pause and stop. It is what stops a
listener who pressed pause during a call from finding the book reading itself
afterwards.

Checked on the phone, against VLC playing a pushed test tone (deleted again
afterwards):

| | |
|---|---|
| focus requested on play | in `dumpsys audio`: `gain: GAIN`, `flags: PAUSES_ON_DUCKABLE_LOSS`, `usage=USAGE_MEDIA content=CONTENT_TYPE_SPEECH` |
| another app takes it | VLC took it at 11:41:46; the last sentence began at 11:41:48, then silence |
| tone ends | **does not resume** — correct, the loss was permanent |
| play pressed again | focus reacquired, media-button session back with us, reading continues |

Checked on the Android 12 emulator, with a simulated incoming call — the
transient case a phone cannot be made to do on demand:

| | |
|---|---|
| call rings | `telecom` on top with `GAIN_TRANSIENT`, our entry stays with `loss: LOSS_TRANSIENT`, voice stops |
| call ends | **resumes by itself**, same sentence; 21 s gap in the log, 11:47:22 → 11:47:43 |
| book closed during the call, then call ends | nothing starts; focus stack empty, session and notification gone |

One test of mine was invalid and is recorded as such: pressing the media pause
key during a call does not reach this app at all — the log shows the system
sending it to `com.android.server.telecom/HeadsetMediaButton`.

### 5.10 A gap in the gaplessness, found while re-checking

The claim in §5.8 — `underruns=0` — is true as measured and is not the whole
story. Three runs on the phone:

| book | length | sentences | underruns |
|---|---|---|---|
| Faust I, from sentence 10 | 2:34 | 38 | **0** |
| English prose, from sentence 30 | 3:00 | 53 | **0** |
| Faust I, from sentence 195 | 1:50 | 25 | **1** |

The one underrun is diagnosed, not a mystery. At 11:55:36 the track did
`pause()` then `flush()` — that is `SpeechPlayer.reset()` called from
`AudioReader.drained()`, so the buffer genuinely ran dry. The three sentences
before it lasted **0.42 s, 1.4 s and 1.8 s**. `LOOK_AHEAD` counts *sentences*,
not *seconds*: three short lines in a row is a look-ahead of about two seconds
of audio, while each one still pays the fixed per-synthesis cost that the
ladder shows does not shrink with the text (3 words = 1.06 s of audio for
0.70 s of compute). Dramatic verse in short lines is exactly where Faust lives,
and prose is why the English book never hit it.

**Not caused by the audio-focus work** — that adds nothing per sentence. It is
a property the look-ahead always had.

**The fix, not built:** measure the look-ahead in seconds of audio queued
rather than in sentences. Left alone deliberately rather than slipped into a
change about something else.

### 5.11 Books and Articles, 26.12.2026

The library has two tabs. **Books** are those that ship; **Articles** arrive
as EPUBs from betterWeb (`~/betterWeb`), the owner's own read-later server.
`Kind` in `Shelf.kt` is the tag. `Epub.kt` in `:core` reads well-formed EPUBs
only, text without pictures. `Articles.kt` keeps the copy of the server's list,
`SyncJob.kt` fetches every half hour, and opening the app fetches at once.

- **Articles are set like proAction's reports** (the owner's wish): Plex Serif,
  justified, hyphenated, a headline over a heavy rule. `ArticlePages.kt` lays
  the article out once and shows a page as a window onto it. `Paragraph.look`
  says what is a heading, quote or list item; `Epub.kt` fills it. The books
  keep `ChapterPaginator` and the sans. The type size setting scales both,
  21 pt there is proAction's 18 pt here. Bold and italic words inside a
  paragraph are not carried over yet.
- The cross beside an article removes it with one tap. "Zurückholen" stands at
  the foot for ten seconds, and only then is the server told.
- The address is `betterweb.url` in `android/local.properties`, not in git.
  Without it the tab says that no server is set up.
- **No APK before this one carried the books or the espeak-ng tables.** A task
  provider handed to `assets.srcDirs` was silently ignored. Nobody saw it,
  because the phone still had both from an earlier install; the new
  `versionCode` made it unpack its voices again and the reading failed. Fixed
  in `eink/build.gradle.kts`. After a build, check:
  `unzip -l eink-release.apk | grep phontab`.
- **Books can be sent too** (1.2, 27.12.2026). The server's list says
  `kind: "book"`; those stand under Books after those that ship, can be
  removed like articles, and are read in the article layout, because only that
  one sets headings. `spec.file != null` is what tells a sent book from a
  shipped one. Installed on the phone; no sent book has been opened there yet.
- Checked on the phone: tabs, opening, German voice, removing, bringing back.
  Not checked: the half-hourly fetch over a longer time, battery.

### 5.12 The launcher icon, 26.12.2026

The app shipped without one, so the Kompakt drew the green Android robot
for it. The icon is `eink/src/main/res/drawable/ic_launcher.xml`, wired up
with `android:icon` in the manifest. It is a plain `<vector>`, **not** an
adaptive icon, and that is the one decision in it worth explaining.

**What the launcher actually does.** `com.mudita.launcher` draws a
third-party icon exactly as the app supplies it: no frame of its own, no
mask, no shadow. The evidence is on the device — 1Password and Apple Music
sit in the app list as full-bleed colour tiles among nothing but line
drawings, while every Mudita app carries the same rounded-square outline.
That outline is therefore part of each icon, not something the launcher
adds. Pulling `com.mudita.notes` off the device and decoding its icon gives
the recipe:

| | |
|---|---|
| form | a single `<vector>`, one file for every density |
| size | 81 dp square, viewport 81 — at 213 dpi exactly the 108 px the launcher draws |
| frame | rounded square, corner radius 19.25, ring 2.5 thick |
| glyph | stroked paths, `strokeWidth` 2.5, round caps, no fill |
| colour | black on nothing; no background, no grey |

betterReader's icon follows all five, so its frame sits flush with the
frames beside it. An adaptive icon would have been the modern answer and
the wrong one: this launcher would have shown it uncropped, and other
launchers' masks would have cut the frame away.

**The picture.** The open book from the notification icon, and three sound
arcs to its right. Each part earns its place: the book alone is the icon of
the Kompakt's own E-Reader, and headphones are the Audio Reader's, so
neither would say which app this is. The arcs say the one thing that is
only true of this one — it reads aloud. Composition: book x 15–49 with the
spine at 32, arcs centred on (52, 40.75) with radii 5, 9.5 and 14; the
whole mark is centred in the 81 box.

**Checked on the phone**, not reasoned about: installed, photographed from
the app list, and compared pixel for pixel against the built-in E-Reader
icon at the same size. The frame is drawn whole, the strokes come out at
three device pixels, and there is no grey anywhere in it. It is legible at
half size as well, which is what the recents list uses.

Not done, and not asked for: `:app`, the ordinary-phone build, still has no
icon. It would want a different one — the Mudita frame is this launcher's
grammar, not Android's.

### 5.13 A new name everywhere, and new books, 27.12.2026

The owner asked for three things: the old project name gone from the folder and
from all text, the first book taken out, and a few intellectually strong free
books about technology, creativity, art and communication in the basic version.

- **The name.** The folder is `~/betterReader`, the iOS sources and target
  `BetterReader`, the Android packages `com.julianwohlleber.betterreader`. The
  repository on GitHub had the right name already.
- **Kept on purpose:** the iOS bundle id, which the signing profile and
  everything the reader has on the iPhone hang off, and the names under which
  settings and reading positions are stored (`acim.…`). Both are invisible, and
  changing them would lose data. The branches `vibe/acim-*` keep their names too.
- **`:app` has a new application id.** The phone build installs beside an old
  copy rather than over it. `:eink` always had its own id and updates in place.
- **The books:** the list and the licences are in the README, the reasons for
  the choice at the top of `Tools/build_books.py`. The first book and its corpus
  builder are deleted; both are in the history before this change.
- `:app` still reads one book, now the first on the shelf.
- **Speech lexicon:** `lexicon-supplement.txt` is built from all English books.
- **Checked on the Android 12 emulator**, updated from the version before: all
  nine books open, a German and an English one are read aloud with
  `underruns=0`, *Faust I* kept its place. The iOS app builds and has not been
  run. `:eink` is 1.3 and is not on the Kompakt yet.
- **After deleting `.build/` the iOS build may not come back** under Xcode 27.3:
  unpacking the macOS half of onnxruntime fails with "symlink 'Resources'
  points to a nonexistent target". Copying `SourcePackages` from an older folder
  under `~/Library/Developer/Xcode/DerivedData/` into `.build/dd-device/` and
  correcting the paths in its `workspace-state.json` was what helped.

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
  which were calibrated in words per minute. All three run at 1.0. The four
  piper voices on the e-ink build are the same: uncalibrated, 1.0, because
  calibration means recording the voice and counting words, and that wants the
  real device.
- **The e-ink build imports EPUBs from betterWeb only** (§5.11). The iOS
  importer for scans and malformed files, 1 080 lines, has no Kotlin twin.
- **`:app` and `:eink` duplicate their voice lists.** `:app` offers Supertonic
  and Kokoro, `:eink` offers the four piper voices, and `ModelSpec.all` holds
  all seven. Nothing is wrong with it; it is just two filters where a
  per-module capability would be cleaner.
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
