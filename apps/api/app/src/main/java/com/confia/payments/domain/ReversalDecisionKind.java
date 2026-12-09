package com.confia.payments.domain;

/** What a person authorized decided about a request for the reversal of a payment. */
public enum ReversalDecisionKind {
    APPROVED, REJECTED;

    /** The derived status of a request that carries a decision of this kind. */
    public ReversalStatus leadsTo() {
        return this == APPROVED ? ReversalStatus.APPROVED : ReversalStatus.REJECTED;
    }
}
