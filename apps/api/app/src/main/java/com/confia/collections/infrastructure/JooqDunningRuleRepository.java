package com.confia.collections.infrastructure;

import static confia.generated.jooq.tables.CollectionsDunningRule.COLLECTIONS_DUNNING_RULE;
import static confia.generated.jooq.tables.CollectionsDunningRuleExemption.COLLECTIONS_DUNNING_RULE_EXEMPTION;

import com.confia.collections.application.DunningRuleFilter;
import com.confia.collections.application.DunningRuleRepository;
import com.confia.collections.application.Page;
import com.confia.collections.application.PageRequest;
import com.confia.collections.domain.DunningRule;
import com.confia.collections.domain.DunningRuleStatus;
import com.confia.collections.domain.LateFeeType;
import com.confia.collections.domain.ResourceNotFoundException;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.kernel.Percentage;
import com.confia.shared.infrastructure.money.MoneyColumns;
import confia.generated.jooq.tables.records.CollectionsDunningRuleRecord;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.SortField;

/**
 * The jOOQ adapter of {@link DunningRuleRepository} over {@code collections_dunning_rule} and its exemptions. It only inserts and
 * moves the life cycle: there is no statement that writes the terms of a rule after it was registered, nor a delete (the database
 * refuses both as well). Amounts go through {@link MoneyColumns} and nowhere else.
 */
public final class JooqDunningRuleRepository implements DunningRuleRepository {

    private static final Map<String, Field<?>> SORTABLE = Map.of(
            "validFrom", COLLECTIONS_DUNNING_RULE.VALID_FROM,
            "createdAt", COLLECTIONS_DUNNING_RULE.CREATED_AT);

    private final DSLContext dsl;

    public JooqDunningRuleRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public Optional<DunningRule> findById(InstitutionId institutionId, UUID id) {
        return dsl.selectFrom(COLLECTIONS_DUNNING_RULE)
                .where(COLLECTIONS_DUNNING_RULE.INSTITUTION_ID.eq(institutionId.value()))
                .and(COLLECTIONS_DUNNING_RULE.ID.eq(id))
                .fetchOptional().map(row -> toDomain(row, exemptionsOf(institutionId, List.of(id))));
    }

    @Override
    public Optional<DunningRule> lockById(InstitutionId institutionId, UUID id) {
        return dsl.selectFrom(COLLECTIONS_DUNNING_RULE)
                .where(COLLECTIONS_DUNNING_RULE.INSTITUTION_ID.eq(institutionId.value()))
                .and(COLLECTIONS_DUNNING_RULE.ID.eq(id))
                .forUpdate()
                .fetchOptional().map(row -> toDomain(row, exemptionsOf(institutionId, List.of(id))));
    }

    @Override
    public Optional<DunningRule> findActive(InstitutionId institutionId) {
        return activeOf(institutionId, false);
    }

    @Override
    public Optional<DunningRule> findInForce(InstitutionId institutionId, java.time.LocalDate day) {
        Optional<CollectionsDunningRuleRecord> row = dsl.selectFrom(COLLECTIONS_DUNNING_RULE)
                .where(COLLECTIONS_DUNNING_RULE.INSTITUTION_ID.eq(institutionId.value()))
                .and(COLLECTIONS_DUNNING_RULE.STATUS.in(DunningRuleStatus.ACTIVE.code(), DunningRuleStatus.CLOSED.code()))
                .and(COLLECTIONS_DUNNING_RULE.VALID_FROM.le(day))
                .and(COLLECTIONS_DUNNING_RULE.VALID_TO.isNull().or(COLLECTIONS_DUNNING_RULE.VALID_TO.ge(day)))
                .orderBy(COLLECTIONS_DUNNING_RULE.VALID_FROM.desc(), COLLECTIONS_DUNNING_RULE.ID.asc())
                .limit(1)
                .fetchOptional();
        return row.map(found -> toDomain(found, exemptionsOf(institutionId, List.of(found.getId()))));
    }

    @Override
    public Optional<DunningRule> lockActive(InstitutionId institutionId) {
        return activeOf(institutionId, true);
    }

