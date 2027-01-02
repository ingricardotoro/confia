package com.confia.collections.infrastructure;

import com.confia.collections.application.ScholarshipExemptionReader;
import com.confia.kernel.InstitutionId;
import com.confia.scholarships.application.api.ScholarshipExemptions;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Adapts the public API of {@code scholarships} to the port of the rules and of the simulation. */
public final class ScholarshipsExemptionReader implements ScholarshipExemptionReader {

    private final ScholarshipExemptions exemptions;

    public ScholarshipsExemptionReader(ScholarshipExemptions exemptions) {
        this.exemptions = Objects.requireNonNull(exemptions, "exemptions");
    }

    @Override
    public Map<UUID, String> codesOf(InstitutionId institutionId, Collection<UUID> scholarshipIds) {
        return exemptions.codesOf(institutionId, scholarshipIds);
    }

    @Override
    public Map<UUID, String> heldBy(InstitutionId institutionId, UUID studentId, LocalDate on,
            Collection<UUID> scholarshipIds) {
        return exemptions.heldBy(institutionId, studentId, on, scholarshipIds);
    }
}
