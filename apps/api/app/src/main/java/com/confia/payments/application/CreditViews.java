package com.confia.payments.application;

import com.confia.charges.application.api.PayableCharges;
import com.confia.charges.application.api.PayableCharges.ChargeLabel;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.payments.domain.CreditApplication;
import com.confia.payments.domain.CreditApplicationPlan;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * What the credit balance of a student looks like to a reader: the credit per currency with the charges that would receive it, and
 * the applications already made. The amounts are those the domain computed, unrounded and exact; the web layer rounds them for
 * presentation. A charge is shown with its concept, period and due date, read in one query for the whole answer.
 */
public final class CreditViews {

    private final PayableCharges charges;

    CreditViews(PayableCharges charges) {
        this.charges = Objects.requireNonNull(charges, "charges");
    }

    /** One charge that receives, or received, part of a payment. */
    public record LineView(UUID paymentId, UUID chargeId, Money amount, ChargeLabel charge) {
    }

    /**
     * The credit of one currency: what is available, how much of it open charges can receive now, what would stay as credit and
     * which payment would pay which charge.
     */
    public record CurrencyCredit(CurrencyCode currency, Money available, Money applicable, Money remaining,
            List<LineView> preview) {
    }

    /** The credit of a student, only the currencies in which it has some. */
    public record StudentCredit(UUID studentId, List<CurrencyCredit> credits) {
    }

    /** An application that was made, with the allocations it created. */
    public record CreditApplicationView(UUID id, UUID studentId, Money amount, UUID appliedBy, Instant appliedAt,
            List<LineView> lines) {
    }

    CurrencyCredit currency(InstitutionId institution, CreditApplicationPlan plan) {
        Map<UUID, ChargeLabel> labels = labels(institution, plan.lines().stream().map(CreditApplicationPlan.Line::chargeId).toList());
        List<LineView> preview = plan.lines().stream()
                .map(line -> new LineView(line.paymentId(), line.chargeId(), line.amount(), labels.get(line.chargeId())))
                .toList();
        return new CurrencyCredit(plan.currency(), plan.available(), plan.applied(), plan.remaining(), preview);
    }

    List<CreditApplicationView> applications(InstitutionId institution, List<CreditApplication> applications) {
        Map<UUID, ChargeLabel> labels = labels(institution, applications.stream()
                .flatMap(application -> application.lines().stream()).map(CreditApplication.Line::chargeId).distinct().toList());
        return applications.stream().map(application -> view(application, labels)).toList();
    }

    CreditApplicationView application(InstitutionId institution, CreditApplication application) {
        return applications(institution, List.of(application)).get(0);
    }

    private static CreditApplicationView view(CreditApplication application, Map<UUID, ChargeLabel> labels) {
        List<LineView> lines = application.lines().stream()
                .map(line -> new LineView(line.paymentId(), line.chargeId(), line.amount(), labels.get(line.chargeId())))
                .toList();
        return new CreditApplicationView(application.id(), application.studentId(), application.amount(),
                application.appliedBy(), application.appliedAt(), lines);
    }

    private Map<UUID, ChargeLabel> labels(InstitutionId institution, Collection<UUID> chargeIds) {
        return chargeIds.isEmpty() ? Map.of() : charges.chargeLabels(institution, chargeIds);
    }
}
