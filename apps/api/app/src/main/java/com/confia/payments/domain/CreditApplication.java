package com.confia.payments.domain;

import com.confia.kernel.Money;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * One application of the credit balance of a student to its open charges, made by a person (docs/cortes/payments-credit-apply.md).
 * It is the record of who asked, when and with which key, and it names the allocations it created, one per line: the allocations
 * are the same insert-only rows a registration creates, so the limits of a charge and of a payment (INV-17, INV-18) are the ones
 * the database already keeps. Born once, never edited or deleted; no entry is posted in the ledger because the credit is already
 * the negative balance of the student receivable.
 *
 * @param amount the total applied: the sum of the lines
 */
public record CreditApplication(UUID id, UUID studentId, Money amount, UUID appliedBy, Instant appliedAt, String requestKey,
        String requestHash, List<Line> lines) {

    /** The allocation created for one payment and one charge. */
    public record Line(UUID allocationId, UUID paymentId, UUID chargeId, Money amount) {

        public Line {
            Objects.requireNonNull(allocationId, "allocationId");
            Objects.requireNonNull(paymentId, "paymentId");
            Objects.requireNonNull(chargeId, "chargeId");
            Objects.requireNonNull(amount, "amount");
            if (!amount.isPositive()) {
                throw new InvalidPaymentsValueException();
            }
        }
    }

    public CreditApplication {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(studentId, "studentId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(appliedBy, "appliedBy");
        Objects.requireNonNull(appliedAt, "appliedAt");
        // The database keeps microseconds: the answer to the request and the answer to its replay must be the same instant.
        appliedAt = appliedAt.truncatedTo(ChronoUnit.MICROS);
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(requestHash, "requestHash");
        lines = List.copyOf(lines);
        if (!amount.isPositive() || lines.isEmpty()) {
            throw new InvalidPaymentsValueException();
        }
        Money sum = Money.zero(amount.currency());
        for (Line line : lines) {
            sum = sum.add(line.amount());
        }
        if (!sum.equals(amount)) {
            throw new InvalidPaymentsValueException();
        }
    }

    /**
     * Applies the plan: one allocation per line, all of them stamped {@code now}.
     *
     * @throws NothingToApplyException when the plan has no line, because there is no credit or no charge to receive it
     */
    public static CreditApplication of(UUID id, UUID studentId, CreditApplicationPlan plan, UUID appliedBy, Instant now,
            String requestKey, String requestHash) {
        Objects.requireNonNull(plan, "plan");
        if (plan.lines().isEmpty()) {
            throw new NothingToApplyException();
        }
        List<Line> lines = plan.lines().stream()
                .map(line -> new Line(UUID.randomUUID(), line.paymentId(), line.chargeId(), line.amount())).toList();
        return new CreditApplication(id, studentId, plan.applied(), appliedBy, now, requestKey, requestHash, lines);
    }

    /** The allocations this application writes, in the order of its lines. */
    public List<PaymentAllocation> allocations() {
        return lines.stream()
                .map(line -> new PaymentAllocation(line.allocationId(), line.paymentId(), line.chargeId(), line.amount(),
                        appliedAt))
                .toList();
    }

    public boolean answers(String hash) {
        return requestHash.equals(hash);
    }
}
