package com.confia.invoicing.domain;

import java.util.regex.Pattern;

/**
 * The receiver of a document: the name and, when registered, the RTN. Without an RTN the receiver has no fiscal
 * identification. PENDING VALIDATION WITH THE ACCOUNTANT: whether that suffices ("consumidor final"), from which amount the
 * RTN is mandatory (docs/04, section 9) and the RTN format (here digits only, one to twenty, as the issuer's).
 *
 * @param rtn the plain RTN or {@code null}; the database stores it encrypted by column
 */
public record DocumentReceiver(String name, String rtn) {

    public static final int MAX_NAME = 200;
    private static final Pattern RTN = Pattern.compile("[0-9]{1,20}");

    public DocumentReceiver {
        name = FiscalText.clean(name, MAX_NAME);
        if (rtn != null && !RTN.matcher(rtn).matches()) {
            throw new InvalidFiscalDocumentException();
        }
    }

    /** Neither the name nor the RTN: the receiver is a person and the RTN a fiscal datum, and neither reaches a log. */
    @Override
    public String toString() {
        return "DocumentReceiver[rtn=" + (rtn == null ? "absent" : "present") + "]";
    }
}
