package com.confia.invoicing.application;

import com.confia.invoicing.domain.AlertThresholds;
import com.confia.invoicing.domain.CaiRange;
import com.confia.invoicing.domain.CaiRangeStatus;
import com.confia.invoicing.domain.FiscalCalendar;
import com.confia.invoicing.domain.ResourceNotFoundException;
import com.confia.kernel.InstitutionId;
import com.confia.shared.audit.AuditLogWriter;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.TransactionRunner;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Registers, activates, suspends, lists and reads the CAI ranges of the institution of the actor
 * (docs/cortes/invoicing-cai-ranges.md; INV-26 and INV-27 of docs/02-modelo-de-dominio.md rest on what this keeps true).
 * The institution is the one of the actor, never a member of a request. Nothing is deleted nor edited: a range moves
 * through its life cycle and every move is audited in the same transaction.
 *
 * <p>The rules that need the other rows are the database's, so two concurrent requests cannot both win: an overlap of
 * numbers is an exclusion constraint and a second active range of the same combination is a partial unique index; the
 * adapter turns each violation into its domain error. Activating and suspending lock the row of the range ({@code SELECT
 * ... FOR UPDATE}) so two decisions on the same range take turns. A configuration write takes no {@code Idempotency-Key}
 * (the precedent of the catalog): it moves no money, and repeating it is refused by the status or the overlap.
 *
 * <p>"Today" is the day of Honduras ({@link FiscalCalendar}); the alert thresholds are a value the wiring provides.
 */
public final class ManageCaiRanges {

    /** The fields a list may be sorted by. */
    public static final Set<String> SORT_FIELDS = Set.of("issuanceDeadline", "authorizedOn", "createdAt");

    private final TransactionRunner transactionRunner;
    private final CaiRangeRepository ranges;
    private final AuditLogWriter auditLogWriter;
    private final Clock clock;
    private final AlertThresholds thresholds;

    public ManageCaiRanges(TransactionRunner transactionRunner, CaiRangeRepository ranges,
            AuditLogWriter auditLogWriter, Clock clock, AlertThresholds thresholds) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.ranges = Objects.requireNonNull(ranges, "ranges");
        this.auditLogWriter = Objects.requireNonNull(auditLogWriter, "auditLogWriter");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.thresholds = Objects.requireNonNull(thresholds, "thresholds");
    }

    /**
     * Registers a range, pending until another person activates it.
     *
     * @param documentType the lowercase code of the type
     */
    public CaiRangeView register(AuthenticatedActor actor, String requestId, String cai, String documentType,
            String establishmentCode, String emissionPointCode, long rangeFrom, long rangeTo, LocalDate authorizedOn,
            LocalDate issuanceDeadline) {
        Objects.requireNonNull(actor, "actor");
        UUID auditRequestId = InvoicingAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        InstitutionId institution = new InstitutionId(actor.institutionId());
        Instant now = clock.instant();
        LocalDate today = FiscalCalendar.today(clock);
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            CaiRange range = CaiRange.register(UUID.randomUUID(), cai, documentType, establishmentCode,
                    emissionPointCode, rangeFrom, rangeTo, authorizedOn, issuanceDeadline, actor.accountId(), now);
            ranges.insert(institution, range);
            auditLogWriter.append(InvoicingAudit.registered(actor, auditRequestId, range));
            return CaiRangeView.of(range, today, thresholds);
        });
    }

    /** Activates a pending range as a person other than its registrant, if its deadline has not passed. */
    public CaiRangeView activate(AuthenticatedActor actor, String requestId, UUID id) {
        Objects.requireNonNull(actor, "actor");
        UUID auditRequestId = InvoicingAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        InstitutionId institution = new InstitutionId(actor.institutionId());
        Instant now = clock.instant();
        LocalDate today = FiscalCalendar.today(clock);
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            CaiRange before = ranges.lockById(institution, id).orElseThrow(ResourceNotFoundException::new);
            CaiRange after = before.activate(actor.accountId(), today, now);
            ranges.update(institution, after);
            auditLogWriter.append(InvoicingAudit.activated(actor, auditRequestId, before, after));
            return CaiRangeView.of(after, today, thresholds);
        });
    }

    /** Suspends a pending or active range with the reason that was typed. */
    public CaiRangeView suspend(AuthenticatedActor actor, String requestId, UUID id, String reason) {
        Objects.requireNonNull(actor, "actor");
        UUID auditRequestId = InvoicingAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        InstitutionId institution = new InstitutionId(actor.institutionId());
        Instant now = clock.instant();
        LocalDate today = FiscalCalendar.today(clock);
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            CaiRange before = ranges.lockById(institution, id).orElseThrow(ResourceNotFoundException::new);
            CaiRange after = before.suspend(actor.accountId(), reason, now);
            ranges.update(institution, after);
            auditLogWriter.append(InvoicingAudit.suspended(actor, auditRequestId, before, after));
            return CaiRangeView.of(after, today, thresholds);
        });
    }

    /**
     * One page of the ranges.
     *
     * @param status the displayed status wanted (its lowercase code), or {@code null} for every one
     */
    public Page<CaiRangeView> list(AuthenticatedActor actor, String requestId, int page, int size, String sort,
            String status) {
        Objects.requireNonNull(actor, "actor");
        UUID auditRequestId = InvoicingAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        PageRequest request = PageRequest.of(page, size, sort, SORT_FIELDS, "issuanceDeadline", true);
        CaiRangeStatus wanted = status == null ? null : CaiRangeStatus.parse(status);
        InstitutionId institution = new InstitutionId(actor.institutionId());
        LocalDate today = FiscalCalendar.today(clock);
        return transactionRunner.executeReadOnly(actor.securityContext(auditRequestId.toString()),
                () -> ranges.list(institution, request, new CaiRangeFilter(wanted, today))
                        .map(range -> CaiRangeView.of(range, today, thresholds)));
    }

    public CaiRangeView get(AuthenticatedActor actor, String requestId, UUID id) {
        Objects.requireNonNull(actor, "actor");
        UUID auditRequestId = InvoicingAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        InstitutionId institution = new InstitutionId(actor.institutionId());
        LocalDate today = FiscalCalendar.today(clock);
        return transactionRunner.executeReadOnly(actor.securityContext(auditRequestId.toString()),
                () -> CaiRangeView.of(ranges.findById(institution, id).orElseThrow(ResourceNotFoundException::new),
                        today, thresholds));
    }
}
