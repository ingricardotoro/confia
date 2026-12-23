package com.confia.invoicing.application;

import com.confia.invoicing.domain.CaiRange;
import com.confia.invoicing.domain.CaiRangeAllocation;
import com.confia.invoicing.domain.CreditNote;
import com.confia.invoicing.domain.CreditNoteLedgerPlan;
import com.confia.invoicing.domain.CreditNoteReason;
import com.confia.invoicing.domain.CreditNoteStudentsDifferException;
import com.confia.invoicing.domain.CreditRequestLine;
import com.confia.invoicing.domain.CreditableInvoice;
import com.confia.invoicing.domain.CreditableLine;
import com.confia.invoicing.domain.DocumentIssuer;
import com.confia.invoicing.domain.DocumentReceiver;
import com.confia.invoicing.domain.FiscalCalendar;
import com.confia.invoicing.domain.FiscalDocumentType;
import com.confia.invoicing.domain.InvalidFiscalDocumentException;
import com.confia.invoicing.domain.NoActiveCaiRangeException;
import com.confia.invoicing.domain.OriginalChargePosting;
import com.confia.invoicing.domain.PreviouslyCredited;
import com.confia.invoicing.domain.ResourceNotFoundException;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.ledger.application.api.LedgerAccountDirectory;
import com.confia.ledger.application.api.LedgerIntegrityApi;
import com.confia.ledger.application.api.LedgerPostingApi;
import com.confia.organization.application.directory.InstitutionIdentityDirectory;
import com.confia.organization.application.directory.InstitutionIdentityDirectory.InstitutionIdentity;
import com.confia.payments.application.api.CreditNoteCredits;
import com.confia.payments.application.api.CreditNoteCredits.CreditNoteCredit;
import com.confia.payments.application.api.CreditNoteCredits.RecordedCredit;
import com.confia.payments.application.api.InvoiceablePayments;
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
import java.util.regex.Pattern;

/**
 * The issuance of the credit note of an invoice (docs/cortes/invoicing-credit-notes.md; INV-25, INV-26, INV-29 and INV-30 of
 * docs/02-modelo-de-dominio.md), in ONE database transaction opened by the transactional component at its default isolation, {@code
 * READ COMMITTED}, with explicit row locks (ADR-0010 and its dated note of 2026-12-21). It is the first use case of {@code invoicing}
 * that moves the ledger: the note, its lines, the advance of the counter of its range, the status of the invoice, the {@code
 * CREDIT_NOTE} transaction of the ledger, the credit the student keeps and the audit entry all commit together or not at all.
 *
 * <p>Lock order, always the same (slice note, "Bloqueos"): the sub-account of the student in the ledger (the lock every writer of the
 * money of a student takes first, which also serializes the notes of one student over the charges they share), then the row of the
 * invoice, then the row of the range of credit notes. Every decision is read after its lock: what earlier notes credited of each
 * line (INV-29), the key, and the counter, status and deadline of the range. The V53 triggers remain the database backstop of INV-29.
 *
 * <p>The ledger transaction is built from the postings the credited charges made when they accrued, with THEIR accounts, never the map
 * in force now, and what is credited never exceeds what each posting recorded (see {@link CreditNoteLedgerPlan}). The credit the student
 * keeps is a row of {@code payments} of source credit note; the invoice moves {@code issued} to {@code credited} with its first note.
 * The student of the credit is the student of the payment of the invoice, and every credited charge must be that student's: a note
 * credits one student.
 *
 * <p>The body can run twice (retry) and produces no effect outside the transaction. The {@code Idempotency-Key} is stored permanently on
 * the note with the hash of what it asked, which includes the actor: the same key and the same request answer the same note, the same
 * key and another request is refused. The institution and the person who issues are those of the actor, never members of a request.
 * Segregation of duties (docs/03-seguridad.md, section 5.3): the one who issued the invoice never credits it.
 *
 * <p>PENDING VALIDATION WITH THE ACCOUNTANT (risk R02): the catalog of reasons, crediting by line, the proration of the tax, the type
 * code of the note and its number; no real note is issued until the accountant validates them.
 */
public final class IssueCreditNote {

    private static final String SOURCE_MODULE = "invoicing";
    private static final String STAFF = "staff";
    private static final Pattern AMOUNT = Pattern.compile("[0-9]{1,10}(\\.[0-9]{1,2})?");

