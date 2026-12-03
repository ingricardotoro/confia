package com.confia.charges.domain;

/**
 * The state of a request for a manual charge. It is never stored: it is derived from the decision, when there is one, and from the
 * clock, because a pending request is {@code EXPIRED} once more than 72 hours have passed since it was requested.
 */
public enum ManualChargeStatus {
    PENDING, APPROVED, REJECTED, EXPIRED
}
