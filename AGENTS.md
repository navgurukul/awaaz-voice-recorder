# Notes for contributors and coding agents

- Run `./gradlew testDebugUnitTest :app:assembleDebug` before you open a pull request.
- `bash tools/emulator_check.sh <app.apk>` walks through the main screens on a running emulator. GitHub runs it on every pull
  request, so if you change words on those screens, change them in `tools/device_walk.py` too.
- No ads, no account. The network is used only for a speech pack the person asked for, after they saw its size, and for
  anonymous counts they can turn off. Never sound, text, titles or file names.
- A recording must survive the app being killed: we record AAC in ADTS frames and copy into `.m4a` on stop.
- Look and feel: always dark, with the lights in `ui/Glow.kt`. What can be pressed looks raised; what is only to read is
  flat. `RecordRed` is only for recording. Endless motion only for live sound.
- Every new text goes into `res/values/strings.xml` and `res/values-hi/strings.xml`.
- Never commit `google-services.json`, signing keys or logs of prompts.
- Never add AI attribution ("Generated with…", "Co-Authored-By" an assistant) to commits, pull requests, comments or files.
