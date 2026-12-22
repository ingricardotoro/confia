package com.confia.invoicing.domain;

import java.util.regex.Pattern;

/** The shared rule for the free text of a fiscal document: stripped, not blank, bounded, with no control or format character. */
final class FiscalText {

    private static final Pattern FORBIDDEN = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Cs}]");

    private FiscalText() {
    }

    /** @throws InvalidFiscalDocumentException when the text is missing, blank, longer than {@code max} or holds a forbidden character */
    static String clean(String text, int max) {
        if (text == null) {
            throw new InvalidFiscalDocumentException();
        }
        String stripped = text.strip();
        if (stripped.isEmpty() || stripped.length() > max || FORBIDDEN.matcher(stripped).find()) {
            throw new InvalidFiscalDocumentException();
        }
        return stripped;
    }
}
