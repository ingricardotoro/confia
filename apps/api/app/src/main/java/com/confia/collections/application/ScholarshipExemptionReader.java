package com.confia.collections.application;

import com.confia.kernel.InstitutionId;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Output port, read-only, of the scholarships a rule can exempt: the public API of {@code scholarships} seen from here. It answers
 * with identifiers and codes only, never a datum of a student beyond the fact that they hold a scholarship.
 */
public interface ScholarshipExemptionReader {

    /** The codes of the scholarships of the institution among {@code scholarshipIds}, by identifier; an unknown one is absent. */
    Map<UUID, String> codesOf(InstitutionId institutionId, Collection<UUID> scholarshipIds);

    /**
     * The scholarships among {@code scholarshipIds} that the student holds on {@code on} (an approved award whose validity includes
     * the day, of an active scholarship), by identifier with its code.
     */
    Map<UUID, String> heldBy(InstitutionId institutionId, UUID studentId, LocalDate on, Collection<UUID> scholarshipIds);
}
