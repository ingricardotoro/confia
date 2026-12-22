package com.confia.organization.application.directory;

import com.confia.kernel.InstitutionId;
import java.util.Optional;

/**
 * Output port, read-only, through which other modules ask {@code organization} who an institution is for a fiscal document: its
 * legal name, its RTN and its address (docs/cortes/invoicing-invoice-issuance.md). It runs inside the transaction of the caller,
 * opens none and takes no lock. An institution other than the one of the session is never found.
 */
public interface InstitutionIdentityDirectory {

    /** The institution, or empty when it does not exist. */
    Optional<InstitutionIdentity> find(InstitutionId institutionId);

    /** The fiscal identity of an institution: the RTN is digits only, as the table keeps it (technical guard, not a fiscal rule). */
    record InstitutionIdentity(String legalName, String rtn, String address) {
    }
}