    private final TransactionRunner transactionRunner;
    private final CaiRangeRepository ranges;
    private final FiscalDocumentRepository documents;
    private final InvoiceablePayments payments;
    private final LedgerPostingApi ledger;
    private final LedgerIntegrityApi ledgerReads;
    private final LedgerAccountDirectory ledgerAccounts;
    private final CreditNoteCredits credits;
    private final InstitutionIdentityDirectory institutions;
    private final ReceiverRtnProtector rtnProtector;
    private final ReceiverRtnReader rtnReader;
    private final ContentHasher hasher;
    private final AuditLogWriter auditLogWriter;
    private final Clock clock;

    public IssueCreditNote(TransactionRunner transactionRunner, CaiRangeRepository ranges, FiscalDocumentRepository documents,
            InvoiceablePayments payments, LedgerPostingApi ledger, LedgerIntegrityApi ledgerReads,
            LedgerAccountDirectory ledgerAccounts, CreditNoteCredits credits, InstitutionIdentityDirectory institutions,
            ReceiverRtnProtector rtnProtector, ReceiverRtnReader rtnReader, ContentHasher hasher,
            AuditLogWriter auditLogWriter, Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.ranges = Objects.requireNonNull(ranges, "ranges");
        this.documents = Objects.requireNonNull(documents, "documents");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.ledgerReads = Objects.requireNonNull(ledgerReads, "ledgerReads");
        this.ledgerAccounts = Objects.requireNonNull(ledgerAccounts, "ledgerAccounts");
        this.credits = Objects.requireNonNull(credits, "credits");
        this.institutions = Objects.requireNonNull(institutions, "institutions");
        this.rtnProtector = Objects.requireNonNull(rtnProtector, "rtnProtector");
        this.rtnReader = Objects.requireNonNull(rtnReader, "rtnReader");
        this.hasher = Objects.requireNonNull(hasher, "hasher");
        this.auditLogWriter = Objects.requireNonNull(auditLogWriter, "auditLogWriter");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** What a person asks to credit of one line of the invoice: the position of the line and the amount, as text, with its currency. */
    public record LineRequest(int lineNumber, String amount, String currency) {
    }

    /**
     * What the request asks.
     *
     * @param reason the code of the reason of the catalog
     * @param reasonText the words of the person: required for {@code other}, optional for the rest
     */
    public record Command(UUID invoiceId, List<LineRequest> lines, String reason, String reasonText) {

        public Command {
            lines = lines == null ? List.of() : List.copyOf(lines);
        }
    }

    /**
     * Issues the credit note of the invoice, or answers the one this request already issued.
     *
     * @throws com.confia.invoicing.domain.IdempotencyKeyRequiredException when the key is missing
     * @throws IdempotencyPayloadMismatchException when the key was used for another request
     * @throws InvalidFiscalDocumentException when the reason is not in the catalog, an amount is malformed or in another currency, or a
     *         line is not a line of the invoice
     * @throws ResourceNotFoundException when the invoice is not in the institution of the actor or out of its reach
     * @throws com.confia.invoicing.domain.CreditNoteInvoiceVoidedException when the invoice was voided
     * @throws com.confia.invoicing.domain.CreditNoteSameActorException when the actor issued the invoice
     * @throws com.confia.invoicing.domain.CreditNoteReasonRequiredException when the reason is {@code other} with no text
     * @throws com.confia.invoicing.domain.CreditNoteExceedsUncreditedException when a line asks for more than what is left of it
     * @throws com.confia.invoicing.domain.CreditNoteExceedsChargePostingException when a charge would be credited above its posting
     * @throws CreditNoteStudentsDifferException when a credited charge is not of the student of the payment of the invoice
     * @throws NoActiveCaiRangeException when the establishment and the emission point of the invoice have no active range of notes
     */
    public CreditNoteView issue(AuthenticatedActor actor, String requestId, String idempotencyKey, Command command) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(command.invoiceId(), "invoiceId");
        UUID auditRequestId = InvoiceRequests.requestId(Objects.requireNonNull(requestId, "requestId"));
        String key = InvoiceRequests.key(idempotencyKey);
        CreditNoteReason reason = CreditNoteReason.parse(command.reason());
        String text = command.reasonText() == null || command.reasonText().isBlank() ? null : command.reasonText().strip();
        List<RequestedLine> requested = requestedLines(command.lines());
        String hash = InvoiceRequests.hash("issue-credit-note", actor.accountId(), command.invoiceId(), reason.code(),
                text == null ? "-" : text.length() + ":" + text, requestedKey(requested));
        InstitutionId institution = new InstitutionId(actor.institutionId());
        try {
            return attempt(actor, auditRequestId, institution, key, command.invoiceId(), requested, reason, text, hash);
        } catch (RequestKeyTakenException lostTheRace) {
            // Another request committed the same key first: the second pass finds it by key and answers a replay, or refuses it
            // as another request. A second loss is the same answer, never an internal error.
            try {
                return attempt(actor, auditRequestId, institution, key, command.invoiceId(), requested, reason, text, hash);
            } catch (RequestKeyTakenException again) {
                throw new IdempotencyPayloadMismatchException();
            }
        }
    }

