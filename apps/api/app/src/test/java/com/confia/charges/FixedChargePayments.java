package com.confia.charges;

import com.confia.charges.application.api.ChargePayments;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Test-only {@link ChargePayments}: what the tests say was allocated to each charge, so a payment can land at a chosen moment. */
public final class FixedChargePayments implements ChargePayments {

    private final Map<UUID, Money> allocated = new ConcurrentHashMap<>();

    /** From now on, this much has been allocated to the charge. */
    public void allocate(UUID chargeId, Money amount) {
        allocated.put(chargeId, amount);
    }

    @Override
    public Map<UUID, Money> allocatedByCharge(InstitutionId institutionId, Collection<UUID> chargeIds) {
        Map<UUID, Money> found = new HashMap<>();
        chargeIds.forEach(id -> {
            if (allocated.containsKey(id)) {
                found.put(id, allocated.get(id));
            }
        });
        return found;
    }

    @Override
    public boolean hasAllocations(InstitutionId institutionId, UUID chargeId) {
        return allocated.containsKey(chargeId);
    }
}
