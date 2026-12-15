package com.confia.payments.domain;

import com.confia.kernel.DomainException;

/**
 * The guardian that would receive the refund has no current link with the student. Published to clients as the Problem Details code
 * {@code not-a-guardian-of-student}.
 */
public final class NotAGuardianOfStudentException extends DomainException {

    public static final String CODE = "not-a-guardian-of-student";

    public NotAGuardianOfStudentException() {
        super(CODE, "the guardian has no current link with the student");
    }
}
