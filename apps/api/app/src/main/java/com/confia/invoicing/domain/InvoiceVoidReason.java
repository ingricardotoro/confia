package com.confia.invoicing.domain;

/**
 * The catalog of reasons to void an invoice (docs/cortes/invoicing-invoice-voids.md, "Motivo"). PENDING VALIDATION WITH THE
 * ACCOUNTANT (docs/04-cumplimiento-fiscal-sar.md, risk R02): the list is provisional. Every reason carries a text of its own.
 */
public enum InvoiceVoidReason {
    RECEIVER_DATA_ERROR("receiver_data_error"), PAYMENT_REGISTERED_IN_ERROR("payment_registered_in_error"),
    ISSUED_IN_ERROR("issued_in_error"), OTHER("other");

    private final String code;

    InvoiceVoidReason(String code) {
        this.code = code;
    }

    /** The lowercase text the database, the API and the audit trail use. */
    public String code() {
        return code;
    }

    /** @throws InvoiceVoidReasonInvalidException when the text is not exactly one of the codes */
    public static InvoiceVoidReason parse(String code) {
        for (InvoiceVoidReason reason : values()) {
            if (reason.code.equals(code)) {
                return reason;
            }
        }
        throw new InvoiceVoidReasonInvalidException();
    }
}
