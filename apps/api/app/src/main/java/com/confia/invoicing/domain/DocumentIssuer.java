package com.confia.invoicing.domain;

import java.util.regex.Pattern;

/**
 * The issuer of a document as it was when it was issued: the institution's name, RTN and address, copied into the document so
 * that a later change of the institution never rewrites it. PENDING VALIDATION WITH THE ACCOUNTANT: the RTN format (the
 * digits-only, one to twenty digits rule is the one of {@code organization_institution}, docs/04 section 1).
 */
public record DocumentIssuer(String name, String rtn, String address) {

    public static final int MAX_NAME = 200;
    public static final int MAX_ADDRESS = 500;
    private static final Pattern RTN = Pattern.compile("[0-9]{1,20}");

    public DocumentIssuer {
        name = FiscalText.clean(name, MAX_NAME);
        address = FiscalText.clean(address, MAX_ADDRESS);
        if (rtn == null || !RTN.matcher(rtn).matches()) {
            throw new InvalidFiscalDocumentException();
        }
    }
}
