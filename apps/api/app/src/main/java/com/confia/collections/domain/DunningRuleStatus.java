package com.confia.collections.domain;

/**
 * The life cycle of a late-fee rule (docs/cortes/collections-dunning-rules.md): registered {@code PENDING}; a person other than the
 * registrant makes it {@code ACTIVE}; the day another rule takes over it is {@code CLOSED}; a pending one that is not wanted is
 * {@code DISCARDED}. Nothing moves back and nothing is deleted.
 */
public enum DunningRuleStatus {
    PENDING("pending"), ACTIVE("active"), CLOSED("closed"), DISCARDED("discarded");

    private final String code;

    DunningRuleStatus(String code) {
        this.code = code;
    }

    /** The lowercase text the database and the API use. */
    public String code() {
        return code;
    }

    public static DunningRuleStatus parse(String code) {
        for (DunningRuleStatus status : values()) {
            if (status.code.equals(code)) {
                return status;
            }
        }
        throw new InvalidDunningRuleValueException();
    }
}
