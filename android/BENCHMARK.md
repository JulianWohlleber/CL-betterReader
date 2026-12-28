# What this phone can actually do

Everything below was measured on the target device, a **Nokia G22**: Unisoc T606,
two Cortex-A75 and six Cortex-A55 cores, all capped at 1.61 GHz, 3.8 GB RAM, no
accelerator worth the name. Android 14, `arm64-v8a`.

Reproduce any of it with the benchmark that ships in the app:

```
adb shell am start -n com.julianwohlleber.betterreader/.BenchmarkActivity --es kind supertonic
adb logcat -s ReaderBench:I
```

The sentences are a ladder taken from the book itself, at the word counts that
matter: the corpus has 18,495 sentences averaging 15.5 words, 10th percentile 7,
median 15, 90th percentile 25.

## 1. Kokoro-82M int8 cannot stream here

This is the model the iOS build ships and the one this port was meant to use.

| threads | audio | synthesis | **RTF** |
|---|---|---|---|
| 2 | 24.50 s | 92.43 s | **3.77** |
| 4 | 24.50 s | 95.05 s | **3.88** |
| 6 | 24.50 s | 93.5 s | **3.94** |

Per sentence at 2 threads:

| words | audio | synthesis | RTF |
|---|---|---|---|
| 4 | 1.73 s | 6.46 s | 3.74 |
| 8 | 2.18 s | 8.22 s | 3.78 |
| 12 | 3.70 s | 14.01 s | 3.79 |
| 16 | 4.43 s | 16.74 s | 3.78 |
| 20 | 5.13 s | 19.32 s | 3.77 |
| 26 | 7.35 s | 27.68 s | 3.77 |

**A median sentence takes about sixteen seconds to make and four and a half to
say.** RTF is flat across sentence length, so it is not a start-up cost that
amortises — it is the per-sample rate.

Two things follow, and both matter more than the headline number:

- **More threads do not help.** 2, 4 and 6 land within 5 % of each other, and
  the trend is slightly *downward*. That says the limit is memory bandwidth in
  the int8 kernels, not cores — the graph ends up waiting on the little cores.
  There is no configuration of this model that rescues it.
- **No look-ahead depth fixes RTF > 1.** This is the part worth being plain
  about. A deeper buffer only moves *when* you run out. At 3.8x the engine falls
  2.8 s further behind for every second spoken, without bound. Pre-buffering a
  whole chapter is not a workaround either: the Text is ~25 hours of audio, so
  about 95 hours of synthesis.

So Kokoro is kept in the app as a choice, labelled with what it costs, but it is
not what the reader runs by default.

## 2. sherpa-onnx 2.0 has no phonemiser

The obvious next move is a lighter model, and the obvious lighter models are the
piper VITS voices. They do not work with this version of sherpa, and the reason
is worth recording because it sends you down a blind alley otherwise:

```
WARNING: --vits-data-dir is deprecated and ignored in sherpa-onnx >= v2.0.0.
         Please use GenerationConfig.phoneme_codepoints with an external phonemizer
phoneme_codepoints is empty, no lexicon, and no frontend available.
Failed to convert '...' to token IDs
```

The engine loads the model happily — it reported `has_espeak=1, n_speakers=904,
model_type=vits` — and then returns **zero samples** for every sentence. sherpa
2.0 converts text to tokens from a lexicon or not at all.

This is the same trap `CLAUDE.md` records as 2.2 % of the book's words going
missing on iOS, stated in its general form. It rules out, by inspection of what
each archive ships:

- every `vits-piper-en_US-*` voice (espeak-ng-data, no lexicon)
- `kitten-nano-*` (espeak-ng-data, no lexicon)
- `vits-icefall-en_US-ljspeech-{low,medium}` (espeak-ng-data, no lexicon)

What is left are models with a lexicon (Kokoro) and models that need no
phonemiser at all.

## 3. Supertonic int8 streams

`sherpa-onnx-supertonic-tts-int8-2026-03-06`, 92 MB, 44.1 kHz, 10 voice styles.
It indexes unicode directly through `unicode_indexer.bin`, so there is no
phonemiser and no lexicon in the path at all.

