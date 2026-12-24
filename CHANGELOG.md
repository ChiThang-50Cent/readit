# Changelog

APKs and install notes are on the [releases page](https://github.com/ChiThang-50Cent/readit/releases).

## 1.3 (2026-12-25)

### Added

- The app is now also in English. It follows the phone's language: Vietnamese stays Vietnamese, and
  any other language shows English. To pick one yourself, open Settings → App language.

### Changed

- Narration pauses longer between sentences and paragraphs, at the pace of a storyteller. This also
  applies to audio that is already downloaded.
- In Vietnamese, storage sizes and costs are written with a decimal comma.

## 1.2 (2026-12-23)

### Changed

- Translation sends up to four passages per request, so a chapter needs about a third of the
  requests and costs less. The passage you are waiting for is still translated first. Existing
  translations are kept.
- Each request now includes the text right before it, also across chapters, to keep names and
  forms of address consistent.
- Translation instructions are clearer about quotation marks, forms of address and general "you".
  Names of skills, items and organizations are translated; names of people and places are not.
- When the translation service asks for a short pause, the app waits and continues. When its quota
  is used up, the app says so instead of pointing to the monthly budget.

### Fixed

- Translations with damaged Vietnamese text are requested once more instead of being saved.
- Quotation marks dropped from spoken lines are put back.
- Changing a book's glossary or translation profile no longer hides its saved translations. The
  change applies to new translations and to passages you retranslate.

## 1.1 (2026-12-22)

1.1 imports backups made by 1.0, but 1.0 cannot read backups made by 1.1. The library is upgraded
on first launch, so going back to 1.0 means reinstalling and restoring a 1.0 backup.

### Changed

- Turbo voices use less CPU: about 24% less while narrating, measured on a Galaxy Z Flip3. No new
  model download is needed.
- Downloads paused by heat or by listening are checked again about every minute, and show why they
  are waiting.
- Backups are written book by book, so large libraries need less memory. Existing data is merged
  more carefully on import.
- Links must use HTTPS, and links to private or local addresses are refused.
- Model packs from outside the catalog ask for confirmation before installing.

### Fixed

- Rotating the phone no longer loses the open screen or running imports.
- In landscape, buttons no longer sit under the navigation bar.
- Seeking, pausing and changing voice or chapter no longer race with narration that is still being
  generated.
- Opening Settings no longer freezes while voices load.
- Deleting a book also deletes its downloaded audio.
- Failed Gemini requests that used tokens now count toward the monthly budget.

## 1.0 (2026-12-20)

First public release.

- Import from web links, EPUB, TXT, HTML or pasted text.
- English to Vietnamese translation with Google Gemini, stored on the device. Original, Vietnamese
  and bilingual views, with a glossary and translation style per book.
- On-device narration with VieNeu-TTS: background playback, lock-screen and Bluetooth controls,
  sleep timer and sentence highlight.
- Pronunciation dictionary, background music, offline downloads, bookmarks, and usage and budget
  tracking.
