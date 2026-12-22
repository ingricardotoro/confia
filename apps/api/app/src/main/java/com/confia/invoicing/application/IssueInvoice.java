package com.confia.invoicing.application;

import com.confia.charges.application.api.ChargeFiscalSnapshots;
import com.confia.charges.application.api.ChargeFiscalSnapshots.ChargeFiscalSnapshot;
import com.confia.guardians.application.billing.GuardianBillingDirectory;
import com.confia.guardians.application.billing.GuardianBillingDirectory.BillingIdentity;
import com.confia.invoicing.domain.CaiRange;
import com.confia.invoicing.domain.CaiRangeAllocation;
import com.confia.invoicing.domain.DocumentIssuer;
import com.confia.invoicing.domain.DocumentReceiver;
import com.confia.invoicing.domain.FiscalCalendar;
import com.confia.invoicing.domain.FiscalDocument;
import com.confia.invoicing.domain.FiscalDocumentType;
import com.confia.invoicing.domain.InvoiceReceiverMissingException;
import com.confia.invoicing.domain.InvoiceSourceLine;
import com.confia.invoicing.domain.NoActiveCaiRangeException;
import com.confia.invoicing.domain.PaymentAlreadyInvoicedException;
import com.confia.invoicing.domain.PaymentNotInvoiceableException;
import com.confia.invoicing.domain.PaymentNothingToInvoiceException;
import com.confia.invoicing.domain.ResourceNotFoundException;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.organization.application.directory.InstitutionIdentityDirectory;
import com.confia.organization.application.directory.InstitutionIdentityDirectory.InstitutionIdentity;
import com.confia.payments.application.api.InvoiceablePayments;
import com.confia.payments.application.api.InvoiceablePayments.Allocation;
import com.confia.payments.application.api.InvoiceablePayments.PaymentFacts;
import com.confia.shared.audit.AuditLogWriter;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.IdempotencyPayloadMismatchException;
import com.confia.shared.security.TransactionRunner;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The issuance of the invoice of a confirmed payment (docs/cortes/invoicing-invoice-issuance.md; INV-25 to INV-27 and INV-30 of
 * docs/02-modelo-de-dominio.md; CLAUDE.md rule 8), in ONE database transaction opened by the transactional component at its default
 * isolation, {@code READ COMMITTED}, with row locks (owner decision of 2026-12-21, dated note of ADR-0010): under {@code SERIALIZABLE}
 * every waiter on the lock of the range fails with {@code 40001} when the holder commits, so a burst exhausts the bounded retry; here
 * a waiter re-reads the committed row once the lock is released. The component still retries a deadlock. Either everything happens or
 * nothing does.
 *
 * <p>Lock order, always the same: the payment row, then the range row; the reversal of a payment locks the payment too (after the
 * ledger account, which issuance never takes), so there is no inversion. Every decision is read after its lock: the status of the
 * payment, the invoice it may already have and the key (after the payment lock), and the counter, status and deadline of the range
 * (the row returned by the locking read of the range). The V52 guards remain the database backstop.
 *
 * <p>Order, inside the transaction: (1) the request key is looked up and a replay is answered; (2) the payment is read and its row
 * locked {@code FOR UPDATE}, which is also the lock the reversal of a payment takes, so an issuance and a reversal take turns; (3)
 * under that lock the key is read again and the payment is refused when it already has an invoice (with another key), is not
 * confirmed or was applied to no charge; (4) the lines, the receiver and the issuer are read through the public API of the modules
 * that own them; (5) the row of the range of the establishment and the emission point is locked {@code FOR UPDATE}, the next
 * correlative is taken by the domain ({@link CaiRange#allocate}, with today's day in Honduras) and the counter is written FIRST; (6)
 * the document is built, hashed and inserted with its lines, so the counter never moves without its document (the database refuses a
 * document whose number is not the counter, and a counter ahead of the documents blocks the range); (7) the issuance is audited. A
 * number is taken from the locked counter, never with {@code MAX(...) + 1}: if the transaction rolls back the number is not consumed
 * and no gap is left. Nothing is posted in the ledger: the tax was booked when the charge accrued.
 *
 * <p>The body can run twice (retry) and produces no effect outside the transaction. The {@code Idempotency-Key} is stored
 * permanently on the document with the hash of what it asked, which includes the actor: the same key and the same request answer
 * the same invoice, the same key and another request is refused, and another key for a payment that has an invoice is refused with
 * {@code payment-already-invoiced}. The institution and the person who issues are the ones of the actor, never a member of a request.
 *
 * <p>PENDING VALIDATION WITH THE ACCOUNTANT (risk R02): the receiver, the proration of a charge paid in part, the number format and
 * the legends; see the slice note.
 */
public final class IssueInvoice {

    private final TransactionRunner transactionRunner;
    private final CaiRangeRepository ranges;
    private final FiscalDocumentRepository documents;
    private final InvoiceablePayments payments;
    private final ChargeFiscalSnapshots charges;
    private final GuardianBillingDirectory guardians;
    private final InstitutionIdentityDirectory institutions;
    private final ReceiverRtnProtector rtnProtector;
    private final ContentHasher hasher;
    private final AuditLogWriter auditLogWriter;
    private final Clock clock;

    public IssueInvoice(TransactionRunner transactionRunner, CaiRangeRepository ranges, FiscalDocumentRepository documents,
            InvoiceablePayments payments, ChargeFiscalSnapshots charges, GuardianBillingDirectory guardians,
            InstitutionIdentityDirectory institutions, ReceiverRtnProtector rtnProtector, ContentHasher hasher,
            AuditLogWriter auditLogWriter, Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.ranges = Objects.requireNonNull(ranges, "ranges");
        this.documents = Objects.requireNonNull(documents, "documents");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.charges = Objects.requireNonNull(charges, "charges");
        this.guardians = Objects.requireNonNull(guardians, "guardians");
        this.institutions = Objects.requireNonNull(institutions, "institutions");
        this.rtnProtector = Objects.requireNonNull(rtnProtector, "rtnProtector");
        this.hasher = Objects.requireNonNull(hasher, "hasher");
        this.auditLogWriter = Objects.requireNonNull(auditLogWriter, "auditLogWriter");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Issues the invoice of the payment, or answers the one this request already issued.
     *
     * @param establishmentCode the establishment of the range that numbers the invoice
     * @param emissionPointCode the emission point of that range
     * @throws com.confia.invoicing.domain.IdempotencyKeyRequiredException when the key is missing
     * @throws IdempotencyPayloadMismatchException when the key was used for another request
     * @throws ResourceNotFoundException when the payment is not in the institution of the actor or out of its reach
     * @throws PaymentAlreadyInvoicedException when the payment has an invoice that another key issued
     * @throws PaymentNotInvoiceableException when the payment is not confirmed
     * @throws PaymentNothingToInvoiceException when the payment was applied to no charge
     * @throws InvoiceReceiverMissingException when there is nobody to issue the invoice to
     * @throws NoActiveCaiRangeException when the establishment and the emission point have no active range
     * @throws com.confia.invoicing.domain.CaiRangeExhaustedException when the range has no numbers left
     * @throws com.confia.invoicing.domain.CaiRangeDeadlinePassedException when today in Honduras is after its deadline
     */
    public InvoiceView issue(AuthenticatedActor actor, String requestId, String idempotencyKey, UUID paymentId,
            String establishmentCode, String emissionPointCode) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(establishmentCode, "establishmentCode");
        Objects.requireNonNull(emissionPointCode, "emissionPointCode");
        UUID auditRequestId = InvoiceRequests.requestId(Objects.requireNonNull(requestId, "requestId"));
        String key = InvoiceRequests.key(idempotencyKey);
        String hash = InvoiceRequests.hash("issue-invoice", actor.accountId(), paymentId, establishmentCode,
                emissionPointCode);
        InstitutionId institution = new InstitutionId(actor.institutionId());
        try {
            return attempt(actor, auditRequestId, institution, key, paymentId, establishmentCode, emissionPointCode, hash);
        } catch (RequestKeyTakenException lostTheRace) {
            // Another request committed the same key first: the second pass finds it by key and answers a replay, or refuses it
            // as another request. A second loss is the same answer, never an internal error.
            try {
                return attempt(actor, auditRequestId, institution, key, paymentId, establishmentCode, emissionPointCode, hash);
            } catch (RequestKeyTakenException again) {
                throw new IdempotencyPayloadMismatchException();
            }
        }
    }

    private InvoiceView attempt(AuthenticatedActor actor, UUID auditRequestId, InstitutionId institution, String key,
            UUID paymentId, String establishmentCode, String emissionPointCode, String hash) {
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            Optional<FiscalDocumentRepository.StoredInvoice> replay = documents.findByRequestKey(institution, key);
            if (replay.isPresent()) {
                return answerReplay(replay.get(), hash);
            }
            PaymentFacts payment = payments.lockForInvoicing(actor, institution, paymentId)
                    .orElseThrow(ResourceNotFoundException::new);
            // Under the lock of the payment: what another issuance committed while this waited is seen now.
            Optional<FiscalDocumentRepository.StoredInvoice> underLock = documents.findByRequestKey(institution, key);
            if (underLock.isPresent()) {
                return answerReplay(underLock.get(), hash);
            }
            if (documents.findByPayment(institution, paymentId).isPresent()) {
                throw new PaymentAlreadyInvoicedException();
            }
            if (!payment.isConfirmed()) {
                throw new PaymentNotInvoiceableException();
            }
            List<InvoiceSourceLine> lines = linesOf(institution, payment);
            DocumentReceiver receiver = receiverOf(institution, payment);
            DocumentIssuer issuer = issuerOf(institution);
            Instant now = clock.instant();
            LocalDate today = FiscalCalendar.today(clock);
            CaiRange range = ranges.lockForIssuing(institution, FiscalDocumentType.INVOICE, establishmentCode,
                    emissionPointCode).orElseThrow(NoActiveCaiRangeException::new);
            long counterBefore = range.currentNumber();
            CaiRangeAllocation allocation = range.allocate(today, now);
            // The counter moves FIRST and the document follows in this same transaction: a rollback gives the number back.
            ranges.advance(institution, allocation.range());
            FiscalDocument document = FiscalDocument.issue(UUID.randomUUID(), allocation, issuer, receiver, paymentId, lines,
                    actor.accountId(), now);
            String contentHash = hasher.sha256Hex(document.canonicalContent());
            String protectedRtn = receiver.rtn() == null ? null
                    : rtnProtector.protect(institution, document.id(), receiver.rtn());
            documents.insert(institution, document, contentHash, protectedRtn, key, hash);
            InvoiceView view = InvoiceView.of(document, contentHash);
            auditLogWriter.append(InvoicingAudit.invoiceIssued(actor, auditRequestId, view, counterBefore));
            return view;
        });
    }

    private static InvoiceView answerReplay(FiscalDocumentRepository.StoredInvoice stored, String hash) {
        if (!stored.answers(hash)) {
            throw new IdempotencyPayloadMismatchException();
        }
        return stored.invoice();
    }

    /** One line per charge the payment was applied to, in the order it was applied, from what the charge froze at accrual. */
    private List<InvoiceSourceLine> linesOf(InstitutionId institution, PaymentFacts payment) {
        Map<UUID, Money> applied = new LinkedHashMap<>();
        for (Allocation allocation : payment.allocations()) {
            applied.merge(allocation.chargeId(), allocation.amount(), Money::add);
        }
        if (applied.isEmpty()) {
            throw new PaymentNothingToInvoiceException();
        }
        Map<UUID, ChargeFiscalSnapshot> snapshots = charges.snapshots(institution, applied.keySet());
        List<InvoiceSourceLine> lines = new ArrayList<>(applied.size());
        for (Map.Entry<UUID, Money> entry : applied.entrySet()) {
            ChargeFiscalSnapshot charge = snapshots.get(entry.getKey());
            if (charge == null) {
                // An allocation names a charge of the institution; its absence is a broken reference, not a client error.
                throw new IllegalStateException("an allocation of the payment names a charge that is not readable");
            }
            lines.add(new InvoiceSourceLine(charge.chargeId(), describe(charge), entry.getValue(), charge.total(),
                    charge.discount(), charge.taxAmount(), charge.taxRatePercent()));
        }
        return lines;
    }

    /** The concept and its period; a concept with no readable name leaves the period alone. */
    private static String describe(ChargeFiscalSnapshot charge) {
        return charge.conceptName() == null ? charge.periodLabel() : charge.conceptName() + " " + charge.periodLabel();
    }

    /** The guardian who paid or, when the payment names none, the billing recipient of the student (provisional rule). */
    private DocumentReceiver receiverOf(InstitutionId institution, PaymentFacts payment) {
        Optional<BillingIdentity> identity = payment.guardianId() != null
                ? guardians.findGuardian(institution, payment.guardianId())
                : guardians.findBillingRecipient(institution, payment.studentId());
        BillingIdentity receiver = identity.orElseThrow(InvoiceReceiverMissingException::new);
        return new DocumentReceiver(receiver.fullName(), receiver.rtn());
    }

    private DocumentIssuer issuerOf(InstitutionId institution) {
        InstitutionIdentity identity = institutions.find(institution)
                .orElseThrow(() -> new IllegalStateException("the institution of the actor is not readable"));
        return new DocumentIssuer(identity.legalName(), identity.rtn(), identity.address());
    }
}
