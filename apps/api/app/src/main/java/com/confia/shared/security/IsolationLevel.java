package com.confia.shared.security;

/**
 * The two isolation levels {@link TransactionRunner} supports (ADR-0010): {@code READ_COMMITTED}
 * is the default for every use case; {@code SERIALIZABLE} is reserved for cash-session
 * closing. Fiscal-document issuance was named too by ADR-0010, but since the dated note of 2026-12-21 it runs at {@code
 * READ_COMMITTED} with row locks (payment, then CAI range): under {@code SERIALIZABLE} every waiter on the range lock fails with
 * {@code 40001} when the holder commits, so a burst exhausts the bounded retry.
 */
public enum IsolationLevel {
    READ_COMMITTED,
    SERIALIZABLE
}