| words | audio | synthesis | RTF |
|---|---|---|---|
| 4 | 1.52 s | 1.07 s | 0.70 |
| 8 | 2.12 s | 1.29 s | 0.61 |
| 12 | 3.25 s | 1.67 s | 0.51 |
| 16 | 4.40 s | 2.01 s | 0.46 |
| 20 | 5.08 s | 2.33 s | 0.46 |
| 26 | 7.37 s | 3.14 s | 0.43 |
| **total** | **23.75 s** | **11.51 s** | **0.48** |

**Worst case 0.70, average 0.48** — about eight times faster than Kokoro, and
comfortably inside real time. The worst case is the *shortest* sentence, which
is the right way round: a short sentence costs little absolute time, and the
look-ahead is three sentences deep.

Engine load is 2.3 s (Kokoro: 6.2 s). Asset extraction is 0.2 s.

Two incidental wins over Kokoro:

- **No dropped words.** Having no lexicon means there is nothing to fall out of.
  The 723 words the Kokoro lexicon does not know — `exists`, `god's`, `created`,
  `illusions` — simply are not a category of problem here.
- **No whine.** The 4800 Hz tone and the 2–3 % DC offset that `ClipCleanup`
  exists to remove are artefacts of the int8 Kokoro vocoder. `ClipCleanup` is
  ported and still applied to Kokoro clips, and deliberately *not* applied to
  Supertonic clips: filtering a clean signal only costs a pass over it.

## 4. Choosing the three voices

A multi-speaker model hands you ids, not names. Supertonic's ten styles carry no
labels at all, so each one was made to read the same line and the median
fundamental frequency of the voiced part was measured by autocorrelation over
40 ms windows, gated on energy so the padding silence cannot drag it down:

| sid | F0 | | sid | F0 |
|---|---|---|---|---|
| 0 | 188 Hz | | 5 | 122 Hz |
| 1 | 235 Hz | | 6 | **95 Hz** |
| 2 | 172 Hz | | 7 | 99 Hz |
| 3 | 200 Hz | | 8 | 121 Hz |
| 4 | **149 Hz** | | 9 | 108 Hz |

Clean separation at about 160 Hz. The three the reader offers are **0** (Clara,
a woman in a middle register rather than the highest), **6** (Arthur, the
deepest of the men) and **4** (Ellis, the highest of them, which is as close to
"young" as pitch alone gets you).

`--ez speakers true` reprints the table.

## 5. Opening the book

The corpus is 2.5 MB of JSON holding 32 chapters, 268 sections and 2,572
paragraphs, which split into **18,495 sentences**.

| step | first launch |
|---|---|
| JSON decode | 1.3 s |
| ICU sentence splitting | 6.0 s |
| writing the cache | 1.1 s |

Six seconds of that is ICU's sentence-break rules run over 1.5 M characters, and
it is inherent — the rules are what put the boundaries in the right places, and
a cheaper regex would move the audio positions with them. Reusing one
`BreakIterator` instead of building 2,572 of them helped, but not enough.

So it is paid once. `BookCache` writes the flattened book out, stamped with the
size of the asset it came from and a format version:

**Later launches read it back in 737 ms.**

## 6. Was the reading gapless?

Measured, not judged. `AudioTrack.getUnderrunCount()` counts every time the
track ran dry; across a run of sentences it must not move.

```
adb shell am start -n com.julianwohlleber.betterreader/.PlaybackCheckActivity --ei from 300 --ei count 5
adb logcat -s ReaderCheck:I
```

```
   0.00s  sentence 300  underruns=0
  13.05s  sentence 301  underruns=0
  16.52s  sentence 302  underruns=0
  20.10s  sentence 303  underruns=0
  23.84s  sentence 304  underruns=0
  29.30s  sentence 305  underruns=0
  --- seeking to 317 mid-playback ---
  after seek: sentence=320 playing=true underruns=0

underruns total : 0   (0 means nothing stopped)
marker steps    : 66  regressions: 0
sentences played: 6  reached the last third: 5
```

**Zero underruns** across the run *and* across a seek in the middle of it. The
marker advanced 66 times and never went backwards, and it reached the last third
of all five completed sentences before the voice moved on — so it is not
lagging. (Sentence 301 carries a quoted phrase, which is the case that used to
drop a word on iOS.)

