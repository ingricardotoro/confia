package com.confia.guardians.application.billing;

import com.confia.kernel.InstitutionId;
import java.util.Optional;
import java.util.UUID;

/**
 * Output port, read-only, through which other modules ask {@code guardians} for the name and the RTN of the person an invoice is
 * issued to (docs/cortes/invoicing-invoice-issuance.md). It runs inside the transaction of the caller, opens none and takes no lock. A
 * guardian of another institution is never found.
 */
public interface GuardianBillingDirectory {

    /** The guardian, or empty when it does not exist in the institution. */
    Optional<BillingIdentity> findGuardian(InstitutionId institutionId, UUID guardianId);

    /**
     * The guardian that is the billing recipient of the student through a current link ({@code valid_to} null), or empty when the
     * student has none.
     */
    Optional<BillingIdentity> findBillingRecipient(InstitutionId institutionId, UUID studentId);

    /**
     * The name and, when registered, the RTN in clear text (digits only). The RTN is a fiscal datum: it is never logged, so {@code
     * toString} shows neither it nor the name.
     */
    record BillingIdentity(UUID guardianId, String fullName, String rtn) {

        @Override
        public String toString() {
            return "BillingIdentity[guardianId=" + guardianId + "]";
        }
    }
}
