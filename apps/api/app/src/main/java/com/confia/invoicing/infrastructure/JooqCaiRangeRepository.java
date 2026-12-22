package com.confia.invoicing.infrastructure;

import static confia.generated.jooq.tables.InvoicingCaiRange.INVOICING_CAI_RANGE;

import com.confia.invoicing.application.CaiRangeFilter;
import com.confia.invoicing.application.CaiRangeRepository;
import com.confia.invoicing.application.Page;
import com.confia.invoicing.application.PageRequest;
import com.confia.invoicing.domain.CaiRange;
import com.confia.invoicing.domain.CaiRangeStatus;
import com.confia.invoicing.domain.FiscalDocumentType;
import com.confia.invoicing.domain.ResourceNotFoundException;
import com.confia.kernel.InstitutionId;
import confia.generated.jooq.tables.records.InvoicingCaiRangeRecord;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.SortField;
import org.jooq.impl.DSL;

/**
 * The jOOQ adapter of {@link CaiRangeRepository} over {@code invoicing_cai_range}. It only inserts and moves the life
 * cycle: there is no statement that writes what the SAR authorized, nor a delete (the database refuses both as well).
 */
public final class JooqCaiRangeRepository implements CaiRangeRepository {

    private static final Map<String, Field<?>> SORTABLE = Map.of(
            "issuanceDeadline", INVOICING_CAI_RANGE.ISSUANCE_DEADLINE,
            "authorizedOn", INVOICING_CAI_RANGE.AUTHORIZED_ON,
            "createdAt", INVOICING_CAI_RANGE.CREATED_AT);

    private static final List<String> OPEN = List.of(CaiRangeStatus.PENDING.code(), CaiRangeStatus.ACTIVE.code());

    private final DSLContext dsl;

    public JooqCaiRangeRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public Optional<CaiRange> findById(InstitutionId institutionId, UUID id) {
        return dsl.selectFrom(INVOICING_CAI_RANGE)
                .where(INVOICING_CAI_RANGE.INSTITUTION_ID.eq(institutionId.value()))
                .and(INVOICING_CAI_RANGE.ID.eq(id))
                .fetchOptional().map(JooqCaiRangeRepository::toDomain);
    }

    @Override
    public Optional<CaiRange> lockById(InstitutionId institutionId, UUID id) {
        return dsl.selectFrom(INVOICING_CAI_RANGE)
                .where(INVOICING_CAI_RANGE.INSTITUTION_ID.eq(institutionId.value()))
                .and(INVOICING_CAI_RANGE.ID.eq(id))
                .forUpdate()
                .fetchOptional().map(JooqCaiRangeRepository::toDomain);
    }

    @Override
    public Optional<CaiRange> lockForIssuing(InstitutionId institutionId, FiscalDocumentType documentType,
            String establishmentCode, String emissionPointCode) {
        // An active range first; with none, the last one that ran out, so that the refusal says "no numbers left".
        return dsl.selectFrom(INVOICING_CAI_RANGE)
                .where(INVOICING_CAI_RANGE.INSTITUTION_ID.eq(institutionId.value()))
                .and(INVOICING_CAI_RANGE.DOCUMENT_TYPE.eq(documentType.code()))
                .and(INVOICING_CAI_RANGE.ESTABLISHMENT_CODE.eq(establishmentCode))
                .and(INVOICING_CAI_RANGE.EMISSION_POINT_CODE.eq(emissionPointCode))
                .and(INVOICING_CAI_RANGE.STATUS.in(CaiRangeStatus.ACTIVE.code(), CaiRangeStatus.EXHAUSTED.code()))
                .orderBy(DSL.when(INVOICING_CAI_RANGE.STATUS.eq(CaiRangeStatus.ACTIVE.code()), 0).else_(1).asc(),
                        INVOICING_CAI_RANGE.RANGE_TO.desc())
                .limit(1)
                .forUpdate()
                .fetchOptional().map(JooqCaiRangeRepository::toDomain);
    }

    @Override
    public void advance(InstitutionId institutionId, CaiRange range) {
        // Only the counter and what moves with it: the columns the SAR authorized are not in this statement.
        int rows = dsl.update(INVOICING_CAI_RANGE)
                .set(INVOICING_CAI_RANGE.CURRENT_NUMBER, range.currentNumber())
                .set(INVOICING_CAI_RANGE.STATUS, range.status().code())
                .set(INVOICING_CAI_RANGE.VERSION, range.version())
                .set(INVOICING_CAI_RANGE.UPDATED_AT, InvoicingWrites.toDatabase(range.updatedAt()))
                .where(INVOICING_CAI_RANGE.INSTITUTION_ID.eq(institutionId.value()))
                .and(INVOICING_CAI_RANGE.ID.eq(range.id()))
                .execute();
        if (rows == 0) {
            throw new ResourceNotFoundException();
        }
    }

