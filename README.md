# Awaaz, a voice recorder

A voice recorder for Android that turns speech into text on the phone, in 13 languages: Hindi, English, Marathi,
Bengali, Telugu, Tamil, Gujarati, Urdu, Kannada, Odia, Malayalam, Punjabi and Assamese. It hears which language is spoken,
cleans up noise, trims, labels speakers, and types what you say. Recordings and text never leave the phone unless you
share them.

Free, with no ads and no account. Made by [NavGurukul](https://www.navgurukul.org), a non-profit.
[On Google Play](https://play.google.com/store/apps/details?id=org.navgurukul.awaaz)

## Set it up on your computer

You need JDK 17 and the Android SDK (`ANDROID_HOME`, or `sdk.dir` in `local.properties`) with NDK 28.2.13676358 and
CMake 3.22.1; the build fetches those two by itself if the SDK's licences are accepted.

```bash
./gradlew testDebugUnitTest :app:assembleDebug        # tests, and app/build/outputs/apk/debug/
```

The screen tests draw the app's main screens into `app/build/shots/`, without an emulator.

### Analytics

The published app counts anonymous usage, which people can turn off. That needs a Firebase project's
`app/google-services.json`, which isn't here. Without it the app works and sends nothing.

## What is where

- `app/src/main/java/org/navgurukul/awaaz/`: the app (Kotlin, Compose). `record/` records, `audio/` decodes, cleans and
  edits, `transcribe/` makes the text, `ui/` has the screens.
- `app/src/main/cpp/`: noise removal (RNNoise) and the bridge to TinyASR. The TinyASR libraries in `cpp/tinyasr/` are
  built by `tools/build_tinyasr.sh` from the commit named in `cpp/tinyasr/COMMIT`.
- `docs/speech-engine.md`: how the speech engine was chosen, with measurements.
- `tools/speech_eval.sh`: runs the engine in the app on a phone or emulator with your own clips, and scores it.

## Licence

Copyright © 2026-2027 NavGurukul Foundation for Social Welfare.

Awaaz is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License,
version 3, as published by the Free Software Foundation. It comes with no warranty. See [LICENSE](LICENSE).

These parts have their own licences:

| Part | Licence |
|---|---|
| [TinyASR](https://github.com/dkaraush/tinyasr): `app/src/main/cpp/tinyasr/`, `assets/speech/tinylid.bin`, and the speech packs the app downloads | Apache-2.0 (`app/src/main/cpp/tinyasr/LICENSE`) |
| [Silero VAD](https://github.com/snakers4/silero-vad): `assets/speech/silero_vad.onnx` | MIT |
| [RNNoise](https://gitlab.xiph.org/xiph/rnnoise): `app/src/main/cpp/rnnoise/` | BSD 3-Clause |
| sherpa-onnx (downloaded by the build, for speaker labels) | Apache-2.0 |
| The speaker-label pack the app downloads: pyannote segmentation, 3D-Speaker CAM++ | MIT, Apache-2.0 |
| Google's Firebase libraries (downloaded by the build) | Google's own terms; they are not free software |

The names "Awaaz" and "NavGurukul" and their logos are not covered by the licence.