    private Optional<DunningRule> activeOf(InstitutionId institutionId, boolean lock) {
        var query = dsl.selectFrom(COLLECTIONS_DUNNING_RULE)
                .where(COLLECTIONS_DUNNING_RULE.INSTITUTION_ID.eq(institutionId.value()))
                .and(COLLECTIONS_DUNNING_RULE.STATUS.eq(DunningRuleStatus.ACTIVE.code()));
        Optional<CollectionsDunningRuleRecord> row = (lock ? query.forUpdate() : query).fetchOptional();
        return row.map(found -> toDomain(found, exemptionsOf(institutionId, List.of(found.getId()))));
    }

    @Override
    public void insert(InstitutionId institutionId, DunningRule rule) {
        CollectionsWrites.translating(() -> {
            dsl.insertInto(COLLECTIONS_DUNNING_RULE)
                    .set(COLLECTIONS_DUNNING_RULE.INSTITUTION_ID, institutionId.value())
                    .set(COLLECTIONS_DUNNING_RULE.ID, rule.id())
                    .set(COLLECTIONS_DUNNING_RULE.GRACE_DAYS, rule.graceDays())
                    .set(COLLECTIONS_DUNNING_RULE.FEE_TYPE, rule.feeType().code())
                    .set(COLLECTIONS_DUNNING_RULE.FIXED_FEE_AMOUNT,
                            rule.fixedFee() == null ? null : MoneyColumns.amountColumn(rule.fixedFee()))
                    .set(COLLECTIONS_DUNNING_RULE.PERCENTAGE,
                            rule.percentage() == null ? null : rule.percentage().value())
                    .set(COLLECTIONS_DUNNING_RULE.CAP_AMOUNT, MoneyColumns.amountColumn(rule.cap()))
                    .set(COLLECTIONS_DUNNING_RULE.CURRENCY, MoneyColumns.currencyColumn(rule.cap()))
                    .set(COLLECTIONS_DUNNING_RULE.VALID_FROM, rule.validFrom())
                    .set(COLLECTIONS_DUNNING_RULE.STATUS, rule.status().code())
                    .set(COLLECTIONS_DUNNING_RULE.REGISTERED_BY, rule.registeredBy())
                    .set(COLLECTIONS_DUNNING_RULE.VERSION, rule.version())
                    .set(COLLECTIONS_DUNNING_RULE.CREATED_AT, CollectionsWrites.toDatabase(rule.createdAt()))
                    .set(COLLECTIONS_DUNNING_RULE.UPDATED_AT, CollectionsWrites.toDatabase(rule.updatedAt()))
                    .execute();
            for (UUID scholarshipId : rule.exemptScholarshipIds()) {
                dsl.insertInto(COLLECTIONS_DUNNING_RULE_EXEMPTION)
                        .set(COLLECTIONS_DUNNING_RULE_EXEMPTION.INSTITUTION_ID, institutionId.value())
                        .set(COLLECTIONS_DUNNING_RULE_EXEMPTION.RULE_ID, rule.id())
                        .set(COLLECTIONS_DUNNING_RULE_EXEMPTION.SCHOLARSHIP_ID, scholarshipId)
                        .execute();
            }
        });
    }

    @Override
    public void update(InstitutionId institutionId, DunningRule rule) {
        CollectionsWrites.translating(() -> {
            // Only the life cycle is written: the terms of the rule are not in this statement.
            int rows = dsl.update(COLLECTIONS_DUNNING_RULE)
                    .set(COLLECTIONS_DUNNING_RULE.STATUS, rule.status().code())
                    .set(COLLECTIONS_DUNNING_RULE.ACTIVATED_BY, rule.activatedBy())
                    .set(COLLECTIONS_DUNNING_RULE.ACTIVATED_AT, CollectionsWrites.toDatabase(rule.activatedAt()))
                    .set(COLLECTIONS_DUNNING_RULE.CLOSED_AT, CollectionsWrites.toDatabase(rule.closedAt()))
                    .set(COLLECTIONS_DUNNING_RULE.VALID_TO, rule.validTo())
                    .set(COLLECTIONS_DUNNING_RULE.DISCARDED_BY, rule.discardedBy())
                    .set(COLLECTIONS_DUNNING_RULE.DISCARDED_AT, CollectionsWrites.toDatabase(rule.discardedAt()))
                    .set(COLLECTIONS_DUNNING_RULE.VERSION, rule.version())
                    .set(COLLECTIONS_DUNNING_RULE.UPDATED_AT, CollectionsWrites.toDatabase(rule.updatedAt()))
                    .where(COLLECTIONS_DUNNING_RULE.INSTITUTION_ID.eq(institutionId.value()))
                    .and(COLLECTIONS_DUNNING_RULE.ID.eq(rule.id()))
                    .execute();
            if (rows == 0) {
                throw new ResourceNotFoundException();
            }
        });
    }

