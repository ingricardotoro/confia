package com.confia.guardians.infrastructure;

import static confia.generated.jooq.tables.GuardiansGuardian.GUARDIANS_GUARDIAN;
import static confia.generated.jooq.tables.GuardiansGuardianStudent.GUARDIANS_GUARDIAN_STUDENT;

import com.confia.guardians.application.billing.GuardianBillingDirectory;
import com.confia.kernel.AeadIntegrityException;
import com.confia.kernel.InstitutionId;
import com.confia.shared.crypto.ColumnEncryptionService;
import confia.generated.jooq.tables.records.GuardiansGuardianRecord;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;

/**
 * The jOOQ adapter of {@link GuardianBillingDirectory} over {@code guardians_guardian} and its links. It only reads. The RTN is
 * decrypted with the same table, column and row binding it was encrypted with, so a value copied to another row fails to decrypt; it
 * is never logged.
 */
public final class JooqGuardianBillingDirectory implements GuardianBillingDirectory {

    private final DSLContext dsl;
    private final ColumnEncryptionService encryption;

    public JooqGuardianBillingDirectory(DSLContext dsl, ColumnEncryptionService encryption) {
        this.dsl = dsl;
        this.encryption = encryption;
    }

    @Override
    public Optional<BillingIdentity> findGuardian(InstitutionId institutionId, UUID guardianId) {
        Objects.requireNonNull(institutionId, "institutionId");
        Objects.requireNonNull(guardianId, "guardianId");
        return dsl.selectFrom(GUARDIANS_GUARDIAN)
                .where(GUARDIANS_GUARDIAN.INSTITUTION_ID.eq(institutionId.value()))
                .and(GUARDIANS_GUARDIAN.ID.eq(guardianId))
                .fetchOptional().map(row -> identityOf(institutionId, row));
    }

    @Override
    public Optional<BillingIdentity> findBillingRecipient(InstitutionId institutionId, UUID studentId) {
        Objects.requireNonNull(institutionId, "institutionId");
        Objects.requireNonNull(studentId, "studentId");
        return dsl.select(GUARDIANS_GUARDIAN_STUDENT.GUARDIAN_ID).from(GUARDIANS_GUARDIAN_STUDENT)
                .where(GUARDIANS_GUARDIAN_STUDENT.INSTITUTION_ID.eq(institutionId.value()))
                .and(GUARDIANS_GUARDIAN_STUDENT.STUDENT_ID.eq(studentId))
                .and(GUARDIANS_GUARDIAN_STUDENT.VALID_TO.isNull())
                .and(GUARDIANS_GUARDIAN_STUDENT.IS_BILLING_RECIPIENT.isTrue())
                .fetchOptional(GUARDIANS_GUARDIAN_STUDENT.GUARDIAN_ID)
                .flatMap(guardianId -> findGuardian(institutionId, guardianId));
    }

    private BillingIdentity identityOf(InstitutionId institutionId, GuardiansGuardianRecord row) {
        return new BillingIdentity(row.getId(), row.getFirstName().strip() + " " + row.getLastName().strip(),
                rtnOf(institutionId, row));
    }

    private String rtnOf(InstitutionId institutionId, GuardiansGuardianRecord row) {
        if (row.getRtnEncrypted() == null) {
            return null;
        }
        try {
            return new String(encryption.decrypt(ColumnEncryptionGuardianSecretsProtector.TABLE,
                    ColumnEncryptionGuardianSecretsProtector.RTN_COLUMN, institutionId,
                    ColumnEncryptionGuardianSecretsProtector.rowIdOf(institutionId, row.getId()), row.getRtnEncrypted()),
                    StandardCharsets.UTF_8);
        } catch (AeadIntegrityException e) {
            // Neither the value nor the cause is carried: the RTN is never logged.
            throw new IllegalStateException("the RTN of a guardian cannot be decrypted");
        }
    }
}
