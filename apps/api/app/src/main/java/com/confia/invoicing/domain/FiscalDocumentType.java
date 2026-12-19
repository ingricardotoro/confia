package com.confia.invoicing.domain;

/**
 * The type of fiscal document a range authorizes (docs/04-cumplimiento-fiscal-sar.md, section 6). The numeric SAR code of
 * each type is PENDING VALIDATION WITH THE ACCOUNTANT and is not modeled here.
 */
public enum FiscalDocumentType {
    INVOICE("invoice"), CREDIT_NOTE("credit_note"), DEBIT_NOTE("debit_note"), RECEIPT("receipt");

    private final String code;

    FiscalDocumentType(String code) {
        this.code = code;
    }

    /** The lowercase text the database and the API use. */
    public String code() {
        return code;
    }

    /** @throws InvalidCaiRangeValueException when the text is not exactly one of the codes */
    public static FiscalDocumentType parse(String code) {
        for (FiscalDocumentType type : values()) {
            if (type.code.equals(code)) {
                return type;
            }
        }
        throw new InvalidCaiRangeValueException();
    }
}