    private record RequestedLine(int lineNumber, Money amount) {
    }

    private static List<RequestedLine> requestedLines(List<LineRequest> lines) {
        List<RequestedLine> parsed = new ArrayList<>(lines.size());
        for (LineRequest line : lines) {
            if (line == null || line.amount() == null || line.currency() == null || !AMOUNT.matcher(line.amount()).matches()) {
                throw new InvalidFiscalDocumentException();
            }
            CurrencyCode currency;
            try {
                currency = CurrencyCode.valueOf(line.currency());
            } catch (IllegalArgumentException e) {
                throw new InvalidFiscalDocumentException();
            }
            parsed.add(new RequestedLine(line.lineNumber(), Money.of(line.amount(), currency)));
        }
        return parsed;
    }

    private static String requestedKey(List<RequestedLine> requested) {
        StringBuilder key = new StringBuilder();
        for (RequestedLine line : requested) {
            key.append(line.lineNumber()).append('=').append(line.amount().toPlainString()).append(line.amount().currency())
                    .append(';');
        }
        return key.toString();
    }

    private CreditNoteView attempt(AuthenticatedActor actor, UUID auditRequestId, InstitutionId institution, String key,
            UUID invoiceId, List<RequestedLine> requested, CreditNoteReason reason, String text, String hash) {
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            Optional<FiscalDocumentRepository.StoredCreditNote> replay = documents.findCreditNoteByRequestKey(institution, key);
            if (replay.isPresent()) {
                return answerReplay(replay.get(), hash);
            }
            // The invoice as it can be read now, only to learn its payment and, through it, the student whose account is locked first.
            InvoiceView seen = documents.findById(institution, invoiceId).orElseThrow(ResourceNotFoundException::new);
            PaymentFacts payment = payments.find(actor, institution, seen.paymentId()).orElseThrow(ResourceNotFoundException::new);
            CurrencyCode currency = seen.grandTotal().currency();
            LedgerPostingApi.Actor ledgerActor = new LedgerPostingApi.Actor(actor.institutionId(), actor.accountId(), STAFF,
                    auditRequestId);
            // (1) the sub-account of the student, (2) the invoice, (3) the range: always in this order.
            ledger.lockStudentAccounts(ledgerActor, List.of(new LedgerPostingApi.AccountKey(payment.studentId(), currency)));
            CreditableInvoice invoice = documents.lockCreditable(institution, invoiceId)
                    .orElseThrow(ResourceNotFoundException::new);
            // Under the locks: what another request committed while this waited is seen now.
            Optional<FiscalDocumentRepository.StoredCreditNote> underLock = documents.findCreditNoteByRequestKey(institution, key);
            if (underLock.isPresent()) {
                return answerReplay(underLock.get(), hash);
            }
            FiscalDocumentRepository.InvoiceBasis basis = documents.basisOf(institution, invoiceId)
                    .orElseThrow(ResourceNotFoundException::new);
            List<CreditRequestLine> lines = creditRequests(invoice, basis, requested);
            Map<UUID, OriginalChargePosting> postings = OriginalChargePostings.of(institution, chargesOf(invoice, lines),
                    ledgerReads, ledgerAccounts);
            Map<UUID, PreviouslyCredited> previous = documents.creditedOfCharges(institution, chargesOf(invoice, lines));
            Instant now = clock.instant();
            LocalDate today = FiscalCalendar.today(clock);
            CaiRange range = ranges.lockForIssuing(institution, FiscalDocumentType.CREDIT_NOTE, seen.establishmentCode(),
                    seen.emissionPointCode()).orElseThrow(NoActiveCaiRangeException::new);
            long counterBefore = range.currentNumber();
            CaiRangeAllocation allocation = range.allocate(today, now);
            // The counter moves FIRST and the note follows in this same transaction: a rollback gives the number back.
            ranges.advance(institution, allocation.range());
            String receiverRtn = basis.receiverRtnEncrypted() == null ? null
                    : rtnReader.reveal(institution, invoiceId, basis.receiverRtnEncrypted());
            CreditNote note = CreditNote.issue(UUID.randomUUID(), allocation, invoice, issuerOf(institution),
                    new DocumentReceiver(basis.receiverName(), receiverRtn), lines, reason, text, actor.accountId(), now);
            CreditNoteLedgerPlan plan = CreditNoteLedgerPlan.of(note, postings, previous);
            if (!plan.studentId().equals(payment.studentId())) {
                // The credit is one row of the student of the payment; a charge of another student (a credit transfer allocated the
                // payment to a sibling) is credited by no note of this invoice.
                throw new CreditNoteStudentsDifferException();
            }
            String contentHash = hasher.sha256Hex(note.canonicalContent());
            String protectedRtn = receiverRtn == null ? null : rtnProtector.protect(institution, note.id(), receiverRtn);
            documents.insertCreditNote(institution, note, contentHash, protectedRtn, key, hash);
            documents.markCredited(institution, invoiceId);
            LedgerPostingApi.Posted posted = ledger.postCreditNote(ledgerActor, new LedgerPostingApi.CreditNotePosting(today,
                    SOURCE_MODULE, note.id(), "Credit note " + note.number().format() + " (" + reason.code() + ")",
                    SOURCE_MODULE + ":credit-note:" + note.id(), ledgerLines(plan)));
            RecordedCredit credit = credits.record(actor, institution, new CreditNoteCredit(plan.studentId(), note.id(),
                    posted.transactionId(), note.grandTotal(), today));
            CreditNoteView view = CreditNoteView.of(note, contentHash, basis.number(), basis.lineNumbers());
            auditLogWriter.append(InvoicingAudit.creditNoteIssued(actor, auditRequestId, view, counterBefore,
                    posted.transactionId(), credit.paymentId()));
            return view;
        });
    }

    private static CreditNoteView answerReplay(FiscalDocumentRepository.StoredCreditNote stored, String hash) {
        if (!stored.answers(hash)) {
            throw new IdempotencyPayloadMismatchException();
        }
        return stored.note();
    }

    /** The lines of the request as the domain takes them: the position of each one resolved to a line of the invoice. */
    private static List<CreditRequestLine> creditRequests(CreditableInvoice invoice, FiscalDocumentRepository.InvoiceBasis basis,
            List<RequestedLine> requested) {
        CurrencyCode currency = invoice.currency();
        Map<Integer, UUID> byNumber = new LinkedHashMap<>();
        basis.lineNumbers().forEach((id, number) -> byNumber.put(number, id));
        List<CreditRequestLine> lines = new ArrayList<>(requested.size());
        for (RequestedLine line : requested) {
            UUID lineId = byNumber.get(line.lineNumber());
            if (lineId == null || line.amount().currency() != currency) {
                throw new InvalidFiscalDocumentException();
            }
            lines.add(new CreditRequestLine(lineId, line.amount()));
        }
        return lines;
    }

    private static List<UUID> chargesOf(CreditableInvoice invoice, List<CreditRequestLine> lines) {
        List<UUID> charges = new ArrayList<>();
        for (CreditRequestLine line : lines) {
            CreditableLine creditable = invoice.line(line.lineId()).orElseThrow(InvalidFiscalDocumentException::new);
            if (!charges.contains(creditable.line().chargeId())) {
                charges.add(creditable.line().chargeId());
            }
        }
        return charges;
    }

    private static List<LedgerPostingApi.Line> ledgerLines(CreditNoteLedgerPlan plan) {
        return plan.entries().stream().map(entry -> new LedgerPostingApi.Line(entry.accountId(), entry.studentId(),
                entry.side() == CreditNoteLedgerPlan.Side.DEBIT ? LedgerPostingApi.Side.DEBIT : LedgerPostingApi.Side.CREDIT,
                entry.amount())).toList();
    }

    private DocumentIssuer issuerOf(InstitutionId institution) {
        InstitutionIdentity identity = institutions.find(institution)
                .orElseThrow(() -> new IllegalStateException("the institution of the actor is not readable"));
        return new DocumentIssuer(identity.legalName(), identity.rtn(), identity.address());
    }
}
