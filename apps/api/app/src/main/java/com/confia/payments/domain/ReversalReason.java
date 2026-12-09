package com.confia.payments.domain;

/**
 * Why a confirmed payment is reversed, or why the request was rejected: free text of 20 to 500 characters. It may name a person, so
 * it lives only in the request and decision records; the ledger keeps a fixed sentence, the audit trail keeps its SHA-256 and its
 * length, and it never reaches a log through {@code toString}.
 */
public record ReversalReason(String text) {

    public static final int MIN_LENGTH = 20;
    public static final int MAX_LENGTH = 500;

    public static ReversalReason of(String value) {
        return new ReversalReason(FreeText.of(value, MIN_LENGTH, MAX_LENGTH));
    }

    public int length() {
        return text.codePointCount(0, text.length());
    }

    @Override
    public String toString() {
        return "ReversalReason[length=" + length() + "]";
    }
}
