package vn.readit;

/** Desktop regression for M2 translation timestamp rules and M3 legacy no-UID book matching. */
public final class BackupMergeTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        // M2: legacy entries without updated only fill missing rows; they never overwrite local text.
        check(BackupMerge.shouldImportTranslation(false, 0, 0),
                "missing row is inserted even without a timestamp");
        check(!BackupMerge.shouldImportTranslation(true, 100, 0),
                "legacy no-timestamp entry must not overwrite an existing translation");
        check(!BackupMerge.shouldImportTranslation(true, 100, 50),
                "older timestamped entry must not overwrite newer local translation");
        check(!BackupMerge.shouldImportTranslation(true, 100, 100),
                "equal timestamp must not overwrite");
        check(BackupMerge.shouldImportTranslation(true, 100, 101),
                "newer timestamped entry replaces older local translation");
        check(BackupMerge.shouldImportTranslation(true, 0, 1),
                "timestamped entry replaces local row whose timestamp is absent");

        // M3: legacy no-UID books need title, kind, chapter count and first chapter hash match.
        String firstA = BackupMerge.firstChapterHash("Chapter A text");
        String firstB = BackupMerge.firstChapterHash("Chapter B text");
        check(firstA.equals(BackupMerge.firstChapterHash("Chapter A text")), "fingerprint is stable");
        check(!firstA.equals(firstB), "different first chapters have different fingerprints");
        check(BackupMerge.legacyBookMatches("Pasted text", "text", 3, firstA,
                        "Pasted text", "text", 3, firstA),
                "same legacy book content matches");
        check(!BackupMerge.legacyBookMatches("Pasted text", "text", 3, firstA,
                        "Pasted text", "text", 2, firstA),
                "different chapter count must create a new book");
        check(!BackupMerge.legacyBookMatches("Pasted text", "text", 3, firstA,
                        "Pasted text", "text", 3, firstB),
                "different first chapter must create a new book");
        check(!BackupMerge.legacyBookMatches("Pasted text", "text", 3, firstA,
                        "Other title", "text", 3, firstA),
                "different title must create a new book");
        check(!BackupMerge.legacyBookMatches("Pasted text", "text", 3, firstA,
                        "Pasted text", "web", 3, firstA),
                "different kind must create a new book");

        // Re-importing the same legacy backup after the first import matches the created local book;
        // a second distinct old Pasted text book with a different first chapter does not match it.
        String createdFirst = BackupMerge.firstChapterHash("First pasted story");
        check(BackupMerge.legacyBookMatches("Pasted text", "text", 2, createdFirst,
                        "Pasted text", "text", 2, createdFirst),
                "re-import of the same legacy backup is idempotent");
        String otherOldBook = BackupMerge.firstChapterHash("Second unrelated pasted story");
        check(!BackupMerge.legacyBookMatches("Pasted text", "text", 2, otherOldBook,
                        "Pasted text", "text", 2, createdFirst),
                "distinct old Pasted text books must not merge");
        System.out.println("BackupMergeTest: ALL PASS");
    }
}
