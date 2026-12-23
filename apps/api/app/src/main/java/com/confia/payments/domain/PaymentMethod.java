package com.confia.payments.domain;

import java.util.Arrays;
import java.util.Optional;

/**
 * How the money arrived. Cash is collected in the open session of the cashier and is born confirmed; a bank transfer is declared
 * by the cashier and confirmed later by a person authorized (docs/cortes/payments-register.md). {@link #CREDIT_NOTE} is not money
 * that arrived: it is the credit a credit note leaves for the student (docs/cortes/invoicing-credit-notes.md), written only by that
 * use case through {@code CreditNoteCredits}; it can be applied, transferred and refunded like any credit, and it is never
 * registered, reversed, invoiced or counted in a cash session.
 */
public enum PaymentMethod {
    CASH(PostingPurpose.CASH), BANK_TRANSFER(PostingPurpose.BANK), CREDIT_NOTE(null);

    private final PostingPurpose purpose;

    PaymentMethod(PostingPurpose purpose) {
        this.purpose = purpose;
    }

    /**
     * The account of the chart that is debited when a payment of this method is posted.
     *
     * @throws IllegalStateException for {@link #CREDIT_NOTE}, which is posted by the credit note and debits no cash or bank account
     */
    public PostingPurpose purpose() {
        if (purpose == null) {
            throw new IllegalStateException("a credit note credit is posted by its credit note, with no cash or bank account");
        }
        return purpose;
    }

    public boolean requiresCashSession() {
        return this == CASH;
    }

    /** Whether a person may register a payment, or ask a refund delivered, with this method: cash and bank transfer only. */
    public boolean registrable() {
        return this != CREDIT_NOTE;
    }

    /** Every method that exists, including the credit of a credit note; a reader of stored rows uses this one. */
    public static Optional<PaymentMethod> ofName(String name) {
        return Arrays.stream(values()).filter(method -> method.name().equals(name)).findFirst();
    }

    /** The method a person may choose to register a payment or to deliver a refund: {@link #CREDIT_NOTE} is never one of them. */
    public static Optional<PaymentMethod> registrableOfName(String name) {
        return ofName(name).filter(PaymentMethod::registrable);
    }
}
