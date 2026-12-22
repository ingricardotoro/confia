package com.confia.organization.infrastructure;

import static confia.generated.jooq.tables.OrganizationInstitution.ORGANIZATION_INSTITUTION;

import com.confia.kernel.InstitutionId;
import com.confia.organization.application.directory.InstitutionIdentityDirectory;
import java.util.Optional;
import org.jooq.DSLContext;

/**
 * The jOOQ adapter of {@link InstitutionIdentityDirectory} over {@code organization_institution}: one read of the legal name, the
 * RTN and the address. It never opens a transaction; row-level security does the second filter.
 */
public final class JooqInstitutionIdentityDirectory implements InstitutionIdentityDirectory {

    private final DSLContext dsl;

    public JooqInstitutionIdentityDirectory(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public Optional<InstitutionIdentity> find(InstitutionId institutionId) {
        return dsl.select(ORGANIZATION_INSTITUTION.LEGAL_NAME, ORGANIZATION_INSTITUTION.RTN,
                ORGANIZATION_INSTITUTION.ADDRESS).from(ORGANIZATION_INSTITUTION)
                .where(ORGANIZATION_INSTITUTION.ID.eq(institutionId.value()))
                .fetchOptional(row -> new InstitutionIdentity(row.get(ORGANIZATION_INSTITUTION.LEGAL_NAME),
                        row.get(ORGANIZATION_INSTITUTION.RTN), row.get(ORGANIZATION_INSTITUTION.ADDRESS)));
    }
}
