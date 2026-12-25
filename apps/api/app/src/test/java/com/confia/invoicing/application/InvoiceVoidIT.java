package com.confia.invoicing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.invoicing.InvoicingFixture;
import com.confia.invoicing.domain.CreditNoteInvoiceVoidedException;
import com.confia.invoicing.domain.InvoiceHasCreditNotesException;
import com.confia.invoicing.domain.InvoiceVoidDecision;
import com.confia.invoicing.domain.InvoiceVoidIssuerDecidesException;
import com.confia.invoicing.domain.InvoiceVoidOutcome;
import com.confia.invoicing.domain.InvoiceVoidPendingExistsException;
import com.confia.invoicing.domain.InvoiceVoidRequest;
import com.confia.invoicing.domain.InvoiceVoidRequestDecidedException;
import com.confia.invoicing.domain.InvoiceVoidRequesterDecidesException;
import com.confia.invoicing.domain.InvoiceVoidStatus;
import com.confia.invoicing.domain.PaymentAlreadyInvoicedException;
import com.confia.invoicing.domain.ResourceNotFoundException;
import com.confia.invoicing.infrastructure.JooqFiscalDocumentRepository;
import com.confia.invoicing.infrastructure.JooqInvoiceVoidRepository;
import com.confia.kernel.InstitutionId;
import com.confia.payments.domain.PaymentInvoicedException;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.IdempotencyPayloadMismatchException;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;

/**
 * The void of an invoice against a real PostgreSQL (docs/cortes/invoicing-invoice-voids.md): the two steps by three different people,
 * the time of the database, the status of the invoice and its record, the ledger left untouched, the audit entries with the code of the
 * reason alone, the payment freed (a new invoice and a reversal), the credit note refused, the isolation between institutions, and the
 * races. Institutions, people and amounts are fictional and every fiscal value is PROVISIONAL (risk R02).
 */
class InvoiceVoidIT extends InvoicingFixture {

    private static final String TEXT = "El nombre del receptor se digito mal en la factura";
    private static final String PRIVATE_TEXT = "Texto privado de prueba que nombra a alguien";
    private static final String WHY = "Cobro duplicado del mismo recibo de caja";

    /** An institution whose cashier issued the invoice of a payment of 1,650.00, with a range of credit notes for the point. */
    private record Invoiced(Pay pay, UUID payment, InvoiceView invoice) {
    }

    private Invoiced invoiced() throws SQLException {
        Pay pay = seedInvoicing(1);
        activeNoteRange(pay, EST, POINT, 1, 1000, today().plusDays(300));
        return invoicedBy(pay);
    }

    private Invoiced invoicedBy(Pay pay) {
        return invoicedFor(pay, 0);
    }

    /** The invoice of a payment of 1,650.00 of the student at this position. */
    private Invoiced invoicedFor(Pay pay, int student) {
        UUID payment = cashPaymentOf(pay, student, "1650.00").id();
        InvoiceView invoice = issueInvoice().issue(pay.cashier(), request(), "inv-" + UUID.randomUUID(), payment, EST, POINT);
        return new Invoiced(pay, payment, invoice);
    }

    private InvoiceVoidRequestView ask(Invoiced i, String key) {
        return requestInvoiceVoid().request(i.pay().accountant(), request(), key, i.invoice().id(), "receiver_data_error", TEXT);
    }

    private InvoiceVoidRequestView approve(Invoiced i, UUID voidRequest, String key) {
        return decideInvoiceVoid().approve(i.pay().administrator(), request(), key, voidRequest);
    }

    private long count(Invoiced i, String sql, Object... parameters) throws SQLException {
        return Long.parseLong(text(i.pay(), sql, parameters));
    }

    private String invoiceStatus(Invoiced i) throws SQLException {
        return text(i.pay(), "select status from invoicing_fiscal_document where institution_id = ? and id = ?",
                i.pay().institution(), i.invoice().id());
    }

    /** Everything the ledger and the correlative hold, which a void must leave as it was. */
    private String untouched(Invoiced i) throws SQLException {
        UUID inst = i.pay().institution();
        return text(i.pay(), "select (select count(*) from ledger_transaction where institution_id = ?) || ':' || (select count(*) "
                + "from ledger_entry where institution_id = ?) || ':' || (select count(*) from payments_payment where institution_id = ?) "
                + "|| ':' || (select count(*) from invoicing_fiscal_document where institution_id = ?) || ':' || (select "
                + "coalesce(max(current_number), -1) from invoicing_cai_range where institution_id = ? and document_type = 'invoice')",
                inst, inst, inst, inst, inst);
    }

