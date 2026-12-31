package com.confia.scholarships.application.api;

import com.confia.kernel.InstitutionId;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Output port, read-only, through which {@code collections} asks {@code scholarships} about the scholarships a late-fee rule can
 * exempt (docs/cortes/collections-dunning-rules.md, S4). It answers with plain types, identifiers and codes only: no type of the
 * {@code scholarships} domain crosses the boundary, and no datum of a student beyond the fact that they hold a scholarship. Scoped to
 * the institution given; it never writes and opens no transaction, so it runs inside the transaction of the caller.
 */
public interface ScholarshipExemptions {

    /** The codes of the scholarships of the institution among {@code scholarshipIds}, by identifier; an unknown one is absent. */
    Map<UUID, String> codesOf(InstitutionId institution, Collection<UUID> scholarshipIds);

    /**
     * The scholarships among {@code scholarshipIds} that the student holds on {@code on}, by identifier with its code: an approved
     * award (a pending, rejected or revoked one never counts) whose validity includes the day, of a scholarship that is active.
     */
    Map<UUID, String> heldBy(InstitutionId institution, UUID studentId, LocalDate on, Collection<UUID> scholarshipIds);
}
