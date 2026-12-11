package com.confia.payments.domain;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.CurrencyMismatchException;
import com.confia.kernel.Money;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * How the credit balance of a student, in one currency, is applied to the open charges (docs/cortes/payments-credit-apply.md). The
 * payments give oldest first (day received, then moment registered, then identifier), and each one is spread over the charges with
 * {@link AllocationPlan}, so the charges receive in the very order of a registration: due date, start of the period, concept and
 * identifier. A charge receives at most what is pending on it, a payment gives at most what it has left, and a payment is never
 * applied twice to the same charge. What does not fit stays as credit ({@link #remaining()}); nothing is rounded because nothing
 * divides, every sum is that of {@link Money}.
 *
 * @param lines which payment pays which charge and how much, in the order they are written
 * @param available the credit of the currency: the sum of what each payment has left
 * @param applied the sum of the lines
 */
public record CreditApplicationPlan(CurrencyCode currency, List<Line> lines, Money available, Money applied) {

    /** The part of one payment that goes to one charge. */
    public record Line(UUID paymentId, UUID chargeId, Money amount) {

        public Line {
            Objects.requireNonNull(paymentId, "paymentId");
            Objects.requireNonNull(chargeId, "chargeId");
            Objects.requireNonNull(amount, "amount");
        }
    }

    private static final Comparator<CreditSource> ORDER = Comparator.comparing(CreditSource::receivedOn)
            .thenComparing(CreditSource::registeredAt)
            .thenComparing(CreditSource::paymentId);

    public CreditApplicationPlan {
        Objects.requireNonNull(currency, "currency");
        lines = List.copyOf(lines);
        Objects.requireNonNull(available, "available");
        Objects.requireNonNull(applied, "applied");
    }

    /**
     * The plan for the credit of {@code sources} over {@code open}.
     *
     * @throws com.confia.kernel.CurrencyMismatchException when a payment or a charge is in another currency
     */
    public static CreditApplicationPlan of(CurrencyCode currency, List<CreditSource> sources, List<OpenCharge> open) {
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(sources, "sources");
        Objects.requireNonNull(open, "open");
        Money zero = Money.zero(currency);
        Money available = zero;
        for (CreditSource source : sources) {
            available = available.add(source.remaining());
        }
        for (OpenCharge charge : open) {
            if (charge.total().currency() != currency) {
                throw new CurrencyMismatchException(currency, charge.total().currency());
            }
        }
        List<OpenCharge> charges = new ArrayList<>(open);
        List<Line> lines = new ArrayList<>();
        Money applied = zero;
        for (CreditSource source : sources.stream().sorted(ORDER).toList()) {
            Money left = source.remaining();
            if (!left.isPositive()) {
                continue;
            }
            List<OpenCharge> offered = charges.stream().filter(c -> !source.chargesServed().contains(c.chargeId())).toList();
            AllocationPlan plan = AllocationPlan.of(left, offered);
            for (AllocationPlan.Line line : plan.lines()) {
                lines.add(new Line(source.paymentId(), line.chargeId(), line.amount()));
                applied = applied.add(line.amount());
                charges.replaceAll(c -> c.chargeId().equals(line.chargeId()) ? covered(c, line.amount()) : c);
            }
        }
        return new CreditApplicationPlan(currency, lines, available, applied);
    }

    /** The credit that stays after the lines: what no open charge could receive. */
    public Money remaining() {
        return available.subtract(applied);
    }

    private static OpenCharge covered(OpenCharge charge, Money amount) {
        return new OpenCharge(charge.chargeId(), charge.paymentConceptId(), charge.conceptCode(), charge.periodStart(),
                charge.dueOn(), charge.total(), charge.allocated().add(amount), charge.adjusted());
    }
}
