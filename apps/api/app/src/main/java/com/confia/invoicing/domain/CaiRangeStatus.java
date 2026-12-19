package com.confia.invoicing.domain;

/**
 * The life cycle of a range (docs/04-cumplimiento-fiscal-sar.md, section 3). {@code EXHAUSTED} and {@code EXPIRED} are
 * written by the issuance cut; in this cut a range reaches {@code EXPIRED} only as a displayed status, derived from the
 * day (see {@link CaiRange#displayStatus}).
 */
public enum CaiRangeStatus {
    PENDING("pending"), ACTIVE("active"), EXHAUSTED("exhausted"), EXPIRED("expired"), SUSPENDED("suspended");

    private final String code;

    CaiRangeStatus(String code) {
        this.code = code;
    }

    /** The lowercase text the database and the API use. */
    public String code() {
        return code;
    }

    public static CaiRangeStatus parse(String code) {
        for (CaiRangeStatus status : values()) {
            if (status.code.equals(code)) {
                return status;
            }
        }
        throw new InvalidCaiRangeValueException();
    }
}
