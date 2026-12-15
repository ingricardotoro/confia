package com.confia.payments.application;

import com.confia.payments.domain.InvalidPaymentsValueException;
import com.confia.payments.domain.RefundStatus;
import java.util.Set;
import java.util.UUID;

/**
 * What a list of the requests to refund credit may be narrowed by, both optional: the derived status ({@code PENDING}, {@code
 * APPROVED}, {@code REJECTED}, {@code EXPIRED}, {@code CANCELLED} or {@code DELIVERED}, which depends on the clock and so is
 * applied by the query with the instant of the caller) and a student.
 */
public record RefundFilter(String status, UUID studentId) {

    /** The fields a list of requests may be sorted by; a field outside the set is refused before it reaches a query. */
    public static final Set<String> SORT_FIELDS = Set.of("requestedAt", "amount");

    public RefundFilter {
        if (status != null) {
            statusOf(status);
        }
    }

    /** The status asked for, or {@code null} when the list is not narrowed by it. */
    public RefundStatus statusOrNull() {
        return status == null ? null : statusOf(status);
    }

    private static RefundStatus statusOf(String value) {
        try {
            return RefundStatus.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new InvalidPaymentsValueException();
        }
    }
}
