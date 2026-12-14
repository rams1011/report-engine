package com.tx.report;

/** Small checks on text that settings, definitions and the command line share. */
public final class Text {

    private Text() {
    }

    /** {@code null}, empty or only spaces. Control-M passes {@code --NAME=} for a variable without a value. */
    public static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }

    /** The text, or {@code null} if it is blank. */
    public static String blankToNull(String text) {
        return isBlank(text) ? null : text;
    }
}