    private String voidState(Invoiced i) throws SQLException {
        UUID inst = i.pay().institution();
        return text(i.pay(), "select (select count(*) from invoicing_invoice_void_request where institution_id = ?) || ':' || (select "
                + "count(*) from invoicing_invoice_void_decision where institution_id = ?) || ':' || (select count(*) from "
                + "shared_audit_log where institution_id = ?) || ':' || (select status from invoicing_fiscal_document where "
                + "institution_id = ? and id = ?)", inst, inst, inst, inst, i.invoice().id());
    }

    // --- the acceptance criterion ---

    @Test
    void anInvoiceIsVoidedInTwoStepsByThreeDifferentPeopleAndPostsNothingToTheLedger() throws SQLException {
        Invoiced i = invoiced();
        String untouchedBefore = untouched(i);

        InvoiceVoidRequestView asked = requestInvoiceVoid().request(i.pay().accountant(), request(), "ask-1", i.invoice().id(),
                "other", PRIVATE_TEXT + " otra vez");
        assertThat(asked.status()).isEqualTo(InvoiceVoidStatus.PENDING);
        assertThat(invoiceStatus(i)).as("asking changes nothing in the invoice").isEqualTo("issued");
        assertThat(untouched(i)).isEqualTo(untouchedBefore);

        InvoiceVoidRequestView approved = approve(i, asked.id(), "dec-1");

        assertThat(approved.status()).isEqualTo(InvoiceVoidStatus.APPROVED);
        assertThat(approved.decision().decidedBy()).isEqualTo(i.pay().administrator().accountId());
        assertThat(invoiceStatus(i)).isEqualTo("voided");
        assertThat(untouched(i)).as("nothing in the ledger, no payment, no document, and the number stays consumed")
                .isEqualTo(untouchedBefore);
        assertThat(count(i, "select count(*) from invoicing_invoice_void_decision where institution_id = ? and decision = 'APPROVED' "
                + "and decided_by = ? and request_id = ?", i.pay().institution(), i.pay().administrator().accountId(), asked.id()))
                .isOne();
        InvoiceView detail = viewInvoices().get(i.pay().accountant(), request(), i.invoice().id());
        assertThat(detail.status()).isEqualTo("voided");
        assertThat(detail.voidRequest().id()).isEqualTo(asked.id());
        assertThat(detail.voidRequest().status()).isEqualTo(InvoiceVoidStatus.APPROVED);
        assertThat(detail.voidRequest().decision().outcome()).isEqualTo("APPROVED");
    }

    @Test
    void theInvoiceDetailWithoutAVoidRequestCarriesNoneAsBefore() throws SQLException {
        Invoiced i = invoiced();

        assertThat(viewInvoices().get(i.pay().accountant(), request(), i.invoice().id()).voidRequest()).isNull();
    }

    @Test
    void theTimesOfTheRequestAndOfTheDecisionAreTheClockOfTheDatabase() throws SQLException {
        Invoiced i = invoiced();

        InvoiceVoidRequestView asked = ask(i, "ask-1");
        InvoiceVoidRequestView approved = approve(i, asked.id(), "dec-1");

        assertThat(approved.requestedAt()).isEqualTo(asked.requestedAt());
        assertThat(count(i, "select count(*) from invoicing_invoice_void_request where institution_id = ? and id = ? and "
                + "requested_at = ? and abs(extract(epoch from (clock_timestamp() - requested_at))) < 60",
                i.pay().institution(), asked.id(), java.time.OffsetDateTime.ofInstant(asked.requestedAt(), java.time.ZoneOffset.UTC)))
                .isOne();
        assertThat(count(i, "select count(*) from invoicing_invoice_void_decision d join invoicing_invoice_void_request r on "
                + "r.institution_id = d.institution_id and r.id = d.request_id where d.institution_id = ? and d.request_id = ? and "
                + "d.decided_at = ? and d.decided_at >= r.requested_at and abs(extract(epoch from (clock_timestamp() - d.decided_at))) "
                + "< 60", i.pay().institution(), asked.id(),
                java.time.OffsetDateTime.ofInstant(approved.decision().decidedAt(), java.time.ZoneOffset.UTC))).isOne();
        assertThat(asked.requestedAt()).isBetween(Instant.now().minusSeconds(60), Instant.now().plusSeconds(1));
    }

