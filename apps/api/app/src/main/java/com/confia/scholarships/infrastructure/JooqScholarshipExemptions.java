package com.confia.scholarships.infrastructure;

import static confia.generated.jooq.tables.ScholarshipsAward.SCHOLARSHIPS_AWARD;
import static confia.generated.jooq.tables.ScholarshipsScholarship.SCHOLARSHIPS_SCHOLARSHIP;

import com.confia.kernel.InstitutionId;
import com.confia.scholarships.application.api.ScholarshipExemptions;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;

/**
 * The jOOQ adapter of {@link ScholarshipExemptions} over the tables of {@code scholarships}. Read-only, bound parameters only, scoped to
 * the institution: a scholarship or an award of another institution is never seen.
 */
public final class JooqScholarshipExemptions implements ScholarshipExemptions {

    private static final String APPROVED = "approved";

    private final DSLContext dsl;

    public JooqScholarshipExemptions(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public Map<UUID, String> codesOf(InstitutionId institution, Collection<UUID> scholarshipIds) {
        Map<UUID, String> codes = new HashMap<>();
        if (scholarshipIds.isEmpty()) {
            return codes;
        }
        dsl.select(SCHOLARSHIPS_SCHOLARSHIP.ID, SCHOLARSHIPS_SCHOLARSHIP.CODE)
                .from(SCHOLARSHIPS_SCHOLARSHIP)
                .where(SCHOLARSHIPS_SCHOLARSHIP.INSTITUTION_ID.eq(institution.value()))
                .and(SCHOLARSHIPS_SCHOLARSHIP.ID.in(scholarshipIds))
                .fetch()
                .forEach(row -> codes.put(row.value1(), row.value2()));
        return codes;
    }

    @Override
    public Map<UUID, String> heldBy(InstitutionId institution, UUID studentId, LocalDate on,
            Collection<UUID> scholarshipIds) {
        Map<UUID, String> held = new HashMap<>();
        if (scholarshipIds.isEmpty()) {
            return held;
        }
        dsl.selectDistinct(SCHOLARSHIPS_SCHOLARSHIP.ID, SCHOLARSHIPS_SCHOLARSHIP.CODE)
                .from(SCHOLARSHIPS_AWARD)
                .join(SCHOLARSHIPS_SCHOLARSHIP)
                .on(SCHOLARSHIPS_SCHOLARSHIP.INSTITUTION_ID.eq(SCHOLARSHIPS_AWARD.INSTITUTION_ID))
                .and(SCHOLARSHIPS_SCHOLARSHIP.ID.eq(SCHOLARSHIPS_AWARD.SCHOLARSHIP_ID))
                .where(SCHOLARSHIPS_AWARD.INSTITUTION_ID.eq(institution.value()))
                .and(SCHOLARSHIPS_AWARD.STUDENT_ID.eq(studentId))
                .and(SCHOLARSHIPS_AWARD.STATUS.eq(APPROVED))
                .and(SCHOLARSHIPS_AWARD.VALID_FROM.le(on))
                .and(SCHOLARSHIPS_AWARD.VALID_TO.ge(on))
                .and(SCHOLARSHIPS_SCHOLARSHIP.IS_ACTIVE.isTrue())
                .and(SCHOLARSHIPS_SCHOLARSHIP.ID.in(scholarshipIds))
                .fetch()
                .forEach(row -> held.put(row.value1(), row.value2()));
        return held;
    }
}
