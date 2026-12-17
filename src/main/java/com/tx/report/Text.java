package com.tx.report;

/** Small checks on text that settings, definitions and the command line share. */
public final class Text {

    private Text() {
    }

    /**
     * Tells whether text is missing. Control-M passes {@code --NAME=} for a variable without a value.
     *
     * @param text the text; may be {@code null}
     * @return {@code true} for {@code null}, empty text or only spaces
     */
    public static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }

    /**
     * Turns blank text into {@code null}.
     *
     * @param text the text; may be {@code null}
     * @return the text, or {@code null} when it is blank
     */
    public static String blankToNull(String text) {
        return isBlank(text) ? null : text;
    }
}