One underrun did show up before this, always at the very first boundary of a
run. The look-ahead only helps once it *is* ahead: starting from silence with
one clip ready hands over two seconds of audio whose successor needs three
seconds to make. `AudioReader.coldStart` now holds the first clip back until the
one after it exists, and the transport shows its spinner while it waits. The
same rule is applied after an underrun, so a shortfall is not restarted into
itself.

## 7. The reading view, on the phone

A locked Android phone refuses `screencap` and pauses the activity, so this
needed the phone awake and unlocked (`adb shell svc power stayon true`).

Confirmed by screenshot while the voice ran:

- all four strengths at once — body grey, the sentence coming next in the
  mid-tone, the sentence being read in full ink, and a translucent orange band
  over two or three words with the text readable through it
- the band travels: "temporary" → "communication with" → "of the Sonship" on
  successive captures, always starting at the word being spoken
- the view turns pages by itself while following the voice (8 → 9 → 14)
- **a swipe moves the view only**: three pages on, header turns to BROWSING with
  "The voice is at 1.I", and the audio ran straight through it (sentences
  132→135, no underrun)
- **a tap moves the audio**: tapping a sentence mid-page jumped the voice from
  sentence 150 to 178 and carried on, with no underrun, and the view returned to
  following

### A bug this found

The view position thrashed — `following=false audio=115 view=102` with no input
at all — because the pager reported *programmatic* scrolls back as if the reader
had swiped. The view following the voice over a page break settles the pager,
the settle handler moved the view to that page's first sentence and dropped out
of following, and the scroll nobody asked for undid the one that had just
happened. A settled page that is already the page the view position implies is
no longer treated as a browse. The same change stopped the voice yanking a page
back out from under a finger already moving it.

## 8. Choosing an engine for the Mudita Kompakt, December 2026

The Kompakt was not attached to this machine while the engine was being chosen.
Everything in §1–§7 was measured on a Nokia G22 with a cable. §8.1–§8.8 are how
the engine was chosen without the target phone, and how far that choice could be
trusted at the time. **§8.9 is the phone itself, on a cable, on 25.12.2026.** Where
the two disagree, §8.9 wins.

### 8.1 sherpa-onnx 1.13.8 has an Android AAR, and it has espeak-ng

This was the open question, and it had never been looked at. It is published:
`sherpa-onnx-1.13.8.aar`, 48 MB, with `jni/arm64-v8a`, `armeabi-v7a`, `x86` and
`x86_64`. The evidence that the phonemiser is in it, rather than the version
number implying it:

```
$ strings jni/arm64-v8a/libsherpa-onnx-jni.so | grep -i espeak
CallPhonemizeEspeak
ESPEAK_DATA_PATH
Failed to initialize espeak-ng with data dir: %s
```

`javap` on `classes.jar` confirms `OfflineTtsVitsModelConfig` carries
`getDataDir`/`setDataDir`, and that `OfflineTtsSupertonicModelConfig` and
`OfflineTtsKokoroModelConfig` are both present. So 1.13.8 is strictly better
than the 2.0.2 the phone build pinned: everything 2.0.2 could do, plus Piper.

**A regression trap this opened.** Under 2.0.2 the Kokoro config needed no
`dataDir`. Under 1.13.8 it does: without one, Kokoro returns zero samples with
model, voices, tokens and lexicon all present and no error. With
`--kokoro-data-dir` pointing at `espeak-ng-data` it synthesises normally. The
fix is in `ModelSpec.Kokoro`; the trap is that moving *back* a major version
broke a model that had been working.

### 8.2 The efficiency cores of an M1 are a usable stand-in for a cheap phone

The performance cores are not. Kokoro at 4 threads: 0.70 on the Mac's P-cores
against 3.88 measured on the G22 — 5.4× out, which is worse than no number.

Run the identical binary through `taskpolicy -b`, so it lands on the two
Icestorm efficiency cores, and Kokoro at 2 threads gives **3.94 against the
G22's measured 3.77** — within 5 %. On the same cores Supertonic gives 0.302
against the G22's measured 0.48, i.e. 1.6× optimistic.

Two anchors, one tight and one loose: the stand-in is good for comparing
engines against each other and rough for predicting a phone. That spread is the
error bar on everything below.

