package com.confia.charges.application;

import com.confia.catalog.application.directory.PaymentConceptDirectory;
import com.confia.charges.application.ManualChargeRepository.ManualChargeFile;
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
 * The requests for a manual charge, so that the inbox can list them and the detail can show one with its decision (docs/cortes/
 * charges-manual-charges.md). Reads only, in a read-only transaction of the institution of the actor: a request of another
 * institution looks the same as one that does not exist. The status of each request is derived here, at the instant of the clock, from
 * its decision and from the 72 hours.
 */
public final class ViewManualCharges {

    private final TransactionRunner transactionRunner;
    private final ManualChargeRepository manualCharges;
    private final ManualChargeViews views;
    private final Clock clock;

    public ViewManualCharges(TransactionRunner transactionRunner, ManualChargeRepository manualCharges,
            StudentDirectory students, PaymentConceptDirectory concepts, Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.manualCharges = Objects.requireNonNull(manualCharges, "manualCharges");
        this.views = new ManualChargeViews(students, concepts);
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** One page of the requests of the institution, narrowed by status and student, newest first unless the sort says otherwise. */
    public Page<ManualChargeView> list(AuthenticatedActor actor, String requestId, ManualChargeFilter filter,
            PageRequest page) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(filter, "filter");
        Objects.requireNonNull(page, "page");
        InstitutionId institution = new InstitutionId(actor.institutionId());
        return transactionRunner.executeReadOnly(actor.securityContext(ChargesAudit.requestId(requestId).toString()), () -> {
            Instant now = clock.instant();
            Page<ManualChargeFile> found = manualCharges.list(institution, filter, page, now);
            List<ManualChargeView> shown = views.views(institution, found.items(), now);
            return new Page<>(shown, found.total(), found.page(), found.size());
        });
    }

    /** The request with its decision. */
    public ManualChargeView get(AuthenticatedActor actor, String requestId, UUID manualChargeId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(manualChargeId, "manualChargeId");
        InstitutionId institution = new InstitutionId(actor.institutionId());
        return transactionRunner.executeReadOnly(actor.securityContext(ChargesAudit.requestId(requestId).toString()), () -> {
            ManualChargeFile file = manualCharges.find(institution, manualChargeId).orElseThrow(ResourceNotFoundException::new);
            return views.of(institution, file.request(), file.decision(), clock.instant());
        });
    }
}
