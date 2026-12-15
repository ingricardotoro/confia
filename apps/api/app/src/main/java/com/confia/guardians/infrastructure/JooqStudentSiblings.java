package com.confia.guardians.infrastructure;

import static confia.generated.jooq.tables.GuardiansGuardianStudent.GUARDIANS_GUARDIAN_STUDENT;

import com.confia.guardians.application.siblings.StudentSiblings;
import com.confia.kernel.InstitutionId;
import confia.generated.jooq.tables.GuardiansGuardianStudent;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.DSLContext;

/**
 * The jOOQ adapter of {@link StudentSiblings} over {@code guardians_guardian_student}: two links of one institution with the same
 * guardian, both current, to two different students, and the current link of one guardian with one student. It only reads.
 */
public final class JooqStudentSiblings implements StudentSiblings {

    private final DSLContext dsl;

    public JooqStudentSiblings(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public Set<UUID> siblingsOf(InstitutionId institutionId, UUID studentId) {
        Objects.requireNonNull(institutionId, "institutionId");
        Objects.requireNonNull(studentId, "studentId");
        GuardiansGuardianStudent mine = GUARDIANS_GUARDIAN_STUDENT.as("mine");
        GuardiansGuardianStudent theirs = GUARDIANS_GUARDIAN_STUDENT.as("theirs");
        return new HashSet<>(dsl.selectDistinct(theirs.STUDENT_ID).from(mine).join(theirs)
                .on(sharedGuardian(mine, theirs))
                .where(mine.INSTITUTION_ID.eq(institutionId.value()))
                .and(mine.STUDENT_ID.eq(studentId))
                .and(mine.VALID_TO.isNull())
                .and(theirs.STUDENT_ID.ne(studentId))
                .fetch(theirs.STUDENT_ID));
    }

    @Override
    public boolean areSiblings(InstitutionId institutionId, UUID studentId, UUID otherStudentId) {
        Objects.requireNonNull(institutionId, "institutionId");
        Objects.requireNonNull(studentId, "studentId");
        Objects.requireNonNull(otherStudentId, "otherStudentId");
        if (studentId.equals(otherStudentId)) {
            return false;
        }
        GuardiansGuardianStudent mine = GUARDIANS_GUARDIAN_STUDENT.as("mine");
        GuardiansGuardianStudent theirs = GUARDIANS_GUARDIAN_STUDENT.as("theirs");
        return dsl.fetchExists(dsl.selectOne().from(mine).join(theirs).on(sharedGuardian(mine, theirs))
                .where(mine.INSTITUTION_ID.eq(institutionId.value()))
                .and(mine.STUDENT_ID.eq(studentId))
                .and(mine.VALID_TO.isNull())
                .and(theirs.STUDENT_ID.eq(otherStudentId)));
    }

    @Override
    public boolean hasCurrentLink(InstitutionId institutionId, UUID guardianId, UUID studentId) {
        Objects.requireNonNull(institutionId, "institutionId");
        Objects.requireNonNull(guardianId, "guardianId");
        Objects.requireNonNull(studentId, "studentId");
        return dsl.fetchExists(dsl.selectOne().from(GUARDIANS_GUARDIAN_STUDENT)
                .where(GUARDIANS_GUARDIAN_STUDENT.INSTITUTION_ID.eq(institutionId.value()))
                .and(GUARDIANS_GUARDIAN_STUDENT.GUARDIAN_ID.eq(guardianId))
                .and(GUARDIANS_GUARDIAN_STUDENT.STUDENT_ID.eq(studentId))
                .and(GUARDIANS_GUARDIAN_STUDENT.VALID_TO.isNull()));
    }

    /** The same guardian of the same institution, and the link of the other student is current too. */
    private static Condition sharedGuardian(GuardiansGuardianStudent mine, GuardiansGuardianStudent theirs) {
        return theirs.INSTITUTION_ID.eq(mine.INSTITUTION_ID)
                .and(theirs.GUARDIAN_ID.eq(mine.GUARDIAN_ID))
                .and(theirs.VALID_TO.isNull());
    }
}