### 8.3 Engine against engine, same binary, same ladder, matched threads

The ladder is `BenchmarkActivity`'s: 4, 8, 12, 16, 20 and 26 words. Totals,
synthesis time over audio duration, driven by the prebuilt `sherpa-onnx-offline-tts`
CLI from release v1.13.8 (the Python wheel was abandoned — it has no
`generate_with_config`, so Supertonic's `num_steps` could not be set to the 4
the Android build uses).

| engine | Mac P, 1 thr | 2 thr | 4 thr | **M1 E-cores, 2 thr** | worst sentence, E |
|---|---|---|---|---|---|
| Supertonic int8 | 0.093 | 0.055 | 0.038 | **0.302** | 0.458 |
| piper de_DE-thorsten-low | 0.082 | 0.044 | 0.029 | **0.231** | 0.337 |
| piper de_DE-thorsten-medium | 0.100 | 0.059 | 0.039 | **0.308** | 0.373 |
| piper en_US-amy-low | 0.071 | 0.042 | 0.027 | **0.235** | 0.276 |
| piper en_US-lessac-medium | 0.102 | 0.062 | 0.040 | **0.338** | 0.407 |
| piper de_DE-dii-high | 0.105 | 0.060 | 0.040 | — | — |
| piper de_DE-thorsten-high | 0.735 | 0.387 | 0.218 | — | — |
| Kokoro-82M int8 | — | 0.781 | 0.702 | **3.940** | — |

**The number the decision rests on:** at matched thread counts, on two
different microarchitectures, Piper *medium* runs at **1.02–1.07×** Supertonic's
RTF and Piper *low* at **0.75–0.80×**. Piper costs no speed, and it speaks
German, which Supertonic cannot. Kokoro is out on both counts, again.

`de_DE-thorsten-high` — the voice the iOS build ships — is **7× slower than
medium**. It must not be carried over to this phone.

**Carried to the Kompakt.** Piper medium on the G22, scaling by the two anchors
above: ≈ 0.30–0.49. Scaling again for 4 × A53 at 2.0 GHz against 2 × A75 +
6 × A55 at 1.61 GHz: an expected **0.4–0.8 mean**. The first leg is two
measurements; the second leg is arithmetic. It is not a measurement and it is
not treated as one — which is why the self-test screen exists.

> Measured afterwards on the phone: **0.621 English, 0.609 German**. The
> extrapolation held, in the middle of its own band. §8.9.

### 8.4 Sound quality, measured

By `CLAUDE.md`'s three-fact test for a vocoder artefact. DC offset relative to
peak, one sentence each:

| voice | DC offset | energy at Fs/5 |
|---|---|---|
| de_DE-thorsten-medium | +0.06 % | +7.9 dB |
| en_US-lessac-medium | −0.00 % | +7.2 dB |
| de_DE-thorsten-low | −0.01 % | +1.8 dB |
| en_US-amy-low | −0.00 % | −1.7 dB |
| Supertonic | −0.26 % | — |
| *Kokoro, for comparison* | *2–3 %* | — |

The 2–3 % Kokoro figure is what `ClipCleanup` exists to remove. Piper is two
orders of magnitude below it and needs no filtering. The energy at Fs/5 differs
per voice rather than sitting at a constant, so it is speech and not a
resampler tone.

Piper medium is 22.05 kHz, low is 16 kHz. **Every piper model is 63 MB whatever
its tier** — low buys speed, not size.

### 8.5 The espeak tables

The 1.8 MB trimmed `espeak-ng-data` the iOS target already ships was tested
against both the German and the English piper voices and works. One shared copy
serves all four voices, against ~18 MB per voice for the full tables: ~64 MB
saved in the APK.

### 8.6 What ran on an emulator, and what that proves

An AVD at the Kompakt's geometry — 480 × 800, 213 dpi, 2 GB RAM, `arm64-v8a`
system image, so the target ABI runs natively on Apple silicon rather than
through translation. It proves the *path*, never the speed.

```
sdkmanager "system-images;android-35;default;arm64-v8a"
avdmanager create avd -n kompakt -k "system-images;android-35;default;arm64-v8a" -d pixel
# then in ~/.android/avd/kompakt.avd/config.ini:
#   hw.lcd.width = 480 / hw.lcd.height = 800 / hw.lcd.density = 213
#   hw.ramSize = 2048 / hw.keyboard = yes
emulator -avd kompakt -no-window -gpu swiftshader_indirect
```