    @Test
    void everyStepIsAuditedWithTheCodeOfTheReasonAndNeverItsText() throws SQLException {
        Invoiced i = invoiced();
        InvoiceVoidRequestView asked = requestInvoiceVoid().request(i.pay().accountant(), request(), "ask-1", i.invoice().id(),
                "other", PRIVATE_TEXT + " otra vez");
        approve(i, asked.id(), "dec-1");

        assertThat(count(i, "select count(*) from shared_audit_log where institution_id = ? and entity_id = ? and action in "
                + "('invoicing.invoice-void.requested', 'invoicing.invoice-void.approved') and reason = 'other'",
                i.pay().institution(), i.invoice().id().toString())).isEqualTo(2);
        assertThat(count(i, "select count(*) from shared_audit_log where institution_id = ? and action = "
                + "'invoicing.invoice-void.approved' and actor_id = ? and approver_id = ?", i.pay().institution(),
                i.pay().administrator().accountId(), i.pay().administrator().accountId())).isOne();
        assertThat(count(i, "select count(*) from shared_audit_log where institution_id = ? and (coalesce(before_value::text, '') || "
                + "coalesce(after_value::text, '') || coalesce(reason, '')) like '%privado%'", i.pay().institution())).isZero();
    }

    // --- the rules, with what a refusal leaves ---

    @Test
    void theIssuerAndTheRequesterNeverDecideAndARefusalLeavesEveryTableAsItWas() throws SQLException {
        Invoiced i = invoiced();
        InvoiceVoidRequestView asked = ask(i, "ask-1");
        String before = voidState(i) + untouched(i);

        assertThatThrownBy(() -> decideInvoiceVoid().approve(i.pay().cashier(), request(), "dec-1", asked.id()))
                .as("the issuer").isInstanceOf(InvoiceVoidIssuerDecidesException.class);
        assertThatThrownBy(() -> decideInvoiceVoid().reject(i.pay().cashier(), request(), "dec-2", asked.id()))
                .isInstanceOf(InvoiceVoidIssuerDecidesException.class);
        assertThatThrownBy(() -> decideInvoiceVoid().approve(i.pay().accountant(), request(), "dec-3", asked.id()))
                .as("the requester").isInstanceOf(InvoiceVoidRequesterDecidesException.class);

        assertThat(voidState(i) + untouched(i)).isEqualTo(before);
    }

    @Test
    void aSecondPendingRequestIsRefusedAndAnotherIsAllowedOnceTheFirstIsRejected() throws SQLException {
        Invoiced i = invoiced();
        InvoiceVoidRequestView first = ask(i, "ask-1");
        String before = voidState(i);

        assertThatThrownBy(() -> ask(i, "ask-2")).isInstanceOf(InvoiceVoidPendingExistsException.class);
        assertThat(voidState(i)).isEqualTo(before);

        decideInvoiceVoid().reject(i.pay().administrator(), request(), "dec-1", first.id());
        assertThat(invoiceStatus(i)).isEqualTo("issued");
        assertThat(ask(i, "ask-3").status()).isEqualTo(InvoiceVoidStatus.PENDING);
        assertThat(viewInvoices().get(i.pay().accountant(), request(), i.invoice().id()).voidRequest().status())
                .as("the detail carries the latest request").isEqualTo(InvoiceVoidStatus.PENDING);
    }

