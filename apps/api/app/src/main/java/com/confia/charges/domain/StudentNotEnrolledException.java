package com.confia.charges.domain;

import com.confia.kernel.DomainException;

/**
 * A manual charge is requested for a student without an enrollment in the institution. Published to clients as the Problem Details code {@code student-not-enrolled}.
 */
public final class StudentNotEnrolledException extends DomainException {

    public static final String CODE = "student-not-enrolled";

    public StudentNotEnrolledException() {
        super(CODE, "the student has no enrollment in the institution");
    }
}
