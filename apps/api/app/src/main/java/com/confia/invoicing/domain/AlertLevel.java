package com.confia.invoicing.domain;

/** How urgent a range is (docs/04-cumplimiento-fiscal-sar.md, section 5). The order is the order of urgency. */
public enum AlertLevel {
    NONE("none"), INFORMATIVE("informative"), WARNING("warning"), CRITICAL("critical");

    private final String code;

    AlertLevel(String code) {
        this.code = code;
    }

    /** The lowercase text of the API. */
    public String code() {
        return code;
    }

    /** The more urgent of the two. */
    public AlertLevel max(AlertLevel other) {
        return other.ordinal() > ordinal() ? other : this;
    }
}
