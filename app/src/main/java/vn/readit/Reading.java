package vn.readit;

import java.util.ArrayList;
import java.util.List;

/** Builds the text shown in the reader for one passage in each bilingual mode. */
final class Reading {
    static final String ORIGINAL = "original";
    static final String VIETNAMESE = "vietnamese";
    static final String BILINGUAL = "bilingual";

    static final class Block {
        final int start, end;
        final boolean translation;
        Block(int start, int end, boolean translation) {
            this.start = start;
            this.end = end;
            this.translation = translation;
        }
    }

    static final class View {
        String text = "";
        /** Sentences used for narration and highlighting, with offsets into text. */
        List<Passages.Sentence> sentences = new ArrayList<>();
        /** Paragraph runs in text, used to style source and translation differently. */
        List<Block> blocks = new ArrayList<>();
        boolean translated;
        boolean highlightable = true;
    }

    private Reading() {}

    static String mode(String value) {
        if (VIETNAMESE.equals(value) || BILINGUAL.equals(value)) return value;
        return ORIGINAL;
    }

    static View build(String original, String translation, String mode) {
        View view = new View();
        String chosen = mode(mode);
        boolean hasTranslation = translation != null && !translation.trim().isEmpty();
        boolean showTranslation = hasTranslation && !chosen.equals(ORIGINAL);
        view.translated = showTranslation;
        if (!showTranslation) {
            List<String> paragraphs = Passages.paragraphs(original);
            view.text = original;
            view.blocks.add(new Block(0, view.text.length(), false));
            view.sentences = Passages.sentences(paragraphs);
            return view;
        }
        List<String> sourceParagraphs = Passages.paragraphs(original);
        List<String> targetParagraphs = Passages.paragraphs(translation);
        if (chosen.equals(VIETNAMESE)) {
            view.text = join(targetParagraphs);
            view.blocks.add(new Block(0, view.text.length(), true));
            view.sentences = Passages.sentences(targetParagraphs);
            return view;
        }
        StringBuilder text = new StringBuilder();
        List<Integer> targetOffsets = new ArrayList<>();
        List<int[]> sourceRuns = new ArrayList<>();
        int count = Math.max(sourceParagraphs.size(), targetParagraphs.size());
        for (int i = 0; i < count; i++) {
            if (text.length() > 0) text.append("\n\n");
            if (i < sourceParagraphs.size()) {
                int start = text.length();
                text.append(sourceParagraphs.get(i));
                sourceRuns.add(new int[]{start, text.length()});
            }
            if (i < targetParagraphs.size()) {
                if (i < sourceParagraphs.size()) text.append("\n\n");
                targetOffsets.add(text.length());
                text.append(targetParagraphs.get(i));
            }
        }
        view.text = text.toString();
        for (int[] run : sourceRuns) view.blocks.add(new Block(run[0], run[1], false));
        // Translation runs cannot be known until the text is assembled; rebuild them from offsets.
        for (int i = 0; i < targetParagraphs.size(); i++) {
            int start = targetOffsets.get(i);
            int end = start + targetParagraphs.get(i).length();
            view.blocks.add(new Block(start, end, true));
        }
        view.blocks.sort((a, b) -> Integer.compare(a.start, b.start));
        List<Passages.Sentence> targetSentences = Passages.sentences(targetParagraphs);
        int base = 0;
        for (int i = 0; i < targetParagraphs.size(); i++) {
            int offset = i < targetOffsets.size() ? targetOffsets.get(i) : 0;
            for (Passages.Sentence sentence : targetSentences) {
                if (sentence.paragraph != i) continue;
                int start = offset + sentence.start - base;
                view.sentences.add(new Passages.Sentence(sentence.text, i, start, start + sentence.text.length()));
            }
            base += targetParagraphs.get(i).length() + 2;
        }
        return view;
    }

    /**
     * True when the requested mode needs a translation but the passage is still showing the
     * original text. Used by the reader so English is never labelled as a translation.
     */
    static boolean originalFallback(View view, String mode, boolean needsTranslation) {
        return needsTranslation && !ORIGINAL.equals(mode(mode)) && (view == null || !view.translated);
    }

