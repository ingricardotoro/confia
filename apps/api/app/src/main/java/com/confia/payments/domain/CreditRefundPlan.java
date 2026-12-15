package com.confia.payments.domain;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.CurrencyMismatchException;
import com.confia.kernel.Money;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Which part of which payment an amount of the credit balance of a student reserves for a refund
 * (docs/cortes/payments-credit-refund.md). The payments give oldest first, in the order of {@link CreditSource#OLDEST_FIRST}, and a
 * payment gives at most what it has left after its allocations and after what other refunds hold of it. The plan covers EXACTLY the
 * amount asked: when the credit that nothing reserves is less than the amount, there is no plan ({@link
 * RefundExceedsAvailableException}). Nothing is rounded because nothing divides, every sum is that of {@link Money}.
 *
 * @param lines which payment gives how much, in the order they are written
 * @param amount the amount asked, equal to the sum of the lines
 * @param available the credit of the student in the currency that nothing reserves: the sum of what each payment has left
 */
public record CreditRefundPlan(CurrencyCode currency, List<CreditRefundLine> lines, Money amount, Money available) {

    public CreditRefundPlan {
        Objects.requireNonNull(currency, "currency");
        lines = List.copyOf(lines);
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(available, "available");
    }

    /**
     * The plan that reserves {@code amount} of the credit of {@code sources}.
     *
     * @throws InvalidPaymentsValueException when the amount is not positive
     * @throws CurrencyMismatchException when the amount or a payment is in another currency
     * @throws RefundExceedsAvailableException when the credit that nothing reserves is less than the amount
     */
    public static CreditRefundPlan of(Money amount, List<CreditSource> sources) {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(sources, "sources");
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
        if (amount.compareTo(available) > 0) {
            throw new RefundExceedsAvailableException();
        }
        List<CreditRefundLine> lines = new ArrayList<>();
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
            lines.add(new CreditRefundLine(source.paymentId(), gives));
            toPlace = toPlace.subtract(gives);
        }
        return new CreditRefundPlan(currency, lines, amount, available);
    }
}
