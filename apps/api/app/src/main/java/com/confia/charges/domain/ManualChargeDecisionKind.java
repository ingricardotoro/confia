package com.confia.charges.domain;

/** What a decision on a request for a manual charge decided. */
public enum ManualChargeDecisionKind {
    APPROVED(ManualChargeStatus.APPROVED), REJECTED(ManualChargeStatus.REJECTED);

    private final ManualChargeStatus leadsTo;

    ManualChargeDecisionKind(ManualChargeStatus leadsTo) {
        this.leadsTo = leadsTo;
    }

    /** The status the request has once this decision exists. */
    public ManualChargeStatus leadsTo() {
        return leadsTo;
    }
}
