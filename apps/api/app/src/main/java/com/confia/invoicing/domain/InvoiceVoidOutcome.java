package com.confia.invoicing.domain;

/** What a decision decides about a void request. The codes are the ones the database stores. */
public enum InvoiceVoidOutcome {
    APPROVED("APPROVED"), REJECTED("REJECTED");

    private final String code;

    InvoiceVoidOutcome(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    /** @throws IllegalArgumentException when the text is not exactly one of the codes (a stored value, never user input) */
    public static InvoiceVoidOutcome parse(String code) {
        for (InvoiceVoidOutcome outcome : values()) {
            if (outcome.code.equals(code)) {
                return outcome;
            }
        }
        throw new IllegalArgumentException("unknown void outcome");
    }
}
