package com.confia.invoicing.application;

import com.confia.invoicing.domain.CaiRange;
import com.confia.kernel.InstitutionId;
import java.util.Optional;
import java.util.UUID;

/**
 * Output port of the CAI ranges of an institution. There is no delete, and no way to write what the SAR authorized: only
 * the life cycle moves.
 */
public interface CaiRangeRepository {

    Optional<CaiRange> findById(InstitutionId institutionId, UUID id);

    /**
     * The range, locked until the end of the transaction ({@code SELECT ... FOR UPDATE} on its row), so two requests that
     * activate or suspend it take turns. Empty when it does not exist in the institution.
     */
    Optional<CaiRange> lockById(InstitutionId institutionId, UUID id);

    /**
     * @throws com.confia.invoicing.domain.CaiRangeOverlapException when the numbers overlap those of another range of the
     *     same institution, establishment, emission point and document type, in any status
     */
    void insert(InstitutionId institutionId, CaiRange range);

    /**
     * Writes the life cycle of the range: status, activation, suspension, version.
     *
     * @throws com.confia.invoicing.domain.CaiRangeActiveExistsException when the range becomes active and another one of
     *     the same combination already is
     * @throws com.confia.invoicing.domain.ResourceNotFoundException when the row does not exist in the institution
     */
    void update(InstitutionId institutionId, CaiRange range);

    Page<CaiRange> list(InstitutionId institutionId, PageRequest request, CaiRangeFilter filter);
}