    @Test
    void anInvoiceWithACreditNoteIsNotVoidedAndAVoidedInvoiceIsNotCredited() throws SQLException {
        Invoiced credited = invoiced();
        issueCreditNote().issue(credited.pay().accountant(), request(), "note-1", new IssueCreditNote.Command(credited.invoice().id(),
                List.of(new IssueCreditNote.LineRequest(1, "100.00", "HNL")), "amount_error", null));
        assertThatThrownBy(() -> ask(credited, "ask-1")).isInstanceOf(InvoiceHasCreditNotesException.class);

        Invoiced voided = invoiced();
        approve(voided, ask(voided, "ask-2").id(), "dec-1");
        assertThatThrownBy(() -> issueCreditNote().issue(voided.pay().accountant(), request(), "note-2",
                new IssueCreditNote.Command(voided.invoice().id(), List.of(new IssueCreditNote.LineRequest(1, "100.00", "HNL")),
                        "amount_error", null))).isInstanceOf(CreditNoteInvoiceVoidedException.class);
        assertThat(count(voided, "select count(*) from invoicing_fiscal_document where institution_id = ? and document_type = "
                + "'credit_note'", voided.pay().institution())).isZero();
    }

    // --- the payment after the void (S3) ---

    @Test
    void afterTheVoidThePaymentCanBeInvoicedAgainAndTheNewInvoiceTakesTheNextNumber() throws SQLException {
        Invoiced i = invoiced();
        approve(i, ask(i, "ask-1").id(), "dec-1");

        InvoiceView again = issueInvoice().issue(i.pay().cashier(), request(), "inv-again", i.payment(), EST, POINT);

        assertThat(again.id()).isNotEqualTo(i.invoice().id());
        assertThat(again.sequenceNumber()).as("the voided number is consumed and never reused")
                .isEqualTo(i.invoice().sequenceNumber() + 1);
        assertThat(again.status()).isEqualTo("issued");
        assertThat(count(i, "select count(*) from invoicing_fiscal_document where institution_id = ? and payment_id = ? and "
                + "document_type = 'invoice'", i.pay().institution(), i.payment())).isEqualTo(2);
        assertThat(count(i, "select count(*) from invoicing_fiscal_document where institution_id = ? and id = ? and status = 'voided'",
                i.pay().institution(), i.invoice().id())).as("the voided invoice stays, unedited").isOne();
        assertThat(viewInvoices().list(i.pay().accountant(), request(), 0, 50, null, i.payment()).total()).isEqualTo(2);
    }

    @Test
    void afterTheVoidThePaymentCanBeReversed() throws SQLException {
        Invoiced i = invoiced();
        approve(i, ask(i, "ask-1").id(), "dec-1");

        UUID reversal = requestReversal().request(i.pay().accountant(), request(), "rev-1", i.payment(), WHY).id();
        decideReversal().approve(i.pay().administrator(), request(), "rev-ok", reversal);

        assertThat(count(i, "select count(*) from payments_payment where institution_id = ? and id = ? and status = 'reversed'",
                i.pay().institution(), i.payment())).isOne();
    }

    @Test
    void anInvoiceThatIsNotVoidedStillBlocksTheNewInvoiceAndTheReversalOfItsPayment() throws SQLException {
        Invoiced i = invoiced();
        String before = untouched(i);

        assertThatThrownBy(() -> issueInvoice().issue(i.pay().cashier(), request(), "inv-again", i.payment(), EST, POINT))
                .isInstanceOf(PaymentAlreadyInvoicedException.class);
        assertThatThrownBy(() -> requestReversal().request(i.pay().accountant(), request(), "rev-1", i.payment(), WHY))
                .isInstanceOf(PaymentInvoicedException.class);
        // A rejected void changes nothing: the invoice is still not voided and still blocks.
        decideInvoiceVoid().reject(i.pay().administrator(), request(), "dec-1", ask(i, "ask-1").id());
        assertThatThrownBy(() -> requestReversal().request(i.pay().accountant(), request(), "rev-2", i.payment(), WHY))
                .isInstanceOf(PaymentInvoicedException.class);

        assertThat(untouched(i)).isEqualTo(before);
    }

    @Test
    void aVoidedInvoiceAndItsReplacementDoNotBreakTheReadByPayment() throws SQLException {
        Invoiced i = invoiced();
        approve(i, ask(i, "ask-1").id(), "dec-1");
        InvoiceView again = issueInvoice().issue(i.pay().cashier(), request(), "inv-again", i.payment(), EST, POINT);

        // A third invoice is refused: the replacement is the invoice of the payment and findByPayment sees only it.
        assertThatThrownBy(() -> issueInvoice().issue(i.pay().cashier(), request(), "inv-third", i.payment(), EST, POINT))
                .isInstanceOf(PaymentAlreadyInvoicedException.class);
        // The read goes through the transactional component, which sets the institution of the row-level security.
        assertThat(transactionRunner().executeReadOnly(i.pay().accountant().securityContext(request()),
                () -> new JooqFiscalDocumentRepository(dsl).findByPayment(new InstitutionId(i.pay().institution()), i.payment())))
                .get().extracting(InvoiceView::id).isEqualTo(again.id());
    }

