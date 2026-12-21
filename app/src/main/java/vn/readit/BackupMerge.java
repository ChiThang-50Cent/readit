package vn.readit;

/** Pure merge/edit rules used when restoring backups from another install. */
final class BackupMerge {
    private BackupMerge() {}

    /**
     * A translation with a timestamp replaces an older local one. Legacy entries without an
     * {@code updated} timestamp never overwrite an existing local translation; they only fill a
     * missing row.
     */
    static boolean shouldImportTranslation(boolean localExists, long localUpdated, long incomingUpdated) {
        if (!localExists) return true;
        if (incomingUpdated <= 0) return false;
        return incomingUpdated > localUpdated;
    }

    /** Stable fingerprint of a book's first chapter text for matching legacy no-UID backups. */
    static String firstChapterHash(String text) {
        return Passages.sha256(text == null ? "" : text);
    }

    /** Legacy backups have no stable id, so only an unambiguous content match reuses a book. */
    static boolean legacyBookMatches(String title, String kind, int chapters, String firstHash,
                                     String candidateTitle, String candidateKind, int candidateChapters,
                                     String candidateFirstHash) {
        return title != null && title.equals(candidateTitle)
                && kind != null && kind.equals(candidateKind)
                && chapters == candidateChapters
                && firstHash != null && firstHash.equals(candidateFirstHash);
    }
}
