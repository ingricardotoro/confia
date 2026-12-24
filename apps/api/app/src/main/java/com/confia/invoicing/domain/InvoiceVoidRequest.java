package com.confia.invoicing.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The request to void an invoice and its decision (docs/02-modelo-de-dominio.md, {@code FiscalDocumentVoided};
 * docs/cortes/invoicing-invoice-voids.md). Two steps by two different people: someone asks with a reason, someone else decides.
 *
 * <p>What the rules are (all PENDING VALIDATION WITH THE ACCOUNTANT, risk R02): only an {@code ISSUED} invoice without credit notes
 * is voided, on the Honduras calendar day it was issued (checked when the request is made and again when it is approved); one
 * request is pending per invoice; a request expires 72 hours after it was made, and a decision comes before that; the person who
 * decides is neither the one who issued the invoice nor the one who asked. The request is immutable: the decision is another
 * record, and the state of the request ({@link InvoiceVoidStatus}) is derived from it and from the clock, never stored.
 *
 * <p>An approval voids the invoice and posts nothing to the ledger: issuing an invoice posted nothing (the tax was recognized when
 * the charge accrued). Time comes in as a parameter, never read here.
 */
public final class InvoiceVoidRequest {

    /** How long a request waits for its decision. */
    public static final Duration VALIDITY = Duration.ofHours(72);
    public static final int MIN_REASON_TEXT = 20;
    public static final int MAX_REASON_TEXT = 500;

