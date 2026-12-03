package com.confia.charges.application;

import com.confia.charges.domain.InvalidChargesValueException;
import com.confia.charges.domain.ManualChargeStatus;
import java.util.Set;
import java.util.UUID;

/**
 * What a list of the requests for a manual charge may be narrowed by, all optional: the derived status ({@code PENDING}, {@code
 * APPROVED}, {@code REJECTED} or {@code EXPIRED}, which depends on the clock and so is applied by the query with the instant of the
 * caller) and the student. The status travels as text so that the web layer never names a type of the domain; a value outside the set
 * is refused here.
 */
public record ManualChargeFilter(String status, UUID studentId) {

    /** The fields a list of requests may be sorted by; a field outside the set is refused before it reaches a query. */
    public static final Set<String> SORT_FIELDS = Set.of("requestedAt", "dueOn", "total");

    public ManualChargeFilter {
        if (status != null) {
            statusOf(status);
        }
    }

    public static ManualChargeFilter none() {
        return new ManualChargeFilter(null, null);
    }

    /** The status asked for, or {@code null} when the list is not narrowed by it. */
    public ManualChargeStatus statusOrNull() {
        return status == null ? null : statusOf(status);
    }

    private static ManualChargeStatus statusOf(String value) {
        try {
            return ManualChargeStatus.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new InvalidChargesValueException();
        }
    }
}
