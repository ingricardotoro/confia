package com.confia.payments.application;

import com.confia.charges.application.api.PayableCharges;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.InstitutionId;
import com.confia.payments.domain.CreditApplicationPlan;
import com.confia.payments.domain.CreditSource;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Reads the credit of a student and its open charges and asks the domain for the plan (docs/cortes/payments-credit-apply.md). The
 * view and the application use this one reading, so what the preview shows is what the application would do at that moment. It runs
 * inside the transaction of the caller; the application locks the sub-account of the student first and reads under that lock, the
 * view reads without it. It does no arithmetic: sums and order are those of the domain.
 */
final class CreditPlanner {

    private final CreditApplicationRepository applications;
    private final PaymentAllocationRepository allocations;
    private final PayableCharges charges;

    CreditPlanner(CreditApplicationRepository applications, PaymentAllocationRepository allocations, PayableCharges charges) {
        this.applications = Objects.requireNonNull(applications, "applications");
        this.allocations = Objects.requireNonNull(allocations, "allocations");
        this.charges = Objects.requireNonNull(charges, "charges");
    }

    /** One plan for each currency in which the student has some credit, in the order of the currencies. */
    List<CreditApplicationPlan> plans(InstitutionId institution, UUID studentId) {
        List<CreditSource> sources = applications.creditSources(institution, studentId);
        return sources.stream().map(source -> source.amount().currency()).distinct().sorted()
                .map(currency -> plan(institution, studentId, currency, sources))
                .filter(plan -> plan.available().isPositive()).toList();
    }

    /** The plan for one currency; with no credit in it, a plan with no line and nothing available. */
    CreditApplicationPlan plan(InstitutionId institution, UUID studentId, CurrencyCode currency) {
        return plan(institution, studentId, currency, applications.creditSources(institution, studentId));
    }

    private CreditApplicationPlan plan(InstitutionId institution, UUID studentId, CurrencyCode currency,
            List<CreditSource> sources) {
        List<CreditSource> ofCurrency = sources.stream().filter(source -> source.amount().currency() == currency).toList();
        return CreditApplicationPlan.of(currency, ofCurrency,
                OpenCharges.of(charges, allocations, institution, studentId, currency));
    }
}