    private static final Pattern FORBIDDEN = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Cs}]");

    private final UUID id;
    private final UUID invoiceId;
    private final InvoiceVoidReason reason;
    private final String reasonText;
    private final UUID requestedBy;
    private final Instant requestedAt;
    private final InvoiceVoidDecision decision;

    private InvoiceVoidRequest(UUID id, UUID invoiceId, InvoiceVoidReason reason, String reasonText, UUID requestedBy,
            Instant requestedAt, InvoiceVoidDecision decision) {
        this.id = id;
        this.invoiceId = invoiceId;
        this.reason = reason;
        this.reasonText = reasonText;
        this.requestedBy = requestedBy;
        this.requestedAt = requestedAt;
        this.decision = decision;
    }

    /**
     * Opens the request to void an invoice.
     *
     * @param earlier the earlier requests of the same invoice, decided or not
     * @param requestedAt kept to the microsecond, like the database keeps it
     * @throws InvoiceVoidReasonInvalidException when the text is not 20 to 500 characters once stripped, or holds a control or
     *         format character
     * @throws FiscalDocumentAlreadyVoidedException when the invoice is voided
     * @throws InvoiceHasCreditNotesException when the invoice is credited or has credit notes
     * @throws InvoiceVoidWindowClosedException when the moment is not on the Honduras day of the issuance
     * @throws InvoiceVoidPendingExistsException when an earlier request is still pending
     */
    public static InvoiceVoidRequest open(UUID id, VoidableInvoice invoice, InvoiceVoidReason reason, String reasonText,
            UUID requestedBy, Instant requestedAt, List<InvoiceVoidRequest> earlier) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(invoice, "invoice");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(requestedBy, "requestedBy");
        Objects.requireNonNull(requestedAt, "requestedAt");
        Objects.requireNonNull(earlier, "earlier");
        String text = cleanText(reasonText);
        Instant at = requestedAt.truncatedTo(ChronoUnit.MICROS);
        invoice.requireVoidable();
        if (!invoice.sameFiscalDay(at)) {
            throw new InvoiceVoidWindowClosedException();
        }
        for (InvoiceVoidRequest other : earlier) {
            if (other.isPending(at)) {
                throw new InvoiceVoidPendingExistsException();
            }
        }
        return new InvoiceVoidRequest(id, invoice.id(), reason, text, requestedBy, at, null);
    }

    /** Rebuilds a stored request, with its decision when it has one. Nothing is validated: the database already did. */
    public static InvoiceVoidRequest rehydrate(UUID id, UUID invoiceId, InvoiceVoidReason reason, String reasonText,
            UUID requestedBy, Instant requestedAt, InvoiceVoidDecision decision) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(invoiceId, "invoiceId");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(reasonText, "reasonText");
        Objects.requireNonNull(requestedBy, "requestedBy");
        Objects.requireNonNull(requestedAt, "requestedAt");
        return new InvoiceVoidRequest(id, invoiceId, reason, reasonText, requestedBy,
                requestedAt.truncatedTo(ChronoUnit.MICROS), decision);
    }

    private static String cleanText(String text) {
        if (text == null) {
            throw new InvoiceVoidReasonInvalidException();
        }
        String stripped = text.strip();
        int length = stripped.codePointCount(0, stripped.length());
        if (length < MIN_REASON_TEXT || length > MAX_REASON_TEXT || FORBIDDEN.matcher(stripped).find()) {
            throw new InvoiceVoidReasonInvalidException();
        }
        return stripped;
    }

    /**
     * Approves the request: the invoice becomes voided.
     *
     * @param invoice the invoice as it is now, loaded under lock
     * @throws InvoiceVoidRequestDecidedException when the request has a decision
     * @throws InvoiceVoidRequestExpiredException when the moment is more than 72 hours after the request
     * @throws InvoiceVoidIssuerDecidesException when {@code decidedBy} issued the invoice
     * @throws InvoiceVoidRequesterDecidesException when {@code decidedBy} made the request
     * @throws FiscalDocumentAlreadyVoidedException when the invoice is voided
     * @throws InvoiceHasCreditNotesException when the invoice is credited or has credit notes
     * @throws InvoiceVoidWindowClosedException when the moment is not on the Honduras day of the issuance
     * @throws IllegalArgumentException when the invoice is not the one of the request or the moment is before the request
     */
    public InvoiceVoidDecision approve(UUID decisionId, VoidableInvoice invoice, UUID decidedBy, Instant decidedAt) {
        Instant at = checkDecision(invoice, decidedBy, decidedAt);
        invoice.requireVoidable();
        if (!invoice.sameFiscalDay(at)) {
            throw new InvoiceVoidWindowClosedException();
        }
        return new InvoiceVoidDecision(Objects.requireNonNull(decisionId, "decisionId"), id, InvoiceVoidOutcome.APPROVED,
                decidedBy, at);
    }

    /**
     * Rejects the request: the invoice stays as it is. A rejection is not tied to the day of the invoice, only to the 72 hours.
     *
     * @throws InvoiceVoidRequestDecidedException when the request has a decision
     * @throws InvoiceVoidRequestExpiredException when the moment is more than 72 hours after the request
     * @throws InvoiceVoidIssuerDecidesException when {@code decidedBy} issued the invoice
     * @throws InvoiceVoidRequesterDecidesException when {@code decidedBy} made the request
     * @throws IllegalArgumentException when the invoice is not the one of the request or the moment is before the request
     */
    public InvoiceVoidDecision reject(UUID decisionId, VoidableInvoice invoice, UUID decidedBy, Instant decidedAt) {
        Instant at = checkDecision(invoice, decidedBy, decidedAt);
        return new InvoiceVoidDecision(Objects.requireNonNull(decisionId, "decisionId"), id, InvoiceVoidOutcome.REJECTED,
                decidedBy, at);
    }

    private Instant checkDecision(VoidableInvoice invoice, UUID decidedBy, Instant decidedAt) {
        Objects.requireNonNull(invoice, "invoice");
        Objects.requireNonNull(decidedBy, "decidedBy");
        Objects.requireNonNull(decidedAt, "decidedAt");
        if (!invoice.id().equals(invoiceId)) {
            throw new IllegalArgumentException("the invoice is not the one of the request");
        }
        Instant at = decidedAt.truncatedTo(ChronoUnit.MICROS);
        if (at.isBefore(requestedAt)) {
            throw new IllegalArgumentException("a request is not decided before it is made");
        }
        if (decision != null) {
            throw new InvoiceVoidRequestDecidedException();
        }
        if (at.isAfter(expiresAt())) {
            throw new InvoiceVoidRequestExpiredException();
        }
        if (decidedBy.equals(invoice.issuedBy())) {
            throw new InvoiceVoidIssuerDecidesException();
        }
        if (decidedBy.equals(requestedBy)) {
            throw new InvoiceVoidRequesterDecidesException();
        }
        return at;
    }

    /** The same request with its decision, which must be the decision of this request and the first one. */
    public InvoiceVoidRequest decided(InvoiceVoidDecision made) {
        Objects.requireNonNull(made, "made");
        if (!made.requestId().equals(id)) {
            throw new IllegalArgumentException("the decision is not the one of this request");
        }
        if (decision != null) {
            throw new InvoiceVoidRequestDecidedException();
        }
        return new InvoiceVoidRequest(id, invoiceId, reason, reasonText, requestedBy, requestedAt, made);
    }

    /** The last moment at which the request can be decided (inclusive). */
    public Instant expiresAt() {
        return requestedAt.plus(VALIDITY);
    }

    /** The state at a moment: a decision wins over the clock, otherwise the request is pending up to and including 72 hours. */
    public InvoiceVoidStatus status(Instant now) {
        Objects.requireNonNull(now, "now");
        if (decision != null) {
            return decision.approved() ? InvoiceVoidStatus.APPROVED : InvoiceVoidStatus.REJECTED;
        }
        return now.isAfter(expiresAt()) ? InvoiceVoidStatus.EXPIRED : InvoiceVoidStatus.PENDING;
    }

    public boolean isPending(Instant now) {
        return status(now) == InvoiceVoidStatus.PENDING;
    }

    public UUID id() {
        return id;
    }

    public UUID invoiceId() {
        return invoiceId;
    }

    public InvoiceVoidReason reason() {
        return reason;
    }

    /** Free text that may name a person: it lives in the request only, never in the audit trail. */
    public String reasonText() {
        return reasonText;
    }

    public UUID requestedBy() {
        return requestedBy;
    }

    public Instant requestedAt() {
        return requestedAt;
    }

    public Optional<InvoiceVoidDecision> decision() {
        return Optional.ofNullable(decision);
    }
}
