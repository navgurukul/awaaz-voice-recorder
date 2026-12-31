# Speech engine

**1 Jan 2027: all speech to text is TinyASR** (this section). Vosk (19 Dec) and sherpa-onnx's IndicConformer and Parakeet
(20 Dec) came before it; their tests follow for history. sherpa-onnx stays only for speaker labels.

## TinyASR (1 Jan 2027)

[TinyASR](https://github.com/dkaraush/tinyasr) (Apache-2.0, Rust with a C API), pinned to commit `c2e03f2`.

| | Before | TinyASR |
|---|---|---|
| Languages | Hindi, English | 13: Hindi, English, Marathi, Bengali, Telugu, Tamil, Gujarati, Urdu, Kannada, Odia, Malayalam, Punjabi, Assamese |
| Download | 182 MB Hindi, 104 MB English, and 44 / 38 MB more for voice typing | 32 to 39 MB a pack; a pack writes 1 to 5 languages, recordings and voice typing alike |
| Which language | the person chose | heard on the phone (4 MB detector inside the app), or chosen |
| English words in Hindi speech | in Hindi letters | in English letters, or Hindi letters with a switch |

### Which pack, and when it is downloaded

As in TinyASR's own demo (`web/index.html`): a small detector, `tinylid`, hears the language first, and only that
language's pack is fetched.

- Recording: the detector gets up to 30 s of speech from the first 2 minutes and must be 0.6 sure; then shorter
  beginnings (20, 10, 5 s at 0.6, 2 s at 0.75, 1 s at 0.85).
- Voice typing: it starts in the language used last (else the phone's) and is checked after 1, 2, 5, 10 and 20 s of
  speech. Another language takes over from the first word; a confirmed one moves only at 0.8.
- Ours, not the demo's: nothing is downloaded before the person has seen the size and tapped; and when the detector isn't
  sure about a recording, the app names its guess and asks, instead of writing in a language that may be wrong.

### Measured inside the app

`tools/speech_eval.sh`, app 0.1.15 on an emulator like a small phone (2 GB, 2 cores, on a busy laptop), 1 Jan 2027. Small sets, so
read the numbers as rough. The same test counts words in another script as wrong.

| Clips | Wrong words, recording | Wrong words, voice typing |
|---|---|---|
| Hindi, FLEURS dev, 24 clips | 10% | 9% |
| Indian English, Svarah, 24 clips | 11% | 12% |
| Bengali, Tamil, Telugu, Kannada, one computer-voiced clip each | only shows that each pack works | |

- The old Hindi and English engines had 10.5% and 8% on 40 other FLEURS clips a language (20 Dec, below), so accuracy on read
  speech is about the same, not better; the gain is languages, size and voice typing. Not compared on the same clips.
- About 0.03 to 0.09 s of work per second of sound on that emulator; at most 69 MB of native memory.
- Hearing the language: of 62 clips the detector was sure of 36, and right in all 36. Short Indian English is its weak
  spot: a 3 to 8 s clip often gets half its score as "other". Leaving "other" out made a few more right (11 of 20, not
  9) but some confidently wrong (4 of 20), so we kept the demo's thresholds and ask when unsure.
- MUCS (Hindi with English words) could not be scored: some of its reference lines belong to other audio, and it spells
  English words in either script. Read by eye, most lines were right; one clip of ten came back empty.
- Not measured: Marathi, Urdu, Gujarati, Punjabi, Odia, Assamese and Malayalam by us at all (TinyASR's own figures: 13 to 20%
  wrong words on FLEURS); noisy rooms; a real cheap phone.

### How it is built

`tools/build_tinyasr.sh` builds `libtinyasr.so` for the three phone types (0.7 to 1.4 MB each, 16 KB pages, only the C
API visible). 32-bit phones need the `thumbv7neon` target: TinyASR's code for them is NEON assembly.

## Vosk (19 Dec 2026)

### What we needed

- Hindi, English and mixed speech turned into text on the phone, no internet after a one-time download.
- Runs on cheap phones (2–3 GB RAM, older ARM cores) without being killed, and in chunks so a long recording can
  resume after the app is closed.
- Live dictation (words appear while you speak), so the engine must stream.
- A small, honest download size shown before downloading.

### Candidates

| Engine / model | Download | Streams | Licence |
|---|---|---|---|
| Vosk `vosk-model-small-hi-0.22` | 44 MB | yes | Apache 2.0 |
| Vosk `vosk-model-small-en-in-0.4` | 38 MB | yes | Apache 2.0 |
| whisper.cpp tiny (multilingual) | 75 MB | no (30 s windows) | MIT |
| whisper.cpp base (multilingual) | 142 MB | no | MIT |

### Test

`FLEURS` validation clips (Google, CC BY 4.0): 20 Hindi (`hi_in`) and 15 English (`en_us`), each normalised to the same
peak level. Desktop CPU, single thread. The machine was busy with other jobs, so speed numbers (RTF = seconds of work per
second of audio) are pessimistic; word error rate (WER) and character error rate (CER) are not affected.

| Engine | Language | WER | CER | RTF (busy PC) | Memory |
|---|---|---|---|---|---|
| Vosk small hi | Hindi | **0.14** | 0.07 | 1.3 | ~140 MB |
| Vosk small en-in | English (US speakers) | 0.61 | 0.53 | 1.1 | ~100 MB |
| Whisper tiny | Hindi | 1.03 | 0.94 | 4.6 | ~60 MB + |

Whisper base was not finished: on the busy machine it ran slower than tiny, which already needs about 4.6 s per second of
audio. On a cheap phone that is far too slow for an hour-long class.

### Decision

**Vosk small models**, one pack per language, downloaded on first use from our mirror
(`github.com/navgurukul/awaaz-models`, release `v1`), falling back to alphacephei.com, SHA-256 checked.

- Hindi is good (about 1 word in 7 wrong on read speech), small, low on memory and streams for dictation.
- Whisper tiny produced mostly wrong Hindi words, and Whisper is not streaming.
- English with the Indian-English model is weak on American speakers (FLEURS en_us); it should be better on Indian
  speakers, who are our users, but we have not measured that. We say "draft text, you can edit it" in the app, and
  never promise accuracy in the listing.

### Things we learned

- Vosk returns empty text on very quiet audio. The app raises quiet audio before recognition (`LevelNormalizer` in
  `audio/Audio.kt`: target RMS 3000, at most 30x gain, leaves hiss alone).
- Next to try: `vosk-model-small-en-us-0.15` for English, and a test set of Indian English and Hinglish recordings
  from real users (with consent), measured on a low-end phone rather than a PC.

## Update, 20 Dec 2026: sherpa-onnx for text from recordings

People found the text "not usable". Re-tested on FLEURS test clips (40 per language, each one sentence, normalised
level, same PC, 2 threads, all four runs at once so speed is comparable):

| Engine / pack | Language | WER | CER | RTF |
|---|---|---|---|---|
| Vosk small hi | Hindi | 0.158 | 0.072 | 0.34 |
| **AI4Bharat IndicConformer hi, CTC int8** (sherpa-onnx) | Hindi | **0.105** | **0.039** | 0.16 |
| Vosk small en-in | English | 0.516 | 0.390 | 0.37 |
| **NVIDIA Parakeet TDT-CTC 110M int8** (sherpa-onnx) | English | **0.080** | **0.048** | 0.08 |

Long recordings (30 sentences joined with random pauses, cut by the Silero voice detector, one line per cut): Hindi
WER 0.13, English 0.12. Padding the cuts with extra audio made Hindi worse (neighbouring words repeated), so we don't.
The detector must get 512-sample windows: fed 16k-sample blocks it noticed speech up to a second late and lost the
first words of a sentence (seen on the emulator, fixed).

Decision:
- Text from recordings: sherpa-onnx 2.0.4 (Apache-2.0; static-linked onnxruntime AAR fetched by Gradle, SHA-256
  checked). Packs in `navgurukul/awaaz-models` release `v2`: `awaaz-hi-indicconformer-int8.zip` (182 MB, MIT model,
  export Apache-2.0) and `awaaz-en-parakeet-110m-int8.zip` (104 MB, CC BY 4.0), each with `silero_vad.onnx` (MIT) and a
  NOTICE.txt. English comes out with capitals and punctuation; Hindi has none.
- Hindi pack writes English words in Devanagari; good for Hinglish reading, not for English sentences.
- Voice typing keeps Vosk small (streams words as you speak).
- Still to measure: Indian-accented English and real Hinglish, on a low-end phone.
