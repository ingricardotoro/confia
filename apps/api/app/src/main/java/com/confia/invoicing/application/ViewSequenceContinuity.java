package com.confia.invoicing.application;

import com.confia.invoicing.domain.CaiRangeStatus;
import com.confia.invoicing.domain.FiscalDocumentType;
import com.confia.invoicing.domain.FiscalCalendar;
import com.confia.invoicing.domain.NumberInterval;
import com.confia.invoicing.domain.RangeContinuity;
import com.confia.invoicing.domain.ResourceNotFoundException;
import com.confia.kernel.InstitutionId;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.TransactionRunner;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The fiscal sequence continuity report of the institution of the actor (docs/cortes/invoicing-sequence-continuity.md): one row per
 * CAI range with its figures, and the detail of one range with the intervals of numbers no document justifies and its voided numbers
 * with the decision that backs each. It only reads, in one read-only snapshot per request (every statement sees the same committed state), and writes nothing: no personal data is shown, only
 * numbers, statuses, dates, codes and the account of the decision. A read of the report is not audited (the precedent of the other
 * reads of invoicing; only an export will be). The institution is the one of the actor; a range of another institution is as absent
 * as one that does not exist. "Today" is the day of Honduras ({@link FiscalCalendar}). PENDING VALIDATION WITH THE ACCOUNTANT (risk R02).
 */
public final class ViewSequenceContinuity {

    /** The fields the list of ranges may be sorted by; {@code establishmentCode} sorts by establishment, emission point, type and first number. */
    public static final Set<String> RANGE_SORT_FIELDS = Set.of("establishmentCode", "rangeFrom", "authorizedOn", "issuanceDeadline");

    /** The fields the voided numbers of a range may be sorted by. */
    public static final Set<String> VOIDED_SORT_FIELDS = Set.of("sequenceNumber");

    /** The most intervals of missing numbers the detail lists. */
    public static final int MAX_GAP_INTERVALS = 200;

    private final TransactionRunner transactionRunner;
    private final SequenceContinuityRepository continuity;
    private final Clock clock;

    public ViewSequenceContinuity(TransactionRunner transactionRunner, SequenceContinuityRepository continuity, Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.continuity = Objects.requireNonNull(continuity, "continuity");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * One page of the ranges with their figures.
     *
     * @param documentType the lowercase code of the type wanted, or {@code null} for every one
     * @param status the displayed status wanted (its lowercase code), or {@code null} for every one
     * @throws com.confia.invoicing.domain.InvalidCaiRangeValueException when the page, the size, the sort, the type or the status is not valid
     */
    public Page<RangeContinuityView> list(AuthenticatedActor actor, String requestId, int page, int size, String sort,
            String documentType, String status) {
        Objects.requireNonNull(actor, "actor");
        UUID auditRequestId = InvoicingAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        PageRequest request = PageRequest.of(page, size, sort, RANGE_SORT_FIELDS, "establishmentCode", true);
        CaiRangeStatus wantedStatus = status == null ? null : CaiRangeStatus.parse(status);
        FiscalDocumentType wantedType = documentType == null ? null : FiscalDocumentType.parse(documentType);
        InstitutionId institution = new InstitutionId(actor.institutionId());
        LocalDate today = FiscalCalendar.today(clock);
        return transactionRunner.executeReadOnlySnapshot(actor.securityContext(auditRequestId.toString()),
                () -> continuity.list(institution, request, new ContinuityFilter(wantedStatus, wantedType, today))
                        .map(RangeContinuityView::of));
    }

    /**
     * The continuity of one range, with one page of its voided numbers.
     *
     * @throws ResourceNotFoundException when the range is not in the institution of the actor
     * @throws com.confia.invoicing.domain.InvalidCaiRangeValueException when the page, the size or the sort is not valid
     */
    public SequenceContinuityDetail get(AuthenticatedActor actor, String requestId, UUID rangeId, int page, int size, String sort) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(rangeId, "rangeId");
        UUID auditRequestId = InvoicingAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        PageRequest request = PageRequest.of(page, size, sort, VOIDED_SORT_FIELDS, "sequenceNumber", true);
        InstitutionId institution = new InstitutionId(actor.institutionId());
        LocalDate today = FiscalCalendar.today(clock);
        return transactionRunner.executeReadOnlySnapshot(actor.securityContext(auditRequestId.toString()), () -> {
            RangeContinuity range = continuity.find(institution, rangeId, today).orElseThrow(ResourceNotFoundException::new);
            List<NumberInterval> gaps = range.missingNumbers() == 0 ? List.of()
                    : continuity.missingIntervals(institution, range, MAX_GAP_INTERVALS + 1);
            boolean truncated = gaps.size() > MAX_GAP_INTERVALS;
            return new SequenceContinuityDetail(RangeContinuityView.of(range),
                    (truncated ? gaps.subList(0, MAX_GAP_INTERVALS) : gaps).stream().map(NumberIntervalView::of).toList(), truncated,
                    continuity.voidedNumbers(institution, rangeId, request));
        });
    }
}
