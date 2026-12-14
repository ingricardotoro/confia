package com.confia.payments.domain;

/** What a person authorized decided about a request to transfer credit to a sibling. */
public enum TransferDecisionKind {
    APPROVED, REJECTED;

    /** The derived status of a request that carries a decision of this kind. */
    public TransferStatus leadsTo() {
        return this == APPROVED ? TransferStatus.APPROVED : TransferStatus.REJECTED;
    }
}
