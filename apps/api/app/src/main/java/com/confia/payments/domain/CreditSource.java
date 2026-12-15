package com.confia.payments.domain;

import com.confia.kernel.Money;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * A confirmed payment as a source of credit (docs/cortes/payments-credit-apply.md): what it amounted to, what its allocations
 * already covered, what the refunds approved and not cancelled hold of it (docs/cortes/payments-credit-refund.md) and the charges
 * that already hold an allocation of it. What is left, {@link #remaining()}, is the part of the payment that stayed in the
 * receivable of the student as a credit balance and that nothing reserves; it is derived every time and never stored (rule 4 of
 * CLAUDE.md). The allocations of a reversed payment never reach this class, because a reversed payment is not a source.
 *
 * @param reserved what the lines of the refunds approved and not cancelled hold of the payment: it is no longer available to apply,
 *        to transfer or to refund again
 * @param chargesServed the charges that already have an allocation of this payment: the database keeps one allocation per payment
 *        and charge, so the plan never offers one of them again
 */
public record CreditSource(UUID paymentId, LocalDate receivedOn, Instant registeredAt, Money amount, Money allocated,
        Money reserved, Set<UUID> chargesServed) {

    /** The order in which payments give: day received, then moment registered, then identifier. */
    public static final Comparator<CreditSource> OLDEST_FIRST = Comparator.comparing(CreditSource::receivedOn)
            .thenComparing(CreditSource::registeredAt)
            .thenComparing(CreditSource::paymentId);

    public CreditSource {
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(receivedOn, "receivedOn");
        Objects.requireNonNull(registeredAt, "registeredAt");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(allocated, "allocated");
        Objects.requireNonNull(reserved, "reserved");
        chargesServed = Set.copyOf(chargesServed);
        if (allocated.isNegative() || reserved.isNegative() || allocated.add(reserved).compareTo(amount) > 0) {
            throw new InvalidPaymentsValueException();
        }
    }

    /** A payment that no refund reserves anything of. */
    public CreditSource(UUID paymentId, LocalDate receivedOn, Instant registeredAt, Money amount, Money allocated,
            Set<UUID> chargesServed) {
        this(paymentId, receivedOn, registeredAt, amount, allocated, Money.zero(amount.currency()), chargesServed);
    }

    /** What is left of the payment after its allocations and what the refunds hold of it. */
    public Money remaining() {
        return amount.subtract(allocated).subtract(reserved);
    }
}