    @Override
    public void insert(InstitutionId institutionId, CaiRange range) {
        InvoicingWrites.translating(() -> dsl.insertInto(INVOICING_CAI_RANGE)
                .set(INVOICING_CAI_RANGE.INSTITUTION_ID, institutionId.value())
                .set(INVOICING_CAI_RANGE.ID, range.id())
                .set(INVOICING_CAI_RANGE.CAI, range.cai())
                .set(INVOICING_CAI_RANGE.DOCUMENT_TYPE, range.documentType().code())
                .set(INVOICING_CAI_RANGE.ESTABLISHMENT_CODE, range.establishmentCode())
                .set(INVOICING_CAI_RANGE.EMISSION_POINT_CODE, range.emissionPointCode())
                .set(INVOICING_CAI_RANGE.RANGE_FROM, range.rangeFrom())
                .set(INVOICING_CAI_RANGE.RANGE_TO, range.rangeTo())
                .set(INVOICING_CAI_RANGE.CURRENT_NUMBER, range.currentNumber())
                .set(INVOICING_CAI_RANGE.AUTHORIZED_ON, range.authorizedOn())
                .set(INVOICING_CAI_RANGE.ISSUANCE_DEADLINE, range.issuanceDeadline())
                .set(INVOICING_CAI_RANGE.STATUS, range.status().code())
                .set(INVOICING_CAI_RANGE.REGISTERED_BY, range.registeredBy())
                .set(INVOICING_CAI_RANGE.VERSION, range.version())
                .set(INVOICING_CAI_RANGE.CREATED_AT, InvoicingWrites.toDatabase(range.createdAt()))
                .set(INVOICING_CAI_RANGE.UPDATED_AT, InvoicingWrites.toDatabase(range.updatedAt()))
                .execute());
    }

    @Override
    public void update(InstitutionId institutionId, CaiRange range) {
        InvoicingWrites.translating(() -> {
            // Only the life cycle is written: the columns the SAR authorized are not in this statement.
            int rows = dsl.update(INVOICING_CAI_RANGE)
                    .set(INVOICING_CAI_RANGE.STATUS, range.status().code())
                    .set(INVOICING_CAI_RANGE.ACTIVATED_BY, range.activatedBy())
                    .set(INVOICING_CAI_RANGE.ACTIVATED_AT, InvoicingWrites.toDatabase(range.activatedAt()))
                    .set(INVOICING_CAI_RANGE.SUSPENDED_BY, range.suspendedBy())
                    .set(INVOICING_CAI_RANGE.SUSPENDED_AT, InvoicingWrites.toDatabase(range.suspendedAt()))
                    .set(INVOICING_CAI_RANGE.SUSPENSION_REASON, range.suspensionReason())
                    .set(INVOICING_CAI_RANGE.VERSION, range.version())
                    .set(INVOICING_CAI_RANGE.UPDATED_AT, InvoicingWrites.toDatabase(range.updatedAt()))
                    .where(INVOICING_CAI_RANGE.INSTITUTION_ID.eq(institutionId.value()))
                    .and(INVOICING_CAI_RANGE.ID.eq(range.id()))
                    .execute();
            if (rows == 0) {
                throw new ResourceNotFoundException();
            }
        });
    }

    @Override
    public Page<CaiRange> list(InstitutionId institutionId, PageRequest request, CaiRangeFilter filter) {
        Condition scope = INVOICING_CAI_RANGE.INSTITUTION_ID.eq(institutionId.value());
        if (filter.status() != null) {
            scope = scope.and(displayed(filter));
        }
        long total = dsl.fetchCount(INVOICING_CAI_RANGE, scope);
        List<CaiRange> rows = dsl.selectFrom(INVOICING_CAI_RANGE).where(scope)
                .orderBy(order(request), INVOICING_CAI_RANGE.ID.asc())
                .limit(request.size()).offset(request.offset())
                .fetch(JooqCaiRangeRepository::toDomain);
        return new Page<>(rows, total, request.page(), request.size());
    }

    /**
     * The condition of the status the list SHOWS, which is {@code CaiRange.displayStatus} in SQL: a pending or active
     * range whose deadline is before today is shown expired, and is not shown pending or active.
     */
    private static Condition displayed(CaiRangeFilter filter) {
        Condition overdue = INVOICING_CAI_RANGE.ISSUANCE_DEADLINE.lt(filter.today());
        Condition open = INVOICING_CAI_RANGE.STATUS.in(OPEN);
        return switch (filter.status()) {
            case PENDING, ACTIVE ->
                INVOICING_CAI_RANGE.STATUS.eq(filter.status().code()).and(DSL.not(overdue));
            case EXPIRED -> INVOICING_CAI_RANGE.STATUS.eq(CaiRangeStatus.EXPIRED.code()).or(open.and(overdue));
            case EXHAUSTED, SUSPENDED -> INVOICING_CAI_RANGE.STATUS.eq(filter.status().code());
        };
    }

    private static SortField<?> order(PageRequest request) {
        Field<?> field = SORTABLE.get(request.sortField());
        return request.ascending() ? field.asc() : field.desc();
    }

    private static CaiRange toDomain(InvoicingCaiRangeRecord row) {
        return CaiRange.rehydrate(row.getId(), row.getCai(), FiscalDocumentType.parse(row.getDocumentType()),
                row.getEstablishmentCode(), row.getEmissionPointCode(), row.getRangeFrom(), row.getRangeTo(),
                row.getCurrentNumber(), row.getAuthorizedOn(), row.getIssuanceDeadline(),
                CaiRangeStatus.parse(row.getStatus()), row.getRegisteredBy(), row.getActivatedBy(),
                InvoicingWrites.fromDatabase(row.getActivatedAt()), row.getSuspendedBy(),
                InvoicingWrites.fromDatabase(row.getSuspendedAt()), row.getSuspensionReason(), row.getVersion(),
                InvoicingWrites.fromDatabase(row.getCreatedAt()), InvoicingWrites.fromDatabase(row.getUpdatedAt()));
    }
}
