package vn.readit;

/**
 * Focused desktop regression for bilingual sentence offsets, source-to-translation mapping and
 * the pure geometry used by the reader's auto-follow. No Android runtime or devices are used.
 */
public final class ReadingFollowTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void checkEquals(Object expected, Object actual, String label) {
        if (expected == null ? actual != null : !expected.equals(actual))
            throw new AssertionError(label + ": expected [" + expected + "] got [" + actual + "]");
    }

    private static void checkSentenceOffsets(Reading.View view, String label) {
        check(view != null, label + ": view must exist");
        for (int i = 0; i < view.sentences.size(); i++) {
            Passages.Sentence sentence = view.sentences.get(i);
            check(sentence.start >= 0 && sentence.end >= sentence.start
                    && sentence.end <= view.text.length(), label + ": sentence " + i + " out of bounds");
            checkEquals(sentence.text, view.text.substring(sentence.start, sentence.end),
                    label + ": sentence " + i + " offset mismatch");
        }
    }

    private static void testBilingualOffsets() {
        String original = "The lantern flickered once. It steadied.\n\n"
                + "A second paragraph asks, \"Who is there?\" Quiet.";
        String translation = "Ngọn đèn chao một lần. Rồi lại yên.\n\n"
                + "Đoạn thứ hai hỏi, \"Ai đó?\" Im lặng.";
        Reading.View view = Reading.build(original, translation, Reading.BILINGUAL);
        check(view.translated, "bilingual view is translated");
        checkEquals(4, view.sentences.size(), "translated sentence count");
        checkSentenceOffsets(view, "bilingual");
        checkEquals("Ngọn đèn chao một lần.", view.sentences.get(0).text, "first translated sentence");
        checkEquals("Rồi lại yên.", view.sentences.get(1).text, "second translated sentence");
        checkEquals(0, view.sentences.get(0).paragraph, "first translated paragraph");
        checkEquals(0, view.sentences.get(1).paragraph, "first translated paragraph second sentence");
        checkEquals("Đoạn thứ hai hỏi, \"Ai đó?\"", view.sentences.get(2).text,
                "quoted question stays one translated sentence");
        checkEquals(1, view.sentences.get(2).paragraph, "second translated paragraph");
        checkEquals(1, view.sentences.get(3).paragraph, "second translated paragraph tail");
        // Every translated sentence must map to itself through offset lookup.
        for (int i = 0; i < view.sentences.size(); i++) {
            Passages.Sentence sentence = view.sentences.get(i);
            checkEquals(i, Reading.sentenceIndexAt(view, sentence.start), "start maps to sentence " + i);
            int endExpected = i + 1 < view.sentences.size()
                    && view.sentences.get(i + 1).start == sentence.end ? i + 1 : i;
            checkEquals(endExpected, Reading.sentenceIndexAt(view, sentence.end),
                    "exclusive end maps to sentence " + endExpected);
            checkEquals(i, Reading.sentenceIndexAt(view, (sentence.start + sentence.end) / 2),
                    "middle maps to sentence " + i);
        }
        // The source paragraphs resolve to the first sentence of the aligned translation paragraph,
        // never to an invented English-to-Vietnamese pairing.
        for (Reading.Block block : view.blocks) {
            if (block.translation) continue;
            int sourceParagraph = 0;
            for (Reading.Block earlier : view.blocks) {
                if (earlier == block) break;
                if (!earlier.translation) sourceParagraph++;
            }
            int mapped = Reading.sentenceIndexAt(view, block.start + 1);
            int expected = -1;
            for (int i = 0; i < view.sentences.size(); i++) {
                if (view.sentences.get(i).paragraph == sourceParagraph) { expected = i; break; }
            }
            check(expected >= 0, "source paragraph has an aligned translation");
            checkEquals(expected, mapped, "source paragraph " + sourceParagraph + " maps to first translation");
        }
        // Source paragraph whose translation is missing falls to the nearest following/last one.
        Reading.View fewer = Reading.build("One.\n\nTwo.\n\nThree.",
                "A0a. A0b.\n\nA1a. A1b.", Reading.BILINGUAL);
        checkSentenceOffsets(fewer, "bilingual fewer target paragraphs");
        checkEquals(4, fewer.sentences.size(), "fewer target sentence count");
        Reading.Block thirdSource = null;
        for (Reading.Block block : fewer.blocks) {
            if (!block.translation && fewer.text.startsWith("Three.", block.start)) thirdSource = block;
        }
        check(thirdSource != null, "third source block exists");
        // Boundary offset at the third source block must not be captured by the previous source block.
        checkEquals(3, Reading.sentenceIndexAt(fewer, thirdSource.start),
                "unaligned trailing source paragraph maps to last translated sentence");
        // Translate at the exact start of a source block maps to its aligned paragraph.
        Reading.Block secondSource = null;
        for (Reading.Block block : fewer.blocks) {
            if (!block.translation && fewer.text.startsWith("Two.", block.start)) secondSource = block;
        }
        check(secondSource != null, "second source block exists");
        checkEquals(2, Reading.sentenceIndexAt(fewer, secondSource.start),
                "aligned second source paragraph maps to its first translation sentence");
    }

    private static void testSentenceBoundaries() {
        String[][] cases = {
                {"Anh ấy... đi rồi. Thật sao?!", "Anh ấy... đi rồi.|Thật sao?!"},
                {"Ừm... Tôi nghĩ là...", "Ừm...|Tôi nghĩ là..."},
                {"“Thật sao?” cô hỏi. Rimuru gật đầu.", "“Thật sao?” cô hỏi.|Rimuru gật đầu."},
                {"Giá 3.5 triệu, v.v. Hết.", "Giá 3.5 triệu, v.v.|Hết."},
                {"Mr. Smith ở TP. Hồ Chí Minh. Xong.", "Mr. Smith ở TP. Hồ Chí Minh.|Xong."},
                {"Cái gì!? \"Không!\" Đi.", "Cái gì!?|\"Không!\"|Đi."},
                {"Hả… thật à? Ừ… Đi thôi.", "Hả… thật à?|Ừ…|Đi thôi."},
                {"Không có dấu câu", "Không có dấu câu"},
        };
        for (String[] c : cases) {
            Reading.View view = Reading.build("x", c[0], Reading.VIETNAMESE);
            checkSentenceOffsets(view, c[0]);
            StringBuilder joined = new StringBuilder();
            for (Passages.Sentence s : view.sentences) {
                if (joined.length() > 0) joined.append('|');
                joined.append(s.text);
            }
            checkEquals(c[1], joined.toString(), "boundaries of " + c[0]);
        }
    }

    private static void testOtherModesAndFallbacks() {
        String original = "First. Second.";
        String translation = "Một. Hai.";
        Reading.View originalView = Reading.build(original, translation, Reading.ORIGINAL);
        check(!originalView.translated, "original mode is not translated");
        checkEquals(original, originalView.text, "original text unchanged");
        checkSentenceOffsets(originalView, "original");
        checkEquals(0, originalView.sentences.get(0).paragraph, "original sentence paragraph");

        Reading.View vietnamese = Reading.build(original, translation, Reading.VIETNAMESE);
        check(vietnamese.translated, "vietnamese mode is translated");
        checkEquals(translation, vietnamese.text, "vietnamese text only");
        checkSentenceOffsets(vietnamese, "vietnamese");
        checkEquals(2, vietnamese.sentences.size(), "vietnamese sentence count");

        Reading.View fallback = Reading.build(original, "   ", Reading.BILINGUAL);
        check(!fallback.translated, "blank translation falls back to original");
        check(Reading.originalFallback(fallback, Reading.BILINGUAL, true),
                "missing translation is flagged as original fallback");
        check(!Reading.originalFallback(originalView, Reading.ORIGINAL, true),
                "original mode is never a fallback");
        checkEquals(-1, Reading.sentenceIndexAt(null, 0), "null view has no sentence");
    }

    private static void testCjkSentenceBoundary() {
        Reading.View view = Reading.build("你好。再见。", null, Reading.ORIGINAL);
        checkEquals(2, view.sentences.size(), "CJK sentence count");
        checkEquals("你好。", view.sentences.get(0).text, "first CJK sentence");
        checkEquals("再见。", view.sentences.get(1).text, "second CJK sentence");
        checkEquals(0, Reading.sentenceIndexAt(view, 0), "first CJK sentence start");
        checkEquals(0, Reading.sentenceIndexAt(view, 2), "first CJK terminator belongs to first");
        checkEquals(1, Reading.sentenceIndexAt(view, 3), "offset 3 is start of second CJK sentence");
        checkEquals(1, Reading.sentenceIndexAt(view, 5), "second CJK terminator belongs to second");
        checkEquals(1, Reading.sentenceIndexAt(view, 6), "end offset maps to last sentence");
        checkEquals(1, Reading.sentenceIndexAt(view, 99), "past end maps to nearest last sentence");

        Reading.View spaced = Reading.build("你好。 再见。", null, Reading.ORIGINAL);
        checkEquals(0, Reading.sentenceIndexAt(spaced, 3), "boundary in trimmed gap maps to nearest first");
        checkEquals(1, Reading.sentenceIndexAt(spaced, 4), "second sentence start after space");
    }

    private static void testFollowGeometry() {
        int top = 100, bottom = 900, lead = 200;
        // Already fully visible: must not move.
        checkEquals(0, Reading.followDelta(300, 360, top, bottom, lead),
                "already visible single line does not move");
        checkEquals(0, Reading.followDelta(300, 520, top, bottom, lead),
                "already visible multi-line does not move");

        // Multi-line sentence partly below the band: scroll until the last line is fully inside.
        int sentenceTop = 820, sentenceBottom = 960;
        int delta = Reading.followDelta(sentenceTop, sentenceBottom, top, bottom, lead);
        check(delta > 0, "sentence below band scrolls forward");
        int newTop = sentenceTop - delta;
        checkEquals(Reading.followTargetTop(sentenceTop, sentenceBottom, top, bottom, lead), newTop,
                "follow delta lands on target top");
        check(newTop >= top && newTop + (sentenceBottom - sentenceTop) <= bottom,
                "whole multi-line sentence fits in visible band");

        // Sentence above the band scrolls backward (negative delta).
        delta = Reading.followDelta(20, 80, top, bottom, lead);
        check(delta < 0, "sentence above band scrolls backward");
        checkEquals(lead + top, 20 - delta, "above-band sentence returns to lead position");

        // Sentence whose bottom is just outside the band still moves so no line sits under controls.
        delta = Reading.followDelta(760, 930, top, bottom, lead);
        check(delta > 0, "partially cut multi-line sentence moves into the band");
        check(760 - delta + 170 <= bottom, "bottom line is no longer under the lower control area");

        // Taller-than-band sentence anchors its beginning at the top of the band.
        checkEquals(top, Reading.followTargetTop(500, 1600, top, bottom, lead),
                "tall sentence starts at band top");
        delta = Reading.followDelta(430, 1500, top, bottom, lead);
        check(delta > 0, "tall sentence beginning above band scrolls into view");
        checkEquals(top, 430 - delta, "tall sentence start is at band top");

        // Leading offset is clamped so a fitting sentence never crosses the bottom edge.
        int clamped = Reading.followTargetTop(20, 120, top, bottom, 5000);
        check(clamped + 100 <= bottom, "lead clamps to keep sentence inside the band");
        check(clamped == top + (bottom - top - 100), "lead uses all remaining room but no more");

        // Invalid band or zero-height measurement never moves the list.
        checkEquals(0, Reading.followDelta(300, 360, 900, 900, lead), "empty band does not move");
        checkEquals(0, Reading.followDelta(300, 360, 900, 800, lead), "inverted band does not move");

        // Offscreen bilingual placement: translated sentence sits 500px below the passage top.
        int boundsTop = 500, boundsBottom = 560;
        int target = Reading.followTargetTop(boundsTop, boundsBottom, top, bottom, lead);
        int desiredChildTop = target - boundsTop;
        checkEquals(top + lead, desiredChildTop + boundsTop,
                "offscreen passage puts translated sentence at the follow band position");
        check(desiredChildTop < top, "passage top may sit above the viewport while following translation");
    }

    public static void main(String[] args) {
        testBilingualOffsets();
        testSentenceBoundaries();
        testOtherModesAndFallbacks();
        testCjkSentenceBoundary();
        testFollowGeometry();
        System.out.println("ReadingFollowTest: ALL PASS");
    }
}
