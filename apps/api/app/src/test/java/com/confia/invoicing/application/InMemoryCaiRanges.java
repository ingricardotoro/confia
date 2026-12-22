package com.confia.invoicing.application;

import com.confia.invoicing.domain.CaiRange;
import com.confia.invoicing.domain.CaiRangeActiveExistsException;
import com.confia.invoicing.domain.CaiRangeOverlapException;
import com.confia.invoicing.domain.CaiRangeStatus;
import com.confia.invoicing.domain.FiscalDocumentType;
import com.confia.invoicing.domain.ResourceNotFoundException;
import com.confia.kernel.InstitutionId;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * An in-memory port that, like the database, refuses a range whose numbers overlap another of the same combination in any
 * status, and a second active range of one combination. It counts the locks taken.
 */
final class InMemoryCaiRanges implements CaiRangeRepository {

    record Key(InstitutionId institution, UUID id) {
    }

    final Map<Key, CaiRange> rows = new LinkedHashMap<>();
    int forUpdateLocks;

    @Override
    public Optional<CaiRange> findById(InstitutionId institution, UUID id) {
        return Optional.ofNullable(rows.get(new Key(institution, id)));
    }

    @Override
    public Optional<CaiRange> lockById(InstitutionId institution, UUID id) {
        forUpdateLocks++;
        return findById(institution, id);
    }

    @Override
    public Optional<CaiRange> lockForIssuing(InstitutionId institution, FiscalDocumentType type, String establishment,
            String emissionPoint) {
        forUpdateLocks++;
        return rows.entrySet().stream().filter(row -> row.getKey().institution().equals(institution))
                .map(Map.Entry::getValue)
                .filter(range -> range.documentType() == type && range.establishmentCode().equals(establishment)
                        && range.emissionPointCode().equals(emissionPoint))
                .filter(range -> range.status() == CaiRangeStatus.ACTIVE || range.status() == CaiRangeStatus.EXHAUSTED)
                .min(Comparator.comparing((CaiRange range) -> range.status() == CaiRangeStatus.ACTIVE ? 0 : 1)
                        .thenComparing(CaiRange::rangeTo, Comparator.reverseOrder()));
    }

    @Override
    public void advance(InstitutionId institution, CaiRange range) {
        Key key = new Key(institution, range.id());
        if (!rows.containsKey(key)) {
            throw new ResourceNotFoundException();
        }
        rows.put(key, range);
    }

    @Override
    public void insert(InstitutionId institution, CaiRange range) {
        for (Map.Entry<Key, CaiRange> row : rows.entrySet()) {
            CaiRange other = row.getValue();
            if (row.getKey().institution().equals(institution) && sameCombination(other, range)
                    && other.rangeFrom() <= range.rangeTo() && range.rangeFrom() <= other.rangeTo()) {
                throw new CaiRangeOverlapException();
            }
        }
        rows.put(new Key(institution, range.id()), range);
    }

    @Override
    public void update(InstitutionId institution, CaiRange range) {
        Key key = new Key(institution, range.id());
        if (!rows.containsKey(key)) {
            throw new ResourceNotFoundException();
        }
        if (range.status() == CaiRangeStatus.ACTIVE) {
            for (Map.Entry<Key, CaiRange> row : rows.entrySet()) {
                CaiRange other = row.getValue();
                if (row.getKey().institution().equals(institution) && !other.id().equals(range.id())
                        && other.status() == CaiRangeStatus.ACTIVE && sameCombination(other, range)) {
                    throw new CaiRangeActiveExistsException();
                }
            }
        }
        rows.put(key, range);
    }

    @Override
    public Page<CaiRange> list(InstitutionId institution, PageRequest request, CaiRangeFilter filter) {
        List<CaiRange> all = rows.entrySet().stream().filter(row -> row.getKey().institution().equals(institution))
                .map(Map.Entry::getValue)
                .filter(range -> filter.status() == null || range.displayStatus(filter.today()) == filter.status())
                .sorted(Comparator.comparing(CaiRange::issuanceDeadline).thenComparing(CaiRange::id)).toList();
        int from = (int) Math.min(request.offset(), all.size());
        int to = Math.min(from + request.size(), all.size());
        return new Page<>(all.subList(from, to), all.size(), request.page(), request.size());
    }

    private static boolean sameCombination(CaiRange a, CaiRange b) {
        return a.establishmentCode().equals(b.establishmentCode())
                && a.emissionPointCode().equals(b.emissionPointCode()) && a.documentType() == b.documentType();
    }
}
