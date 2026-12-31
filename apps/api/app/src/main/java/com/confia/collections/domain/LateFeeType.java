package com.confia.collections.domain;

/** How the late fee of one overdue charge is set: a fixed amount, or a percentage of what is pending on the charge. */
public enum LateFeeType {
    FIXED("fixed"), PERCENTAGE("percentage");

    private final String code;

    LateFeeType(String code) {
        this.code = code;
    }

    /** The lowercase text the database and the API use. */
    public String code() {
        return code;
    }

    public static LateFeeType parse(String code) {
        for (LateFeeType type : values()) {
            if (type.code.equals(code)) {
                return type;
            }
        }
        throw new InvalidDunningRuleValueException();
    }
}