- *Faust I*: 28 chapters, 3 920 sentences, json 132 ms + split 68 ms. Voice
  extracted in 332 ms. `Thorsten (Deutsch) ready in 491 ms, sampleRate=22050
  speakers=1 threads=4`. **German synthesis works**, which is the thing 2.0.2
  could not do.
- The English book of the time: 32 chapters, 18 495 sentences — matches §4 exactly.
  `Lessac (English) ready in 537 ms`.
- Seven sentences of each streamed with `underruns=0` throughout.
- Four threads, not two: `threadCount()` used to be
  `max(2, min(4, cores - 2))`, which gives 4 on the G22's eight cores but only
  **2** on a four-core A53 phone. It is now `max(1, min(4, cores))`. The G22
  number is unchanged; the Kompakt gets twice the threads it would have had.
- The partial-refresh counter reached its interval of 12 after about 40 s of
  reading with the word marker on, and the black frame fired. The 450 ms
  debounce on the word marker is doing its job.

### 8.7 What the chrome cost, measured in lines

The first build put a transport bar along the bottom, as the phone build has.
On this panel — 601 × 361 dp — that was the wrong shape, and the way to see it
was to count lines of type rather than to argue about proportions.

Same passage of *Faust I*, same 21 pt, same device:

| | lines on the page | pages in *Zueignung* |
|---|---|---|
| status bar + header + transport | 12 | 5 |
| one 48 dp status line, no system status bar | **16** | **4** |

A third more text and a fifth fewer page turns — and on this screen a page turn
is a full rewrite, so the second column is the one that costs refreshes.

What moved: play and the menu into the status line, everything rarer onto a
menu *screen*. A screen rather than a panel over the page, because a panel
leaves the page beneath it and bringing it back is a second full rewrite — the
same two writes a screen costs, but a screen gives the controls the whole 601 dp.

### 8.8 One thing in this build that is reasoned, not measured

The ghosting policy: a full-screen black frame every 12 partial refreshes.
Nobody has watched this screen ghost. The interval is a guess with a dial next
to it in the settings, and `Panel.kt` says so in its own header. Everything else
in this section is a number from a measurement; that one is not.

### 8.9 The phone itself, on a cable, 25.12.2026

Everything above this point was chosen without the target device. On
25.12.2026 the owner put the Kompakt on USB and turned on debugging, so this
subsection replaces the arithmetic with readings.

**What the phone is.** Read with `adb shell getprop` and `/proc/cpuinfo`, not
from a spec sheet.

| | |
|---|---|
| model | Mudita Kompakt, `ro.build.display.id` **MuditaOS K 2.0.0** |
| Android | **12 (API 31)**, security patch 2026-11-16 |
| SoC | MediaTek **MT6761V/WBB** (Helio A22) |
| cores | `CPU part 0xd03` × 4 — **Cortex-A53 ×4** |
| max clock | **2 001 000 kHz = 2.0 GHz** |
| ABIs | arm64-v8a, armeabi-v7a, armeabi |
| RAM | 2.86 GB total, 1.35 GB available |
| screen | 480 × 800 at density 213 → **601 × 361 dp** |
| navigation bar | **none** — `dumpsys window` has no NavigationBar window; the phone has physical keys |
| free storage | 6.4 GB |

Three guesses the project had been carrying are now facts: it really is four
A53, they really do run at 2.0 GHz, and Android 12 was the right emulator to
check against (§8.6 had first been run on Android 15 and was redone).

**Speed.** The app's own self-test, same ladder as everywhere else in this
file, `PaperSelfTest` in logcat. Threads on "auto", which picks 4.

| voice | threads | mean RTF | worst sentence | load | unpack |
|---|---|---|---|---|---|
| en_US-lessac-medium | 4 (auto) | **0.621** | 0.765 | 5550 ms | 8 ms |
| de_DE-thorsten-medium | 4 (auto) | **0.609** | 0.708 | 5143 ms | 1278 ms |
| de_DE-thorsten-medium | 2 | 0.782 | 0.907 | 5117 ms | — |
| de_DE-thorsten-medium | 1 | **1.363** | 1.583 | 5134 ms | — |

