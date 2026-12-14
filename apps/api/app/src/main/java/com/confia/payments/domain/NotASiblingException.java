package com.confia.payments.domain;

import com.confia.kernel.DomainException;

/**
 * The student that would receive the transfer is the same student or does not share a guardian with a current link with the source.
 * Published to clients as the Problem Details code {@code not-a-sibling}.
 */
public final class NotASiblingException extends DomainException {

    public static final String CODE = "not-a-sibling";

    public NotASiblingException() {
        super(CODE, "the students are not siblings: they share no guardian with a current link");
    }
}
