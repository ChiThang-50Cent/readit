# ReadIt

Android app for reading English web novels and ebooks in Vietnamese and listening to them.
It translates chapters with Google Gemini (bring your own API key) and narrates them
on-device with [VieNeu-TTS](https://github.com/pnnbao97/VieNeu-TTS).

The interface is in English and Vietnamese. It follows the phone's language, or the one chosen in
Settings → App language.

See the [changelog](CHANGELOG.md) for what changed in each release.

## Features

- **Import** from an HTTPS web link, EPUB, TXT, HTML or pasted text.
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
  and charging constraints and a cost estimate. Downloads wait while the phone is hot, and audio
  downloads also wait while you are listening.
- **Library**: covers, exact resume, bookmarks, notes, usage and monthly budget tracking,
  export/import (the API key is never exported). Backups made by 1.0 can be imported; 1.0 cannot
  read backups made by 1.1 or later.

## Privacy

- Your Gemini API key is stored encrypted with Android Keystore (AES-GCM) and only sent to
  Google's Gemini API.
- Narration runs entirely on the device.
- All connections use HTTPS, and Android cloud backup and device transfer are turned off for the
  app's data.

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
`build/private/` if missing. Android only installs an update signed with the same key as the
installed app, so keep that file.

To sign with your own key, set `RELEASE=1` together with `READIT_KEYSTORE`,
`READIT_STORE_PASSWORD`, `READIT_KEY_ALIAS` and `READIT_KEY_PASSWORD`.

The Turbo codec graph in `assets/` is generated from the MOSS model by
`tools/codec-dynamic-cache.py` (needs the Python `onnx` package). It only has to be regenerated
when the codec version in `catalog.json` changes.

## Tests

Desktop tests use plain `javac`/`java` and need no device, network or API key. Run `./build.sh`
first; some suites use its output:

```sh
for t in tools/tests/*/run.sh; do "$t" || break; done
```

The other files in `tools/tests` are single-file tests that compile against the sources in
`app/src/main/java/vn/readit`.

## Project layout

```
app/src/main/
  java/vn/readit/   all app sources (single package, no AndroidX)
  native/           JNI helper for the Turbo engine
  assets/           model catalog, Turbo codec graph, pronunciation data, fonts
  res/              icons, music, styles, interface text (English in values/, Vietnamese in values-vi/)
tools/              data generation scripts and tests
build.sh            build script
ERROR_CODES.md      user-visible error codes
CHANGELOG.md        changes in each release
```

## License

[Apache License 2.0](LICENSE). Third-party fonts, icons, data and music are listed in
[NOTICE](NOTICE).
