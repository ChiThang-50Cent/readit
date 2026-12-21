package vn.readit;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** Desktop regression for duplicate BPE merge validation. */
public final class TurboBpeTest {
    private static final int SYMBOLS = 375;
    private static final int MERGES = 119;

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        Map<String, Integer> symbols = new HashMap<>();
        symbols.put("a", 0);
        symbols.put("b", 1);
        symbols.put("c", 2);
        symbols.put("bc", 300);
        int[] ranks = new int[SYMBOLS * SYMBOLS];
        Arrays.fill(ranks, -1);
        int[] products = new int[MERGES];

        TurboBpe.registerMerge(symbols, ranks, products, 0, "a", "b");
        check(Integer.valueOf(256).equals(symbols.get("ab")), "first merge product id");
        check(products[0] == 256 && ranks[0 * SYMBOLS + 1] == 0, "merge tables updated");

        try {
            TurboBpe.registerMerge(symbols, ranks, products, 1, "a", "b");
            throw new AssertionError("duplicate pair must be rejected");
        } catch (IOException expected) {
            check(expected.getMessage().contains("Duplicate merge pair"), expected.getMessage());
        }

        TurboBpe.registerMerge(symbols, ranks, products, 1, "ab", "c");
        check(Integer.valueOf(257).equals(symbols.get("abc")), "second merge product id");

        try {
            TurboBpe.registerMerge(symbols, ranks, products, 2, "a", "bc");
            throw new AssertionError("duplicate product must be rejected");
        } catch (IOException expected) {
            check(expected.getMessage().contains("Duplicate merge product"), expected.getMessage());
        }

        try {
            TurboBpe.registerMerge(symbols, ranks, products, 2, "a", "missing");
            throw new AssertionError("unknown operand must be rejected");
        } catch (IOException expected) {
            check(expected.getMessage().contains("not a known"), expected.getMessage());
        }
        System.out.println("TurboBpeTest: ALL PASS");
    }
}
