# ReadIt

Android app for reading English web novels and ebooks in Vietnamese and listening to them.
It translates chapters with Google Gemini (bring your own API key) and narrates them
on-device with [VieNeu-TTS](https://github.com/pnnbao97/VieNeu-TTS).

The interface is in Vietnamese.

## Features

- **Import** from a web link, EPUB, TXT, HTML or pasted text.
- **Translation** EN → VI with Gemini Flash-Lite, paragraph-aligned, stored on device so the
  same passage is never sent twice. Original / Vietnamese / Bilingual views, per-book glossary
  and translation style, manual edits and retranslation of a single passage.
- **On-device narration** with VieNeu Nano or Turbo models, downloaded from Hugging Face inside
  the app (not bundled in the APK). Custom voice packs can be imported from a zip or link.
- **Player**: background playback, lock-screen and Bluetooth controls, speed 0.5–2.5×, sleep
  timer, sentence/chapter navigation, highlight and auto-scroll of the spoken sentence,
  tap a sentence to play from there.
- **Pronunciation dictionary** (per book and global) and automatic English name pronunciation.
- **Background music** with playlist, ducking and fades.
- **Downloads**: original, translated or pre-rendered audio for the next chapters, with Wi-Fi
  and charging constraints and a cost estimate.
- **Library**: covers, exact resume, bookmarks, notes, usage and monthly budget tracking,
  export/import (the API key is never exported).

## Privacy

- Your Gemini API key is stored encrypted with Android Keystore (AES-GCM) and only sent to
  Google's Gemini API.
- Narration runs entirely on the device.

## Requirements

- Android 10 (API 29) or newer, arm64-v8a. Turbo voices need a recent phone with about 2 GB of
  free memory.
- A Gemini API key from [Google AI Studio](https://aistudio.google.com/apikey) for translation.

## Building

There is no Gradle. `build.sh` calls the Android SDK tools directly.

Prerequisites:

- JDK 17+
- Android SDK with `platforms/android-36` and `build-tools/36.0.0` (`ANDROID_HOME`, default
  `~/Android/Sdk`)
- [Zig](https://ziglang.org) (cross-compiles the small native helper in `app/src/main/native`)
- Python 3, `curl`, `unzip`, `zip`

```sh
./build.sh          # → build/ReadIt.apk
adb install -r build/ReadIt.apk
```

The first build downloads ONNX Runtime and jsoup from Maven Central and generates the
pronunciation tables with `tools/phonemes.py`. A debug signing key is created in
`build/private/` if missing.

## Tests

Desktop tests use plain `javac`/`java` and need no device, network or API key:

```sh
tools/tests/reader-follow/run.sh
tools/tests/translation-reliability/run.sh
tools/tests/reader-format/run.sh
tools/tests/repository-logic/run.sh
```

The other files in `tools/tests` are single-file tests that compile against the sources in
`app/src/main/java/vn/readit`.

## Project layout

```
app/src/main/
  java/vn/readit/   all app sources (single package, no AndroidX)
  native/           JNI helper for the Turbo engine
  assets/           model catalog, pronunciation data, fonts
  res/              icons, music, styles
tools/              data generation scripts and tests
build.sh            build script
ERROR_CODES.md      user-visible error codes
```

## License

[Apache License 2.0](LICENSE). Third-party fonts, icons, data and music are listed in
[NOTICE](NOTICE).
