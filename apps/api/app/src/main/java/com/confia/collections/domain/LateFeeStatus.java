package com.confia.collections.domain;

/**
 * What the rule decides for one charge. Only {@link #FEE} carries a late fee. {@link #NOT_OVERDUE} and {@link #NO_BALANCE} are
 * not listed by a simulation: a charge not due before the cutoff, or with nothing pending, is not overdue debt. The precedence when
 * several hold is the order of the list below.
 */
public enum LateFeeStatus {
    NOT_OVERDUE("not_overdue"), NO_BALANCE("no_balance"), OTHER_CURRENCY("other_currency"), EXEMPT("exempt"),
    IN_GRACE("in_grace"), FEE("fee");

    private final String code;

    LateFeeStatus(String code) {
        this.code = code;
    }

    /** The lowercase text the API uses. */
    public String code() {
        return code;
    }
}
