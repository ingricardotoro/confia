package com.confia.payments.domain;

/** What a person authorized decided about a request to refund credit. */
public enum RefundDecisionKind {
    APPROVED, REJECTED;

    /** The derived status of a request that carries a decision of this kind and nothing after it. */
    public RefundStatus leadsTo() {
        return this == APPROVED ? RefundStatus.APPROVED : RefundStatus.REJECTED;
    }
}
