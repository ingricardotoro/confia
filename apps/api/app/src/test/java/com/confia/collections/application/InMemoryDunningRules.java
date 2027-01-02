package com.confia.collections.application;

import com.confia.collections.domain.DunningRule;
import com.confia.collections.domain.DunningRuleActiveExistsException;
import com.confia.collections.domain.DunningRuleStatus;
import com.confia.collections.domain.ResourceNotFoundException;
import com.confia.kernel.InstitutionId;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** An in-memory port that, like the database, refuses a second active rule of an institution. It counts the locks taken. */
final class InMemoryDunningRules implements DunningRuleRepository {

    record Key(InstitutionId institution, UUID id) {
    }

    final Map<Key, DunningRule> rows = new LinkedHashMap<>();
    int forUpdateLocks;
    final List<String> writes = new java.util.ArrayList<>();

    @Override
    public Optional<DunningRule> findById(InstitutionId institution, UUID id) {
        return Optional.ofNullable(rows.get(new Key(institution, id)));
    }

    @Override
    public Optional<DunningRule> lockById(InstitutionId institution, UUID id) {
        forUpdateLocks++;
        return findById(institution, id);
    }

    @Override
    public Optional<DunningRule> findActive(InstitutionId institution) {
        return rows.entrySet().stream().filter(row -> row.getKey().institution().equals(institution))
                .map(Map.Entry::getValue).filter(rule -> rule.status() == DunningRuleStatus.ACTIVE).findFirst();
    }

    @Override
    public Optional<DunningRule> findInForce(InstitutionId institution, java.time.LocalDate day) {
        return rows.entrySet().stream().filter(row -> row.getKey().institution().equals(institution))
                .map(Map.Entry::getValue)
                .filter(rule -> rule.status() == DunningRuleStatus.ACTIVE || rule.status() == DunningRuleStatus.CLOSED)
                .filter(rule -> !rule.validFrom().isAfter(day) && (rule.validTo() == null || !rule.validTo().isBefore(day)))
                .max(Comparator.comparing(DunningRule::validFrom));
    }

    @Override
    public Optional<DunningRule> lockActive(InstitutionId institution) {
        forUpdateLocks++;
        return findActive(institution);
    }

    @Override
    public void insert(InstitutionId institution, DunningRule rule) {
        writes.add("insert " + rule.id());
        rows.put(new Key(institution, rule.id()), rule);
    }

    @Override
    public void update(InstitutionId institution, DunningRule rule) {
        Key key = new Key(institution, rule.id());
        if (!rows.containsKey(key)) {
            throw new ResourceNotFoundException();
        }
        if (rule.status() == DunningRuleStatus.ACTIVE && findActive(institution).filter(other -> !other.id().equals(rule.id()))
                .isPresent()) {
            throw new DunningRuleActiveExistsException();
        }
        writes.add("update " + rule.id() + " " + rule.status().code());
        rows.put(key, rule);
    }

    @Override
    public Page<DunningRule> list(InstitutionId institution, PageRequest request, DunningRuleFilter filter) {
        Comparator<DunningRule> byStart = Comparator.comparing(DunningRule::validFrom);
        List<DunningRule> all = rows.entrySet().stream().filter(row -> row.getKey().institution().equals(institution))
                .map(Map.Entry::getValue)
                .filter(rule -> filter.status() == null || rule.status() == filter.status())
                .sorted(request.ascending() ? byStart.thenComparing(DunningRule::id) : byStart.reversed().thenComparing(DunningRule::id))
                .toList();
        int from = (int) Math.min(request.offset(), all.size());
        int to = Math.min(from + request.size(), all.size());
        return new Page<>(all.subList(from, to), all.size(), request.page(), request.size());
    }
}
