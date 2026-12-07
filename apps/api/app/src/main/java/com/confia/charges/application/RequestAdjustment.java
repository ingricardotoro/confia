package com.confia.charges.application;

import com.confia.catalog.application.directory.PaymentConceptDirectory;
import com.confia.charges.application.api.ChargePayments;
import com.confia.charges.domain.AdjustableCharge;
import com.confia.charges.domain.AdjustmentDecision;
import com.confia.charges.domain.AdjustmentRequest;
import com.confia.charges.domain.InvalidChargesValueException;
import com.confia.charges.domain.ManualChargeReason;
import com.confia.charges.domain.ResourceNotFoundException;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.InvalidMoneyAmountException;
import com.confia.kernel.Money;
import com.confia.shared.audit.AuditLogWriter;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.IdempotencyPayloadMismatchException;
import com.confia.shared.security.TransactionRunner;
import com.confia.students.application.directory.StudentDirectory;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The request for an adjustment in favor of the student on one charge (docs/cortes/charges-adjustments.md): the charge, an amount and a
 * reason, which another person approves before it touches the ledger. The request writes NOTHING in the ledger and does not touch the
 * charge: it is a record, with the request key and the audit entry, all in ONE database transaction opened by the transactional
 * component. The amount must not exceed what is outstanding on the charge at the request (the total minus the payments and the
 * approved adjustments); the approval checks it again under the lock of the student sub-account.
 *
 * <p>The {@code Idempotency-Key} is stored permanently on the request with the hash of what it asked, which includes the actor. The
 * institution is the one of the actor: a charge of another institution looks the same as one that does not exist.
 */
public final class RequestAdjustment {

    private final TransactionRunner transactionRunner;
    private final AdjustmentRepository adjustments;
    private final ChargeRepository charges;
    private final ChargePayments payments;
    private final AdjustmentViews views;
    private final AuditLogWriter auditLogWriter;
    private final Clock clock;

    public RequestAdjustment(TransactionRunner transactionRunner, AdjustmentRepository adjustments, ChargeRepository charges,
            ChargePayments payments, StudentDirectory students, PaymentConceptDirectory concepts,
            AuditLogWriter auditLogWriter, Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.adjustments = Objects.requireNonNull(adjustments, "adjustments");
        this.charges = Objects.requireNonNull(charges, "charges");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.views = new AdjustmentViews(students, concepts, charges);
        this.auditLogWriter = Objects.requireNonNull(auditLogWriter, "auditLogWriter");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** What is asked: the charge, the amount as a decimal string with its currency, and the reason. */
    public record Command(UUID chargeId, String amount, String currency, String reason) {

        /** The reason may name a person: it never reaches a log through this method. */
        @Override
        public String toString() {
            return "Command[chargeId=" + chargeId + "]";
        }
    }

    /**
     * Requests the adjustment.
     *
     * @throws com.confia.charges.domain.IdempotencyKeyRequiredException when the key is missing
     * @throws InvalidChargesValueException when a value breaks its rule (amount, currency, reason, key)
     * @throws IdempotencyPayloadMismatchException when the key was used for another request
     * @throws ResourceNotFoundException when the charge is not in the institution of the actor
     * @throws com.confia.charges.domain.ChargeNotAdjustableException when the charge is voided
     * @throws com.confia.charges.domain.AdjustmentExceedsBalanceException when the amount is above what is outstanding
     */
    public AdjustmentView request(AuthenticatedActor actor, String requestId, String idempotencyKey, Command command) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(command, "command");
        UUID auditRequestId = ChargesAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        String key = ManualChargeSupport.key(idempotencyKey);
        if (command.chargeId() == null) {
            throw new InvalidChargesValueException();
        }
        Money amount = amountOf(command);
        ManualChargeReason reason = ManualChargeReason.of(command.reason());
        String hash = ManualChargeSupport.hashOf("adr1", actor.accountId().toString(), command.chargeId().toString(),
                amount.toPlainString(), amount.currency().name(), reason.text());
        InstitutionId institution = new InstitutionId(actor.institutionId());
        try {
            return attempt(actor, auditRequestId, institution, key, command.chargeId(), amount, reason, hash);
        } catch (AdjustmentRepository.RequestKeyTakenException lostTheRace) {
            // Another request committed the same key first: the second pass finds it by key and answers a replay, or refuses it
            // as another request. A second loss is the same answer, never an internal error.
            try {
                return attempt(actor, auditRequestId, institution, key, command.chargeId(), amount, reason, hash);
            } catch (AdjustmentRepository.RequestKeyTakenException again) {
                throw new IdempotencyPayloadMismatchException();
            }
        }
    }

    private AdjustmentView attempt(AuthenticatedActor actor, UUID auditRequestId, InstitutionId institution, String key,
            UUID chargeId, Money amount, ManualChargeReason reason, String hash) {
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            Optional<AdjustmentRequest> replay = adjustments.findRequestByKey(institution, key);
            if (replay.isPresent()) {
                return answerReplay(institution, replay.get(), hash);
            }
            AdjustableCharge charge = charges.findAdjustable(institution, chargeId)
                    .orElseThrow(ResourceNotFoundException::new).charge();
            AdjustmentRequest request = AdjustmentRequest.open(UUID.randomUUID(), charge,
                    AdjustmentSupport.balanceOf(charges, payments, institution, charge), amount, reason, actor.accountId(),
                    clock.instant(), key, hash);
            adjustments.insertRequest(institution, request);
            auditLogWriter.append(ChargesAudit.adjustmentRequested(actor, auditRequestId, request));
            return views.of(institution, request, null, clock.instant());
        });
    }

    private AdjustmentView answerReplay(InstitutionId institution, AdjustmentRequest existing, String hash) {
        if (!existing.answers(hash)) {
            throw new IdempotencyPayloadMismatchException();
        }
        AdjustmentDecision decision = adjustments.findDecision(institution, existing.id()).orElse(null);
        return views.of(institution, existing, decision, clock.instant());
    }

    /** The amount as the server reads it: a decimal string and an ISO code of a currency the kernel knows; anything else is refused. */
    private static Money amountOf(Command command) {
        if (command.amount() == null || command.currency() == null) {
            throw new InvalidChargesValueException();
        }
        try {
            return Money.of(command.amount(), CurrencyCode.valueOf(command.currency()));
        } catch (IllegalArgumentException | InvalidMoneyAmountException e) {
            throw new InvalidChargesValueException();
        }
    }
}
