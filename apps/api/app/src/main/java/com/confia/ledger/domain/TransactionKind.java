package com.confia.ledger.domain;

/** The closed set of transaction kinds (confia-ledger-invariants, section 3). */
public enum TransactionKind {
    CHARGE, DISCOUNT, PAYMENT, LATE_FEE, CREDIT_NOTE, REVERSAL, ADJUSTMENT, WRITE_OFF,
    /** The credit balance of a student that pays the debt of a sibling (docs/cortes/payments-credit-transfer.md). */
    CREDIT_TRANSFER,
    /** The credit balance of a student given back in cash or by transfer (docs/cortes/payments-credit-refund.md). */
    REFUND
}
