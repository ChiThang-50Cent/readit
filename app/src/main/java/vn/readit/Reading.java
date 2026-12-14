package vn.readit;

import java.util.ArrayList;
import java.util.List;

/** Builds the text shown in the reader for one passage in each bilingual mode. */
final class Reading {
    static final String ORIGINAL = "original";
    static final String VIETNAMESE = "vietnamese";
    static final String BILINGUAL = "bilingual";

    static final class View {
        String text = "";
        /** Sentences used for narration and highlighting, with offsets into text. */
        List<Passages.Sentence> sentences = new ArrayList<>();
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
            view.text = original;
            view.sentences = Passages.sentences(Passages.paragraphs(original));
            return view;
        }
        List<String> sourceParagraphs = Passages.paragraphs(original);
        List<String> targetParagraphs = Passages.paragraphs(translation);
        if (chosen.equals(VIETNAMESE)) {
            view.text = join(targetParagraphs);
            view.sentences = Passages.sentences(targetParagraphs);
            return view;
        }
        StringBuilder text = new StringBuilder();
        List<Integer> targetOffsets = new ArrayList<>();
        int count = Math.max(sourceParagraphs.size(), targetParagraphs.size());
        for (int i = 0; i < count; i++) {
            if (text.length() > 0) text.append("\n\n");
            if (i < sourceParagraphs.size()) text.append(sourceParagraphs.get(i));
            if (i < targetParagraphs.size()) {
                if (i < sourceParagraphs.size()) text.append("\n\n");
                targetOffsets.add(text.length());
                text.append(targetParagraphs.get(i));
            }
        }
        view.text = text.toString();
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

    private static String join(List<String> paragraphs) {
        StringBuilder text = new StringBuilder();
        for (String paragraph : paragraphs) {
            if (text.length() > 0) text.append("\n\n");
            text.append(paragraph);
        }
        return text.toString();
    }
}
