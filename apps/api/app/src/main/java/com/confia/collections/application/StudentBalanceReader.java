package com.confia.collections.application;

import com.confia.collections.domain.ChargeBalance;
import com.confia.kernel.InstitutionId;
import java.util.List;
import java.util.UUID;

/**
 * Output port, read-only, of what the active charges of a student stand at: total, paid and adjusted, per charge, in the currency of
 * each. It is the public API of {@code payments} seen from here; it never writes and runs inside the transaction of the caller.
 */
public interface StudentBalanceReader {

    /** Every active (not voided) charge of the student, in every currency, in no particular order. */
    List<ChargeBalance> chargesOf(InstitutionId institutionId, UUID studentId);
}
