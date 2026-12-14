package com.confia.payments.domain;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.CurrencyMismatchException;
import com.confia.kernel.Money;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * How an amount of the credit balance of a student pays the open charges of a sibling (docs/cortes/payments-credit-transfer.md). The
 * payments of the source student give oldest first, as in {@link CreditApplicationPlan}, each one spread over the charges of the
 * sibling with {@link AllocationPlan}, so the charges receive in the very order of a registration: due date, start of the period,
 * concept and identifier. A charge receives at most what is pending on it, a payment gives at most what it has left, and a payment is
 * never applied twice to the same charge. The plan covers EXACTLY the amount asked: when the credit of the source, or the debt of the
 * sibling, or what the pairs still allowed can place, is less than the amount, there is no plan ({@link
 * TransferExceedsAvailableException}); the sibling is never left with a credit balance by a transfer. Nothing is rounded because
 * nothing divides, every sum is that of {@link Money}.
 *
 * @param lines which payment of the source pays which charge of the sibling and how much, in the order they are written
 * @param amount the amount asked, equal to the sum of the lines
 * @param available the credit of the source in the currency: the sum of what each payment has left
 * @param debt what the sibling owes in the currency: the sum of what is pending on its open charges
 */
public record CreditTransferPlan(CurrencyCode currency, List<Line> lines, Money amount, Money available, Money debt) {

    /** The part of one payment of the source that goes to one charge of the sibling. */
    public record Line(UUID paymentId, UUID chargeId, Money amount) {

        public Line {
            Objects.requireNonNull(paymentId, "paymentId");
            Objects.requireNonNull(chargeId, "chargeId");
            Objects.requireNonNull(amount, "amount");
        }
    }

    public CreditTransferPlan {
        Objects.requireNonNull(currency, "currency");
        lines = List.copyOf(lines);
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(available, "available");
        Objects.requireNonNull(debt, "debt");
    }

    /**
     * The plan that moves {@code amount} of the credit of {@code sources} to the open charges {@code open} of the sibling.
     *
     * @throws InvalidPaymentsValueException when the amount is not positive
     * @throws CurrencyMismatchException when the amount, a payment or a charge is in another currency
     * @throws TransferExceedsAvailableException when the credit of the source or the debt of the sibling is less than the amount
     */
    public static CreditTransferPlan of(Money amount, List<CreditSource> sources, List<OpenCharge> open) {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(sources, "sources");
        Objects.requireNonNull(open, "open");
        CurrencyCode currency = amount.currency();
        if (!amount.isPositive()) {
            throw new InvalidPaymentsValueException();
        }
        Money available = Money.zero(currency);
        for (CreditSource source : sources) {
            if (source.amount().currency() != currency) {
                throw new CurrencyMismatchException(currency, source.amount().currency());
            }
            available = available.add(source.remaining());
        }
        for (OpenCharge charge : open) {
            if (charge.total().currency() != currency) {
                throw new CurrencyMismatchException(currency, charge.total().currency());
            }
        }
        Money debt = OpenCharge.pendingTotal(currency, open);
        if (amount.compareTo(available) > 0 || amount.compareTo(debt) > 0) {
            throw new TransferExceedsAvailableException();
        }
        List<OpenCharge> charges = new ArrayList<>(open);
        List<Line> lines = new ArrayList<>();
        Money toPlace = amount;
        for (CreditSource source : sources.stream().sorted(CreditSource.OLDEST_FIRST).toList()) {
            if (toPlace.isZero()) {
                break;
            }
            Money left = source.remaining();
            Money gives = left.compareTo(toPlace) < 0 ? left : toPlace;
            if (!gives.isPositive()) {
                continue;
            }
            List<OpenCharge> offered = charges.stream().filter(c -> !source.chargesServed().contains(c.chargeId())).toList();
            for (AllocationPlan.Line line : AllocationPlan.of(gives, offered).lines()) {
                lines.add(new Line(source.paymentId(), line.chargeId(), line.amount()));
                toPlace = toPlace.subtract(line.amount());
                charges.replaceAll(c -> c.chargeId().equals(line.chargeId()) ? c.covering(line.amount()) : c);
            }
        }
        if (toPlace.isPositive()) {
            // The pairs that the database still allows (a payment pays a charge once) cannot place the whole amount.
            throw new TransferExceedsAvailableException();
        }
        return new CreditTransferPlan(currency, lines, amount, available, debt);
    }

    /** The allocations this plan writes, one per line, in the order of the lines, all stamped {@code now}. */
    public List<PaymentAllocation> allocations(Instant now) {
        return lines.stream()
                .map(line -> new PaymentAllocation(UUID.randomUUID(), line.paymentId(), line.chargeId(), line.amount(), now))
                .toList();
    }
}
