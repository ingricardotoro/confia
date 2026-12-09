package com.confia.payments.application;

import com.confia.payments.domain.InvalidPaymentsValueException;
import com.confia.payments.domain.ReversalStatus;
import java.util.Set;
import java.util.UUID;

/**
 * What a list of the requests for the reversal of a payment may be narrowed by, all optional: the derived status ({@code PENDING},
 * {@code APPROVED}, {@code REJECTED} or {@code EXPIRED}, which depends on the clock and so is applied by the query with the instant
 * of the caller) and the student. {@code registeredBy} is never sent by a client: the use case sets it for a reader limited to the
 * payments it registered.
 */
public record ReversalFilter(String status, UUID studentId, UUID registeredBy) {

    /** The fields a list of requests may be sorted by; a field outside the set is refused before it reaches a query. */
    public static final Set<String> SORT_FIELDS = Set.of("requestedAt", "amount");

    public ReversalFilter {
        if (status != null) {
            statusOf(status);
        }
    }

    public static ReversalFilter none() {
        return new ReversalFilter(null, null, null);
    }

    /** The status asked for, or {@code null} when the list is not narrowed by it. */
    public ReversalStatus statusOrNull() {
        return status == null ? null : statusOf(status);
    }

    ReversalFilter onlyRegisteredBy(UUID cashier) {
        return new ReversalFilter(status, studentId, cashier);
    }

    private static ReversalStatus statusOf(String value) {
        try {
            return ReversalStatus.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new InvalidPaymentsValueException();
        }
    }
}