    // --- idempotency ---

    @Test
    void theSameKeyAnswersTheSameRequestAndTheSameDecisionAndAnotherBodyIsRefused() throws SQLException {
        Invoiced i = invoiced();
        InvoiceVoidRequestView asked = ask(i, "ask-1");
        assertThat(ask(i, "ask-1").id()).isEqualTo(asked.id());
        approve(i, asked.id(), "dec-1");
        String after = voidState(i);

        assertThat(approve(i, asked.id(), "dec-1").status()).isEqualTo(InvoiceVoidStatus.APPROVED);
        assertThat(ask(i, "ask-1").status()).as("the replay of the request shows the decision it has now")
                .isEqualTo(InvoiceVoidStatus.APPROVED);
        assertThatThrownBy(() -> requestInvoiceVoid().request(i.pay().accountant(), request(), "ask-1", i.invoice().id(), "other",
                TEXT)).isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThatThrownBy(() -> decideInvoiceVoid().reject(i.pay().administrator(), request(), "dec-1", asked.id()))
                .isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThat(voidState(i)).isEqualTo(after);
    }

    // --- isolation between institutions ---

    @Test
    void anotherInstitutionNeverSeesOrDecidesTheRequestOfThisOne() throws SQLException {
        Invoiced i = invoiced();
        InvoiceVoidRequestView asked = ask(i, "ask-1");
        Invoiced other = invoiced();
        AuthenticatedActor stranger = other.pay().administrator();
        String before = voidState(i);

        assertThatThrownBy(() -> decideInvoiceVoid().approve(stranger, request(), "dec-x", asked.id()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> decideInvoiceVoid().reject(stranger, request(), "dec-y", asked.id()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> viewInvoiceVoidRequests().get(stranger, request(), asked.id()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> requestInvoiceVoid().request(stranger, request(), "ask-x", i.invoice().id(), "other", TEXT))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(viewInvoiceVoidRequests().list(stranger, request(), 0, 50, null, null, null).items()).isEmpty();
        assertThat(viewInvoiceVoidRequests().list(i.pay().accountant(), request(), 0, 50, null, null, null).items())
                .extracting(InvoiceVoidRequestView::id).containsExactly(asked.id());
        assertThat(voidState(i)).isEqualTo(before);
    }

    @Test
    void aCashierReadsOnlyTheRequestsAboutTheInvoicesOfItsOwnPayments() throws SQLException {
        Invoiced i = invoiced();
        InvoiceVoidRequestView asked = ask(i, "ask-1");

        assertThat(viewInvoiceVoidRequests().list(i.pay().cashier(), request(), 0, 50, null, null, null).items())
                .extracting(InvoiceVoidRequestView::id).containsExactly(asked.id());
        assertThat(viewInvoiceVoidRequests().list(i.pay().otherCashier(), request(), 0, 50, null, null, null).items()).isEmpty();
        assertThatThrownBy(() -> viewInvoiceVoidRequests().get(i.pay().otherCashier(), request(), asked.id()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> requestInvoiceVoid().request(i.pay().otherCashier(), request(), "ask-x", i.invoice().id(),
                "other", TEXT)).isInstanceOf(ResourceNotFoundException.class);
    }

    // --- the database as the last word ---

    @Test
    void aSecondApprovalThatReachesTheDatabaseSurfacesAsAlreadyDecidedAndNeverAsAnInternalError() throws SQLException {
        Invoiced i = invoiced();
        InvoiceVoidRequestView asked = ask(i, "ask-1");
        approve(i, asked.id(), "dec-1");
        String before = voidState(i);

        AuthenticatedActor second = i.pay().administrator();

        // Written around the use case, which would read the decision first: the trigger of V56 answers 23514 (status_chk) and the
        // adapter translates it.
        assertThatThrownBy(() -> transactionRunner().execute(second.securityContext(request()), () -> {
            new JooqInvoiceVoidRepository(dsl).insertDecision(new InstitutionId(i.pay().institution()),
                    new InvoiceVoidDecision(UUID.randomUUID(), asked.id(), InvoiceVoidOutcome.APPROVED, second.accountId(),
                            Instant.now()), "dec-late", "0".repeat(64));
            return null;
        })).isInstanceOf(InvoiceVoidRequestDecidedException.class);
        assertThat(voidState(i)).isEqualTo(before);
    }

    @Test
    void aMoveToVoidedThatTheDatabaseRefusesIsADomainRefusalNeverADataAccessErrorAndTheInvoiceStaysIssued() throws SQLException {
        Invoiced i = invoiced();
        ask(i, "ask-1");
        String before = voidState(i);
        AuthenticatedActor actor = i.pay().administrator();

        // Written around the use case, which writes the approval first: a pending request is no approval of this transaction, so the
        // trigger of V56 refuses the move (restrict_violation, which names no constraint).
        assertThatThrownBy(() -> markVoided(actor, i.pay().institution(), i.invoice().id()))
                .isInstanceOf(InvoiceVoidRequestDecidedException.class);
        assertThat(voidState(i)).isEqualTo(before);
    }

    @Test
    void aMoveToVoidedThatChangesNoRowIsRefusedAndNothingChanges() throws SQLException {
        Invoiced i = invoiced();
        InvoiceVoidRequestView asked = ask(i, "ask-1");
        approve(i, asked.id(), "dec-1");
        String before = voidState(i);
        AuthenticatedActor actor = i.pay().administrator();

        // The invoice is voided already, so no issued row matches: zero rows is not a successful move.
        assertThatThrownBy(() -> markVoided(actor, i.pay().institution(), i.invoice().id()))
                .isInstanceOf(InvoiceVoidRequestDecidedException.class);
        assertThatThrownBy(() -> markVoided(actor, i.pay().institution(), UUID.randomUUID()))
                .isInstanceOf(InvoiceVoidRequestDecidedException.class);
        assertThat(voidState(i)).isEqualTo(before);
    }

    private void markVoided(AuthenticatedActor actor, UUID institution, UUID invoice) {
        transactionRunner().execute(actor.securityContext(request()), () -> {
            new JooqFiscalDocumentRepository(dsl).markVoided(new InstitutionId(institution), invoice);
            return null;
        });
    }

    // --- the list filter in the database ---

    /** The identifiers of the requests the repository lists for this status at this moment of the database clock (null: every one). */
    private List<UUID> listed(Pay pay, String status, Instant now) {
        return transactionRunner().executeReadOnly(pay.accountant().securityContext(request()),
                () -> new JooqInvoiceVoidRepository(dsl).list(new InstitutionId(pay.institution()),
                        new PageRequest(0, 50, "requestedAt", true), new InvoiceVoidFilter(status, null, null), now)
                        .items().stream().map(file -> file.request().id()).toList());
    }

    @Test
    void theSqlStatusFilterDerivesPendingAndExpiredFromTheClockAndApprovedAndRejectedFromTheDecision() throws SQLException {
        Pay pay = seedInvoicing(3);
        activeNoteRange(pay, EST, POINT, 1, 1000, today().plusDays(300));
        Invoiced waiting = invoicedFor(pay, 0);
        Invoiced approvedOne = invoicedFor(pay, 1);
        Invoiced rejectedOne = invoicedFor(pay, 2);
        InvoiceVoidRequestView pending = ask(waiting, "ask-1");
        InvoiceVoidRequestView approvedAsked = ask(approvedOne, "ask-2");
        InvoiceVoidRequestView rejectedAsked = ask(rejectedOne, "ask-3");
        approve(approvedOne, approvedAsked.id(), "dec-1");
        decideInvoiceVoid().reject(pay.administrator(), request(), "dec-2", rejectedAsked.id());
        Instant lastMoment = pending.requestedAt().plus(InvoiceVoidRequest.VALIDITY);
        Instant everyone = lastMoment.plus(Duration.ofDays(30));

        // No status: every request, as before.
        assertThat(listed(pay, null, lastMoment)).containsExactlyInAnyOrder(pending.id(), approvedAsked.id(), rejectedAsked.id());
        // At the 72nd hour a request nobody decided still waits (ge), one microsecond later it expired (lt).
        assertThat(listed(pay, "PENDING", lastMoment)).containsExactly(pending.id());
        assertThat(listed(pay, "EXPIRED", lastMoment)).isEmpty();
        Instant justAfter = lastMoment.plus(1, ChronoUnit.MICROS);
        assertThat(listed(pay, "PENDING", justAfter)).isEmpty();
        assertThat(listed(pay, "EXPIRED", justAfter)).containsExactly(pending.id());
        Instant justBefore = lastMoment.minus(1, ChronoUnit.MICROS);
        assertThat(listed(pay, "PENDING", justBefore)).containsExactly(pending.id());
        assertThat(listed(pay, "EXPIRED", justBefore)).isEmpty();
        // A decision wins over the clock: decided requests never wait nor expire.
        assertThat(listed(pay, "APPROVED", everyone)).containsExactly(approvedAsked.id());
        assertThat(listed(pay, "REJECTED", everyone)).containsExactly(rejectedAsked.id());
        assertThat(listed(pay, "PENDING", everyone)).isEmpty();
        assertThat(listed(pay, "EXPIRED", everyone)).containsExactly(pending.id());
        assertThat(listed(pay, "APPROVED", lastMoment)).containsExactly(approvedAsked.id());
        assertThat(listed(pay, "REJECTED", lastMoment)).containsExactly(rejectedAsked.id());
    }

    // --- the races ---

    @Test
    void twoSimultaneousApprovalsLeaveOneDecisionAndAnAlreadyDecidedForTheOther() throws Exception {
        Invoiced i = invoiced();
        InvoiceVoidRequestView asked = ask(i, "ask-1");
        AuthenticatedActor otherDecider = actorOf(i.pay().institution(), "accounting");

        List<Object> results = race(2, n -> n == 0 ? approve(i, asked.id(), "dec-a")
                : decideInvoiceVoid().approve(otherDecider, request(), "dec-b", asked.id()));

        assertThat(results.stream().filter(r -> r instanceof InvoiceVoidRequestView)).hasSize(1);
        assertThat(results.stream().filter(r -> !(r instanceof InvoiceVoidRequestView)))
                .allMatch(r -> r instanceof InvoiceVoidRequestDecidedException);
        assertThat(count(i, "select count(*) from invoicing_invoice_void_decision where institution_id = ?", i.pay().institution()))
                .isOne();
        assertThat(invoiceStatus(i)).isEqualTo("voided");
    }

    @Test
    void anApprovalRacingACreditNoteLeavesOneCoherentOutcome() throws Exception {
        Invoiced i = invoiced();
        InvoiceVoidRequestView asked = ask(i, "ask-1");

        List<Object> results = race(2, n -> n == 0 ? approve(i, asked.id(), "dec-a")
                : issueCreditNote().issue(i.pay().accountant(), request(), "note-a", new IssueCreditNote.Command(i.invoice().id(),
                        List.of(new IssueCreditNote.LineRequest(1, "100.00", "HNL")), "amount_error", null)));

        boolean approved = results.get(0) instanceof InvoiceVoidRequestView;
        boolean credited = results.get(1) instanceof CreditNoteView;
        assertThat(approved ^ credited).as("exactly one of the two commits: " + results).isTrue();
        assertThat(invoiceStatus(i)).isEqualTo(approved ? "voided" : "credited");
        assertThat(approved ? results.get(1) : results.get(0))
                .isInstanceOf(approved ? CreditNoteInvoiceVoidedException.class : InvoiceHasCreditNotesException.class);
        assertThat(count(i, "select count(*) from invoicing_invoice_void_decision where institution_id = ?", i.pay().institution()))
                .isEqualTo(approved ? 1 : 0);
    }

    private List<Object> race(int threads, IntFunction<Object> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Object>> futures = new ArrayList<>();
            for (int n = 0; n < threads; n++) {
                int index = n;
                Callable<Object> call = () -> {
                    ready.countDown();
                    go.await();
                    try {
                        return task.apply(index);
                    } catch (RuntimeException e) {
                        return e;
                    }
                };
                futures.add(pool.submit(call));
            }
            ready.await();
            go.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
