package com.confia.invoicing.application;

import com.confia.invoicing.domain.NumberInterval;
import com.confia.invoicing.domain.RangeContinuity;
import com.confia.kernel.InstitutionId;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Output port of the continuity report: it only reads. The figures of a range are counted from its documents and read together with
 * its counter in one statement, so a document being issued is either in all of them or in none.
 */
public interface SequenceContinuityRepository {

    Page<RangeContinuity> list(InstitutionId institutionId, PageRequest request, ContinuityFilter filter);

    /** Empty when the range does not exist in the institution. */
    Optional<RangeContinuity> find(InstitutionId institutionId, UUID rangeId, LocalDate today);

    /**
     * The runs of consumed numbers that have no document, in ascending order, at most {@code limit} of them. The query is bounded by
     * the documents of the range, never by the size of the gap, so a counter that jumped by millions is one interval.
     */
    List<NumberInterval> missingIntervals(InstitutionId institutionId, RangeContinuity range, int limit);

    /** One page of the voided documents of the range with the approved decision of each, if any. */
    Page<VoidedNumber> voidedNumbers(InstitutionId institutionId, UUID rangeId, PageRequest request);
}
