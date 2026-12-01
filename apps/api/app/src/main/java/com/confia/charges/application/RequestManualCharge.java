package com.confia.charges.application;

import com.confia.catalog.application.directory.PaymentConceptDirectory;
import com.confia.catalog.application.directory.PricingDirectory;
import com.confia.charges.domain.ChargeTax;
import com.confia.charges.domain.InactiveReferenceException;
import com.confia.charges.domain.InvalidChargesValueException;
import com.confia.charges.domain.ManualChargeDecision;
import com.confia.charges.domain.ManualChargeReason;
import com.confia.charges.domain.ManualChargeRequest;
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
import com.confia.students.application.directory.StudentRef;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The request for a manual charge (docs/cortes/charges-manual-charges.md): a charge outside the plan that another person approves
 * before it touches the account of the student. The request writes NOTHING in the ledger and no charge: it is a record, with the tax
 * and the total the server computed, the request key and the audit entry, all in ONE database transaction opened by the transactional
 * component, so either the request exists with its audit entry or nothing happened.
 *
 * <p>The tax is the rule of the accrual engine ({@link com.confia.charges.domain.ChargeTax#taxable}) on the base, with the rate in
 * force on the first day of the month; the browser never computes it. The student must exist in the institution of the actor and be
 * enrolled (the database repeats it), the concept must be active, and the map of posting accounts must be able to post the charge, so
 * the approval is not refused for something the request could have found out.
 *
 * <p>The {@code Idempotency-Key} is stored permanently on the request with the hash of what it asked, which includes the actor: the
 * same key and the same request answer the same request, the same key and another request is refused. The institution is the one of the
 * actor, never a member of a request.
 */
public final class RequestManualCharge {

    private final TransactionRunner transactionRunner;
    private final ManualChargeRepository manualCharges;
    private final StudentDirectory students;
    private final PricingDirectory pricing;
    private final PostingAccountRepository postingAccounts;
    private final ManualChargeViews views;
    private final AuditLogWriter auditLogWriter;
    private final Clock clock;

    public RequestManualCharge(TransactionRunner transactionRunner, ManualChargeRepository manualCharges,
            StudentDirectory students, PricingDirectory pricing, PostingAccountRepository postingAccounts,
            PaymentConceptDirectory concepts, AuditLogWriter auditLogWriter,
            Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.manualCharges = Objects.requireNonNull(manualCharges, "manualCharges");
        this.students = Objects.requireNonNull(students, "students");
        this.pricing = Objects.requireNonNull(pricing, "pricing");
        this.postingAccounts = Objects.requireNonNull(postingAccounts, "postingAccounts");
        this.views = new ManualChargeViews(students, concepts);
        this.auditLogWriter = Objects.requireNonNull(auditLogWriter, "auditLogWriter");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * What is asked: the student, the concept, the first day of the month, the base amount as a decimal string with its currency, the due
     * date and the reason.
     */
    public record Command(UUID studentId, UUID paymentConceptId, LocalDate periodStart, String amount, String currency,
            LocalDate dueOn, String reason) {

        /** The reason may name a person: it never reaches a log through this method. */
        @Override
        public String toString() {
            return "Command[studentId=" + studentId + ", paymentConceptId=" + paymentConceptId + "]";
        }
    }

    /**
     * Requests the manual charge.
     *
     * @throws com.confia.charges.domain.IdempotencyKeyRequiredException when the key is missing
     * @throws InvalidChargesValueException when a value breaks its rule (amount, currency, month, due date, reason, key)
     * @throws IdempotencyPayloadMismatchException when the key was used for another request
     * @throws ResourceNotFoundException when the student or the concept is not in the institution of the actor
     * @throws InactiveReferenceException when the student or the concept is inactive
     * @throws com.confia.charges.domain.StudentNotEnrolledException when the student has no enrollment
     * @throws com.confia.charges.domain.ManualChargeTaxUnavailableException when the rate of the concept cannot be applied
     * @throws com.confia.charges.domain.PostingAccountsIncompleteException when the map of accounts cannot post the charge
     */
    public ManualChargeView request(AuthenticatedActor actor, String requestId, String idempotencyKey, Command command) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(command, "command");
        UUID auditRequestId = ChargesAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        String key = ManualChargeSupport.key(idempotencyKey);
        if (command.studentId() == null || command.paymentConceptId() == null || command.periodStart() == null
                || command.dueOn() == null) {
            throw new InvalidChargesValueException();
        }
        Money base = baseOf(command);
        ManualChargeReason reason = ManualChargeReason.of(command.reason());
        // The hash is of the terms as the actor asked them, so a replay is the same request with the same actor.
        String hash = ManualChargeSupport.hashOf("mcr1", actor.accountId().toString(), command.studentId().toString(),
                command.paymentConceptId().toString(), command.periodStart().toString(), command.dueOn().toString(),
                base.toPlainString(), base.currency().name(), reason.text());
        InstitutionId institution = new InstitutionId(actor.institutionId());
        try {
            return attempt(actor, auditRequestId, institution, key, command, base, reason, hash);
        } catch (ManualChargeRepository.RequestKeyTakenException lostTheRace) {
            // Another request committed the same key first: the second pass finds it by key and answers a replay, or refuses it
            // as another request. A second loss is the same answer, never an internal error.
            try {
                return attempt(actor, auditRequestId, institution, key, command, base, reason, hash);
            } catch (ManualChargeRepository.RequestKeyTakenException again) {
                throw new IdempotencyPayloadMismatchException();
            }
        }
    }

    private ManualChargeView attempt(AuthenticatedActor actor, UUID auditRequestId, InstitutionId institution, String key,
            Command command, Money base, ManualChargeReason reason, String hash) {
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            Optional<ManualChargeRequest> replay = manualCharges.findRequestByKey(institution, key);
            if (replay.isPresent()) {
                return answerReplay(institution, replay.get(), hash);
            }
            StudentRef student = students.find(institution, command.studentId()).orElseThrow(ResourceNotFoundException::new);
            if (!student.active()) {
                throw new InactiveReferenceException();
            }
            PricingDirectory.ConceptTerms concept = pricing.concept(institution, command.paymentConceptId(), false)
                    .orElseThrow(ResourceNotFoundException::new);
            if (!concept.active()) {
                throw new InactiveReferenceException();
            }
            ChargeTax tax;
            ManualChargeRequest request;
            try {
                tax = ManualChargeSupport.taxOf(pricing, institution, concept, command.periodStart(), base, false);
                request = ManualChargeRequest.open(UUID.randomUUID(), command.studentId(), command.paymentConceptId(),
                        concept.category(), command.periodStart(), command.dueOn(), base, tax, reason, actor.accountId(),
                        clock.instant(), key, hash);
            } catch (InvalidMoneyAmountException overflow) {
                // The base plus its tax does not fit the range of an amount: a value of the request that breaks a rule.
                throw new InvalidChargesValueException();
            }
            ManualChargeSupport.completeMap(postingAccounts, institution, concept.category(), tax.taxable());
            manualCharges.insertRequest(institution, request);
            auditLogWriter.append(ChargesAudit.manualChargeRequested(actor, auditRequestId, request));
            return views.of(institution, request, null, clock.instant());
        });
    }

    private ManualChargeView answerReplay(InstitutionId institution, ManualChargeRequest existing, String hash) {
        if (!existing.answers(hash)) {
            throw new IdempotencyPayloadMismatchException();
        }
        Optional<ManualChargeDecision> decision = manualCharges.findDecision(institution,
                existing.id());
        return views.of(institution, existing, decision.orElse(null), clock.instant());
    }

    /** The base as the server reads it: a decimal string and an ISO code of a currency the kernel knows; anything else is refused. */
    private static Money baseOf(Command command) {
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
