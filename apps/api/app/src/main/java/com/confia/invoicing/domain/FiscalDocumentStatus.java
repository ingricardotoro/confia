package com.confia.invoicing.domain;

/**
 * The life cycle of a fiscal document (docs/02-modelo-de-dominio.md, section 6.3). This cut only writes {@code ISSUED}; the
 * other two belong to the cuts of the voiding and of the credit note and are derived from new documents, never from an
 * edit of the issued one (INV-25).
 */
public enum FiscalDocumentStatus {
    ISSUED("issued"), VOIDED("voided"), CREDITED("credited");

    private final String code;

    FiscalDocumentStatus(String code) {
        this.code = code;
    }

    /** The lowercase text the database uses. */
    public String code() {
        return code;
    }
}