    @Override
    public Page<DunningRule> list(InstitutionId institutionId, PageRequest request, DunningRuleFilter filter) {
        Condition scope = COLLECTIONS_DUNNING_RULE.INSTITUTION_ID.eq(institutionId.value());
        if (filter.status() != null) {
            scope = scope.and(COLLECTIONS_DUNNING_RULE.STATUS.eq(filter.status().code()));
        }
        long total = dsl.fetchCount(COLLECTIONS_DUNNING_RULE, scope);
        List<CollectionsDunningRuleRecord> rows = dsl.selectFrom(COLLECTIONS_DUNNING_RULE).where(scope)
                .orderBy(order(request), COLLECTIONS_DUNNING_RULE.ID.asc())
                .limit(request.size()).offset(request.offset())
                .fetch();
        Map<UUID, List<UUID>> exemptions = exemptionsOf(institutionId, rows.stream().map(CollectionsDunningRuleRecord::getId).toList());
        List<DunningRule> rules = rows.stream().map(row -> toDomain(row, exemptions)).toList();
        return new Page<>(rules, total, request.page(), request.size());
    }

    private Map<UUID, List<UUID>> exemptionsOf(InstitutionId institutionId, Collection<UUID> ruleIds) {
        Map<UUID, List<UUID>> byRule = new HashMap<>();
        if (ruleIds.isEmpty()) {
            return byRule;
        }
        dsl.select(COLLECTIONS_DUNNING_RULE_EXEMPTION.RULE_ID, COLLECTIONS_DUNNING_RULE_EXEMPTION.SCHOLARSHIP_ID)
                .from(COLLECTIONS_DUNNING_RULE_EXEMPTION)
                .where(COLLECTIONS_DUNNING_RULE_EXEMPTION.INSTITUTION_ID.eq(institutionId.value()))
                .and(COLLECTIONS_DUNNING_RULE_EXEMPTION.RULE_ID.in(ruleIds))
                .fetch()
                .forEach(row -> byRule.computeIfAbsent(row.value1(), key -> new ArrayList<>()).add(row.value2()));
        return byRule;
    }

    private static SortField<?> order(PageRequest request) {
        Field<?> field = SORTABLE.get(request.sortField());
        return request.ascending() ? field.asc() : field.desc();
    }

    static DunningRule toDomain(CollectionsDunningRuleRecord row, Map<UUID, List<UUID>> exemptions) {
        Money fixedFee = row.getFixedFeeAmount() == null ? null
                : MoneyColumns.toMoney(row.getFixedFeeAmount(), row.getCurrency());
        Percentage percentage = row.getPercentage() == null ? null : Percentage.of(row.getPercentage());
        return DunningRule.rehydrate(row.getId(), row.getGraceDays(), LateFeeType.parse(row.getFeeType()), fixedFee,
                percentage, MoneyColumns.toMoney(row.getCapAmount(), row.getCurrency()),
                exemptions.getOrDefault(row.getId(), List.of()), row.getValidFrom(), row.getValidTo(),
                DunningRuleStatus.parse(row.getStatus()), row.getRegisteredBy(), row.getActivatedBy(),
                CollectionsWrites.fromDatabase(row.getActivatedAt()), CollectionsWrites.fromDatabase(row.getClosedAt()),
                row.getDiscardedBy(), CollectionsWrites.fromDatabase(row.getDiscardedAt()), row.getVersion(),
                CollectionsWrites.fromDatabase(row.getCreatedAt()), CollectionsWrites.fromDatabase(row.getUpdatedAt()));
    }
}