    /**
     * Maps a character offset in {@link View#text} to the index of a narration sentence.
     * Translation sentences map directly. In bilingual mode a source paragraph has no
     * sentence mapping of its own, so it resolves to the first sentence of the aligned
     * translated paragraph (never an invented English-to-Vietnamese sentence pairing).
     */
    static int sentenceIndexAt(View view, int offset) {
        if (view == null || view.sentences == null || view.sentences.isEmpty()) return -1;
        int length = view.text == null ? 0 : view.text.length();
        int at = Math.max(0, Math.min(length, offset));
        for (int i = 0; i < view.sentences.size(); i++) {
            Passages.Sentence sentence = view.sentences.get(i);
            if (at >= sentence.start && at <= sentence.end) return i;
        }
        if (view.translated && view.blocks != null) {
            int sourceParagraph = 0;
            for (int b = 0; b < view.blocks.size(); b++) {
                Block block = view.blocks.get(b);
                if (block.translation) continue;
                int start = Math.max(0, Math.min(length, block.start));
                int end = Math.max(start, Math.min(length, block.end));
                int limit = length + 1;
                if (b + 1 < view.blocks.size()) {
                    Block next = view.blocks.get(b + 1);
                    limit = Math.max(start, Math.min(length, next.start));
                }
                if (at >= start && at < limit) {
                    int mapped = sentenceForParagraph(view, sourceParagraph);
                    if (mapped >= 0) return mapped;
                }
                sourceParagraph++;
            }
        }
        int nearest = -1;
        int nearestDistance = Integer.MAX_VALUE;
        for (int i = 0; i < view.sentences.size(); i++) {
            Passages.Sentence sentence = view.sentences.get(i);
            int distance;
            if (at < sentence.start) distance = sentence.start - at;
            else if (at > sentence.end) distance = at - sentence.end;
            else distance = 0;
            if (distance < nearestDistance) {
                nearestDistance = distance;
                nearest = i;
            }
        }
        return nearest;
    }

    /**
     * Where a followed sentence's top should sit inside the visible reading band. Whole
     * multi-line sentences stay inside the band when they fit; a sentence taller than the
     * band starts at the top of the band so its beginning is never under the controls.
     */
    static int followTargetTop(int sentenceTop, int sentenceBottom, int visibleTop, int visibleBottom,
                               int lead) {
        int band = visibleBottom - visibleTop;
        if (band <= 0) return sentenceTop;
        int height = Math.max(0, sentenceBottom - sentenceTop);
        if (height >= band) return visibleTop;
        int offset = Math.max(0, Math.min(lead, band - height));
        return visibleTop + offset;
    }

    /**
     * Pixel distance to scroll list content so the sentence is fully inside the visible band.
     * Positive values scroll the list forward (content moves up). Zero means it is already
     * fully visible and must not move.
     */
    static int followDelta(int sentenceTop, int sentenceBottom, int visibleTop, int visibleBottom,
                           int lead) {
        if (visibleBottom <= visibleTop) return 0;
        if (sentenceTop >= visibleTop && sentenceBottom <= visibleBottom) return 0;
        return sentenceTop - followTargetTop(sentenceTop, sentenceBottom, visibleTop, visibleBottom, lead);
    }

    private static int sentenceForParagraph(View view, int paragraph) {
        for (int i = 0; i < view.sentences.size(); i++) {
            if (view.sentences.get(i).paragraph == paragraph) return i;
        }
        int after = -1;
        for (int i = 0; i < view.sentences.size(); i++) {
            if (view.sentences.get(i).paragraph > paragraph) return i;
            after = i;
        }
        return after;
    }

    private static String join(List<String> paragraphs) {
        StringBuilder text = new StringBuilder();
        for (String paragraph : paragraphs) {
            if (text.length() > 0) text.append("\n\n");
            text.append(paragraph);
        }
        return text.toString();
    }
}
