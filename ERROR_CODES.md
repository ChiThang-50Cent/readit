# ReadIt error codes

All user-visible failures are mapped to one of these stable, raw codes. Raw provider
bodies, exception text, prompts and API keys are never stored in the translations table or
shown in a user message. Vietnamese UI copy is intentionally short and actionable.

`ErrorCodes` (package `vn.readit`) owns the mapping and the minimal message for each code.

| Mã | Ý nghĩa |
| --- | --- |
| `E101` | Không có mạng hoặc không kết nối được trước khi gửi |
| `E102` | Thiếu khóa Gemini, không thể đọc khóa hoặc khóa bị từ chối |
| `E103` | Hết thời gian chờ |
| `E104` | Vượt hạn mức, tần suất gọi hoặc ngân sách tháng |
| `E105` | Yêu cầu hoặc bản dịch sai định dạng, thiếu hoặc sai số đoạn |
| `E106` | Dịch vụ tạm thời không khả dụng |
| `E107` | Nội dung bị chặn |
| `E108` | Chưa xác nhận kết quả, yêu cầu có thể đã tính phí |
| `E109` | Không tìm thấy model dịch |
| `E201` | Thiếu model |
| `E202` | Không thể khởi động giọng đọc |
| `E203` | Không thể tạo âm thanh |
| `E204` | Không thể giải mã hoặc phát âm thanh |
| `E205` | Gói model không hợp lệ hoặc không tương thích |
| `E206` | Tệp model bị lỗi hoặc chưa tải xong |
| `E207` | Không thể gỡ model đang dùng hoặc còn model phụ thuộc |
| `E301` | Không tải được truyện hoặc chương |
| `E302` | Sách không hợp lệ hoặc thiếu nội dung |
| `E303` | Lỗi lưu trữ, cơ sở dữ liệu hoặc tệp |
| `E999` | Lỗi chưa xác định |

Trong **Cài đặt → Đọc**, có thể tắt **Tự thử lại khi dịch lỗi** cho mọi sách. Nút **Thử lại** vẫn hoạt động khi tắt tùy chọn này.

## Interfaces

- `static String ErrorCodes.code(Throwable e)` — maps any failure to one raw code
  (for example `"E101"`), unwrapping causes. Exceptions may implement
  `ErrorCodes.Coded` (`String errorCode()`) to classify themselves; `Gemini.Failure` and
  `Translator.PassagesException` do.
- `static String ErrorCodes.message(String code)` — minimal Vietnamese user message for a
  code; unknown/null codes map to `E999`.
- `static String ErrorCodes.message(Throwable e)` — minimal message for a failure.
- `static String ErrorCodes.translation(Library.Translation row)` — returns `null` when the
  row has no error, its stored code for a new `failed` row, and `E108` for legacy
  `ambiguous` rows (including `pending` rows rolled to `ambiguous` at startup).
- `static String ErrorCodes.translationMessage(Library.Translation row)` — convenience
  message for a row, or `null`.
- `static boolean ErrorCodes.isKnown(String code)` and `static String ErrorCodes.normalize(String code)`.
- `ErrorCodes.Coded` (`String errorCode()`) is implemented by `Gemini.Failure`,
  `Translator.PassagesException` and `ErrorCodes.Failure`; other slices can throw
  `new ErrorCodes.Failure(code, ErrorCodes.message(code))` for a stable classified failure.
- Reader/playback UI should display `ErrorCodes.message(code)` (or
  `ErrorCodes.translationMessage(row)`), never a raw provider response or exception body.
  Downloads store `ErrorCodes.message(e)` as the job failure detail.

## Translation persistence and retry rules

- Translation identity, `PROMPT_VERSION = 1`, style/glossary revision keys and the target
  language embedded in the model identity are unchanged.
- Schema v2 adds nullable `translations.error_code`; existing v1 rows migrate in place.
- States:
  - `pending` — one request is in flight. Preserved text/revision (if any) stays in the row.
  - `done` — complete text; `error_code` is null.
  - `failed` — persisted safe `error_code` (E101–E109); `text` holds any earlier
    manual/done translation so offline or failed explicit retranslation never destroys it.
  - `ambiguous` — legacy rows (and rows caught `pending` at startup); always report `E108`.
- A non-retry call never starts a new paid request for a `failed`/`ambiguous` row. If the
  row still has preserved text, that text is returned; otherwise the cached code/message is
  thrown as `Translator.PassagesException`.
- Each logical attempt sends one Gemini request, except for a confirmed transient HTTP 5xx
  that classifies as `E106` (including 503): those are retried automatically at most twice
  (three HTTP attempts total) with exponential backoff (1 s, then 2 s), respecting a valid
  `Retry-After` header (seconds or HTTP-date, bounded) with cancellable waits. Timeouts
  (`E103`, including HTTP 408/504), uncertain outcomes (`E108`), auth (`E102`), quota/429
  (`E104`), malformed requests/responses (`E105`) and safety blocks (`E107`) are never
  retried automatically. There is no automatic schema-repair retry.
- Automatic HTTP retries stay inside the same logical translation: budget is checked and
  reserved once per translation, `Translator.inFlight` still deduplicates identical requests
  (including explicit retries arriving during one), and prefetch never starts a duplicate.
  Retry logging records only the HTTP status and attempt number (for example
  `Gemini HTTP 503 attempt 1/3`), never the key, request/response body, prompt or book text.
- When the bounded retries are exhausted, `E106` is persisted as `failed`. Automatic paths
  (prefetch and playback production) never retry failed or ambiguous rows. A blocking passage
  with a stored `E106` row recovers on explicit user Play: Play starts one fresh bounded
  logical attempt; success starts narration, and another failure shows `E106` again. Manual
  Retry (`Translator.retranslate` or `translate(..., retry=true)`) remains available for any
  `failed`/`ambiguous` row and issues one fresh logical request, keeping the previous
  text/revision/audio until success, then installing a new revision and invalidating the old
  revision's audio.
- If narrative playback stopped at a missing-translation passage, a successful manual retry
  for that current blocking passage resumes narration from the saved position only when that
  interrupted session was not cancelled (stop, seek, chapter/mode change) and playback is not
  paused; lookahead prefetch restarts with the resumed narration.
- Concurrent identical translation requests are deduplicated through `Translator.inFlight`.
- Pre-send failures (missing key, offline connect) persist a failed code without billing;
  failures after the request was written that leave the outcome unknown persist `E108`.
  A crash during `pending` rolls the row to legacy `ambiguous`/`E108` on next launch.
- Export/import continues to carry only `done` translations; manual edits clear errors.
