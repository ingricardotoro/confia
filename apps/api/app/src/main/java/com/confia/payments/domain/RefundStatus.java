package com.confia.payments.domain;

/**
 * The state of a request to refund credit. It is never stored: it is derived from the records of the request (decision,
 * cancellation, delivery) and from the clock, because a pending request is {@code EXPIRED} once more than 72 hours have passed since
 * it was requested. An approved refund is {@code APPROVED} until it is delivered or cancelled, however long that takes.
 */
public enum RefundStatus {
    PENDING, APPROVED, REJECTED, EXPIRED, CANCELLED, DELIVERED
}
