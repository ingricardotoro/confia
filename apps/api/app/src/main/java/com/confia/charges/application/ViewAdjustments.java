package com.confia.charges.application;

import com.confia.catalog.application.directory.PaymentConceptDirectory;
import com.confia.charges.application.AdjustmentRepository.AdjustmentFile;
import com.confia.charges.domain.ResourceNotFoundException;
import com.confia.kernel.InstitutionId;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.TransactionRunner;
import com.confia.students.application.directory.StudentDirectory;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * The requests for an adjustment, so that the inbox can list them and the detail can show one with its decision. Reads only, in a
 * read-only transaction of the institution of the actor: a request of another institution looks the same as one that does not exist.
 * The status of each request is derived here, at the instant of the clock, from its decision and from the 72 hours.
 */
public final class ViewAdjustments {

    private final TransactionRunner transactionRunner;
    private final AdjustmentRepository adjustments;
    private final AdjustmentViews views;
    private final Clock clock;

    public ViewAdjustments(TransactionRunner transactionRunner, AdjustmentRepository adjustments, ChargeRepository charges,
            StudentDirectory students, PaymentConceptDirectory concepts, Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.adjustments = Objects.requireNonNull(adjustments, "adjustments");
        this.views = new AdjustmentViews(students, concepts, charges);
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** One page of the requests of the institution, narrowed by status and student, newest first unless the sort says otherwise. */
    public Page<AdjustmentView> list(AuthenticatedActor actor, String requestId, AdjustmentFilter filter, PageRequest page) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(filter, "filter");
        Objects.requireNonNull(page, "page");
        InstitutionId institution = new InstitutionId(actor.institutionId());
        return transactionRunner.executeReadOnly(actor.securityContext(ChargesAudit.requestId(requestId).toString()), () -> {
            Instant now = clock.instant();
            Page<AdjustmentFile> found = adjustments.list(institution, filter, page, now);
            List<AdjustmentView> shown = views.views(institution, found.items(), now);
            return new Page<>(shown, found.total(), found.page(), found.size());
        });
    }

    /** The request with its decision. */
    public AdjustmentView get(AuthenticatedActor actor, String requestId, UUID adjustmentId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(adjustmentId, "adjustmentId");
        InstitutionId institution = new InstitutionId(actor.institutionId());
        return transactionRunner.executeReadOnly(actor.securityContext(ChargesAudit.requestId(requestId).toString()), () -> {
            AdjustmentFile file = adjustments.find(institution, adjustmentId).orElseThrow(ResourceNotFoundException::new);
            return views.of(institution, file.request(), file.decision(), clock.instant());
        });
    }
}
