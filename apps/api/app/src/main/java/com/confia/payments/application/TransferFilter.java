package com.confia.payments.application;

import com.confia.payments.domain.InvalidPaymentsValueException;
import com.confia.payments.domain.TransferStatus;
import java.util.Set;
import java.util.UUID;

/**
 * What a list of the requests to transfer credit may be narrowed by, both optional: the derived status ({@code PENDING}, {@code
 * APPROVED}, {@code REJECTED} or {@code EXPIRED}, which depends on the clock and so is applied by the query with the instant of the
 * caller) and a student, as the one that gives the credit or the one that receives it.
 */
public record TransferFilter(String status, UUID studentId) {

    /** The fields a list of requests may be sorted by; a field outside the set is refused before it reaches a query. */
    public static final Set<String> SORT_FIELDS = Set.of("requestedAt", "amount");

    public TransferFilter {
        if (status != null) {
            statusOf(status);
        }
    }

    /** The status asked for, or {@code null} when the list is not narrowed by it. */
    public TransferStatus statusOrNull() {
        return status == null ? null : statusOf(status);
    }

    private static TransferStatus statusOf(String value) {
        try {
            return TransferStatus.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new InvalidPaymentsValueException();
        }
    }
}