The German ladder in full, 4 threads — words, audio seconds, compute seconds,
RTF:

| words | audio | compute | RTF |
|---|---|---|---|
| 3 | 1.06 | 0.70 | 0.666 |
| 7 | 1.70 | 1.20 | 0.708 |
| 7 | 1.85 | 1.21 | 0.657 |
| 15 | 3.85 | 2.24 | 0.580 |
| 19 | 4.57 | 2.70 | 0.591 |
| 19 | 5.88 | 3.46 | 0.589 |
| **total** | **18.90** | **11.52** | **0.609** |

**What these numbers say.**

1. The extrapolated 0.4–0.8 was right, and landed mid-band. German is a shade
   faster than English on the same model size, which is the opposite of what
   one might fear from the longer words.
2. Even the worst single sentence, 0.765, leaves a quarter of the sentence's
   own duration as headroom. Short sentences are the tight ones — 0.666 and
   0.708 at the top of the ladder — because the fixed per-call cost does not
   shrink with the text. That is exactly the shape the look-ahead covers.
3. **One thread is 1.363 and would stall.** Four threads are not a convenience
   on this phone, they are the condition. If anything ever competes for the
   four cores — a sync, an indexer, a second app synthesising — the margin is
   gone. This is the number to watch, not the mean.
4. Loading the model costs ~5.1–5.6 s, once per voice per session. The first
   German run also paid 1278 ms to unpack its assets; after that, 8 ms.

**Gapless, on the phone.** Faust I read aloud for 2 min 34 s, 38 sentences,
sentence 10 through 48, through the speaker:

```
12-25 11:31:53.526 D/BetterReader: sentence 48 starts, queued=1 underruns=0
```

`AudioTrack.getUnderrunCount()` **stayed at 0 for every one of the 38
sentences**, and `queued=1` throughout — the look-ahead always had the next
sentence finished before the current one ended. The RTF number says this should
work; this is the hardware saying it did.

**And one run where it did not.** Two further runs the same afternoon:

| book | length | sentences | underruns |
|---|---|---|---|
| English prose, from sentence 30 | 3:00 | 53 | 0 |
| Faust I, from sentence 195 | 1:50 | 25 | **1** |

At 11:55:36 the track did `pause()` then `flush()` — `SpeechPlayer.reset()`
from `AudioReader.drained()`, so it really ran dry. The three sentences before
it lasted **0.42 s, 1.4 s and 1.8 s**. `LOOK_AHEAD` counts sentences, not
seconds: three short lines in a row leave about two seconds of audio ahead
while each still pays the fixed per-synthesis cost the ladder above shows does
not shrink with the text — 3 words costs 0.70 s of compute for 1.06 s of
audio. Verse in short lines is where Faust lives; the prose of the English book never reaches
it. The remedy is to measure the look-ahead in queued seconds rather than in
sentences. Not built.

A calendar reminder from the owner's own assistant appeared over the app
mid-run. The reading continued underneath it without a gap.

**Media keys, on the phone.** `input keyevent 127` paused it: sentence 48 was
the last one, nothing followed in the next 8 s. The framework media session
from `PlaybackService` works on the real device, not just the emulator.

**Audio focus, measured.** `AudioFocus.kt` was added afterwards, so the
reading yields the speaker. On the phone, against VLC playing a pushed test
tone: the request shows up in `dumpsys audio` as `gain: GAIN`,
`flags: PAUSES_ON_DUCKABLE_LOSS`; VLC took the focus at 11:41:46 and the
reading's last sentence began at 11:41:48, then nothing; when the tone ended it
**did not** resume by itself, which is right for a permanent loss; pressing
play took the focus back. On an Android 12 emulator, with a simulated incoming
call — the transient case no phone can be made to perform on demand — the
reading stopped while `telecom` held `GAIN_TRANSIENT` and **resumed by itself**
when the call ended, a 21-second hole in the log at 11:47:22 → 11:47:43. With
the book closed during the call, nothing resumed afterwards.

**What is still not measured.** Ghosting (§8.8). Battery over a long read.
Behaviour when the four cores are busy with something else.

