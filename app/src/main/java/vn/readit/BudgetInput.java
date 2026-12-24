package vn.readit;

import java.math.BigDecimal;
import java.text.DecimalFormatSymbols;
import java.util.regex.Pattern;

/** Input and stored-value checks for the translation budget. Only an explicit zero disables it. */
final class BudgetInput {
    private static final double MAX_USD = 1_000_000d;
    private static final Pattern DECIMAL = Pattern.compile("[0-9]{1,7}(?:[.,][0-9]{1,2})?");

    private BudgetInput() { }

    static double parse(String input) {
        String text = input == null ? "" : input.trim();
        if (!DECIMAL.matcher(text).matches()) throw new NumberFormatException("Invalid budget format");
        double value = Double.parseDouble(text.replace(',', '.'));
        if (!isValidNewValue(value)) throw new NumberFormatException("Budget out of range");
        return value;
    }

    static boolean isValidNewValue(double value) {
        return Double.isFinite(value) && value >= 0d && value <= MAX_USD;
    }

    static double readStored(String input) {
        if (input == null) return Double.NaN;
        try {
            // Preserve finite legacy values, including sub-cent budgets, until the user edits them.
            double value = Double.parseDouble(input);
            return Double.isFinite(value) && value >= 0d ? value : Double.NaN;
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    static String format(double value) {
        if (!Double.isFinite(value)) return "";
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
                .replace('.', DecimalFormatSymbols.getInstance(Strings.locale()).getDecimalSeparator());
    }
}
