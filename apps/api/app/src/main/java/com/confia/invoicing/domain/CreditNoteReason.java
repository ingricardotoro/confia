package com.confia.invoicing.domain;

/**
 * The catalog of reasons of a credit note (docs/cortes/invoicing-credit-notes.md, "Quién"). PENDING VALIDATION WITH THE
 * ACCOUNTANT (docs/04-cumplimiento-fiscal-sar.md, risk R02): the list is provisional, and so is the rule that {@code OTHER}
 * needs a text and the rest may carry one.
 */
public enum CreditNoteReason {
    AMOUNT_ERROR("amount_error"), CONCEPT_ERROR("concept_error"), LATER_SCHOLARSHIP_OR_DISCOUNT("later_scholarship_or_discount"),
    PAYMENT_REFUND("payment_refund"), OTHER("other");

    private final String code;

    CreditNoteReason(String code) {
        this.code = code;
    }

    /** The lowercase text the database and the API use. */
    public String code() {
        return code;
    }

    /** Whether the person must say in words which reason it is. */
    public boolean requiresText() {
        return this == OTHER;
    }

    /** @throws InvalidFiscalDocumentException when the text is not exactly one of the codes */
    public static CreditNoteReason parse(String code) {
        for (CreditNoteReason reason : values()) {
            if (reason.code.equals(code)) {
                return reason;
            }
        }
        throw new InvalidFiscalDocumentException();
    }
}
