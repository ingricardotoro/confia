package com.confia.invoicing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.invoicing.domain.FiscalDocumentAlreadyVoidedException;
import com.confia.invoicing.domain.FiscalDocumentStatus;
import com.confia.invoicing.domain.FiscalDocumentType;
import com.confia.invoicing.domain.IdempotencyKeyRequiredException;
import com.confia.invoicing.domain.InvalidCaiRangeValueException;
import com.confia.invoicing.domain.InvalidInvoiceVoidValueException;
import com.confia.invoicing.domain.InvoiceHasCreditNotesException;
import com.confia.invoicing.domain.InvoiceVoidIssuerDecidesException;
import com.confia.invoicing.domain.InvoiceVoidPendingExistsException;
import com.confia.invoicing.domain.InvoiceVoidReasonInvalidException;
import com.confia.invoicing.domain.InvoiceVoidRequestDecidedException;
import com.confia.invoicing.domain.InvoiceVoidRequestExpiredException;
import com.confia.invoicing.domain.InvoiceVoidRequesterDecidesException;
import com.confia.invoicing.domain.InvoiceVoidStatus;
import com.confia.invoicing.domain.InvoiceVoidWindowClosedException;
import com.confia.invoicing.domain.ResourceNotFoundException;
import com.confia.invoicing.domain.VoidableInvoice;
import com.confia.kernel.InstitutionId;
import com.confia.payments.application.api.InvoiceablePayments;
import com.confia.shared.audit.AuditEntry;
import com.confia.shared.audit.AuditLogWriter;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.AuthenticationMethod;
import com.confia.shared.security.IdempotencyPayloadMismatchException;
import com.confia.shared.security.TransactionRunner;
import com.confia.support.JdbcStubTransactions;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The request to void an invoice, its decision and their reads over in-memory ports (docs/cortes/invoicing-invoice-voids.md): what each
 * rule answers, what is stored, in which order the invoice is locked, which audit entry is written (the CODE of the reason, never its
 * text) and what a refusal leaves untouched. The time is the clock of the database, which the test sets. People and numbers are fictional.
 */
class InvoiceVoidUseCasesTest {

    /** 09:00 in Honduras on 2026-12-10; the Honduras day ends at 2026-12-11T06:00:00Z. */
    private static final Instant ISSUED = Instant.parse("2026-12-10T15:00:00Z");
    private static final String TEXT = "El nombre del receptor se digito mal en la factura";
    private static final String PRIVATE_WORDS = "Texto privado que nombra a alguien";

    private final List<String> transactionCalls = new ArrayList<>();
    private final List<AuditEntry> audit = new ArrayList<>();
    private final TransactionRunner runner = JdbcStubTransactions.runner(transactionCalls);
    private final AuditLogWriter auditWriter = audit::add;
    private final UUID institutionUuid = UUID.randomUUID();
    private final InstitutionId institution = new InstitutionId(institutionUuid);
    private final AuthenticatedActor issuer = actor();
    private final AuthenticatedActor requester = actor();
    private final AuthenticatedActor decider = actor();
    private final String requestId = UUID.randomUUID().toString();
    private final InMemoryInvoiceVoids voids = new InMemoryInvoiceVoids(Instant.parse("2026-12-10T16:00:00Z"));
    private final InMemoryFiscalDocuments documents = new InMemoryFiscalDocuments();
    private final Set<UUID> readablePayments = new HashSet<>();
    private final UUID invoiceId = UUID.randomUUID();
    private final UUID paymentId = UUID.randomUUID();

    private final InvoiceablePayments payments = new InvoiceablePayments() {
        @Override
        public Optional<PaymentFacts> lockForInvoicing(AuthenticatedActor actor, InstitutionId inst, UUID id) {
            return Optional.empty();
        }

        @Override
        public boolean canRead(AuthenticatedActor actor, InstitutionId inst, UUID id) {
            return readablePayments.contains(id);
        }

        @Override
        public Optional<PaymentFacts> find(AuthenticatedActor actor, InstitutionId inst, UUID id) {
            return Optional.empty();
        }

        @Override
        public Optional<Set<UUID>> restrictedTo(AuthenticatedActor actor, InstitutionId inst) {
            return Optional.empty();
        }
    };

    private final RequestInvoiceVoid request = new RequestInvoiceVoid(runner, voids, payments, auditWriter);
    private final DecideInvoiceVoid decide = new DecideInvoiceVoid(runner, voids, documents, payments, auditWriter);
    private final ViewInvoiceVoidRequests view = new ViewInvoiceVoidRequests(runner, voids, payments);

    private AuthenticatedActor actor() {
        return new AuthenticatedActor(UUID.randomUUID(), institutionUuid, UUID.randomUUID(), UUID.randomUUID(),
                Set.of(AuthenticationMethod.PASSWORD), ISSUED, ISSUED.plusSeconds(900));
    }

    private InvoiceVoidUseCasesTest() {
        readablePayments.add(paymentId);
        invoiceIs(FiscalDocumentStatus.ISSUED, false);
    }

    private void invoiceIs(FiscalDocumentStatus status, boolean hasCreditNotes) {
        voids.invoices.put(invoiceId, new InvoiceVoidRepository.LockedInvoice(new VoidableInvoice(invoiceId,
                FiscalDocumentType.INVOICE, status, issuer.accountId(), ISSUED, hasCreditNotes), paymentId, "001-002-03-00000007"));
    }

    private InvoiceVoidRequestView asked(String key) {
        return request.request(requester, requestId, key, invoiceId, "receiver_data_error", TEXT);
    }

    private String state() {
        return voids.counts() + "|" + documents.voided.size() + "|" + audit.size();
    }

    // --- the request ---

    @Test
    void aRequestStoresTheReasonAndTheTimeOfTheDatabaseAndAuditsTheCodeAlone() {
        InvoiceVoidRequestView made = request.request(requester, requestId, "key-1", invoiceId, "other", PRIVATE_WORDS + " otra vez");

        assertThat(made.status()).isEqualTo(InvoiceVoidStatus.PENDING);
        assertThat(made.requestedAt()).as("the clock of the database").isEqualTo(voids.now);
        assertThat(made.expiresAt()).isEqualTo(voids.now.plus(Duration.ofHours(72)));
        assertThat(made.requestedBy()).isEqualTo(requester.accountId());
        assertThat(made.invoiceNumber()).isEqualTo("001-002-03-00000007");
        assertThat(made.decision()).isNull();
        assertThat(voids.counts()).isEqualTo("1:0");
        assertThat(voids.events).as("the invoice is locked before the request is written").containsExactly("lock", "insertRequest");
        assertThat(transactionCalls).containsExactly("commit");
        assertThat(audit).singleElement().satisfies(entry -> {
            assertThat(entry.action()).isEqualTo("invoicing.invoice-void.requested");
            assertThat(entry.entityType()).isEqualTo("invoicing.fiscal_document");
            assertThat(entry.entityId()).isEqualTo(invoiceId.toString());
            assertThat(entry.actorId()).isEqualTo(requester.accountId());
            assertThat(entry.reason()).as("the code of the reason").isEqualTo("other");
            assertThat(entry.afterValue()).doesNotContain(PRIVATE_WORDS).contains("\"reason\":\"other\"");
            assertThat(entry.beforeValue()).doesNotContain(PRIVATE_WORDS);
            assertThat(entry.approverId()).isNull();
        });
        assertThat(made.toString()).as("the text may name a person").doesNotContain(PRIVATE_WORDS);
    }

    @Test
    void theOneWhoIssuedTheInvoiceMayAskToVoidIt() {
        InvoiceVoidRequestView made = request.request(issuer, requestId, "key-1", invoiceId, "issued_in_error", TEXT);

        assertThat(made.requestedBy()).isEqualTo(made.issuedBy());
    }

    @Test
    void aMissingKeyIsRefusedBeforeAnyTransaction() {
        assertThatThrownBy(() -> request.request(requester, requestId, null, invoiceId, "other", TEXT))
                .isInstanceOf(IdempotencyKeyRequiredException.class);
        assertThat(transactionCalls).isEmpty();
    }

    @Test
    void theSameKeyAndTheSameRequestAnswerTheSameRequestWithoutWritingTwice() {
        InvoiceVoidRequestView first = asked("key-1");
        String before = state();

        InvoiceVoidRequestView second = asked("key-1");

        assertThat(second.id()).isEqualTo(first.id());
        assertThat(state()).as("nothing more was written, and nothing audited twice").isEqualTo(before);
    }

    @Test
    void theSameKeyWithAnotherBodyOrAnotherPersonIsRefused() {
        asked("key-1");
        String before = state();

        assertThatThrownBy(() -> request.request(requester, requestId, "key-1", invoiceId, "other", TEXT))
                .isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThatThrownBy(() -> request.request(requester, requestId, "key-1", invoiceId, "receiver_data_error", TEXT + "."))
                .isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThatThrownBy(() -> request.request(decider, requestId, "key-1", invoiceId, "receiver_data_error", TEXT))
                .isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThat(state()).isEqualTo(before);
    }

    @Test
    void aRequestThatLosesTheRaceForItsKeyAnswersTheReplayOfTheWinner() {
        InvoiceVoidRequestView winner = asked("key-1");
        voids.loseTheNextRace = true;

        // The second pass finds the winner by key, so it is a replay, never an internal error.
        assertThat(asked("key-1").id()).isEqualTo(winner.id());
    }

    @Test
    void aRequestForAnUnknownInvoiceOrOneOutOfTheReachOfTheActorIsAbsent() {
        assertThatThrownBy(() -> request.request(requester, requestId, "key-1", UUID.randomUUID(), "other", TEXT))
                .isInstanceOf(ResourceNotFoundException.class);
        readablePayments.clear();
        assertThatThrownBy(() -> asked("key-2")).isInstanceOf(ResourceNotFoundException.class);
        assertThat(state()).isEqualTo("0:0|0|0");
    }

    @Test
    void aSecondRequestWhileTheFirstIsPendingIsRefusedAndALaterOneIsAllowedAfterARejection() {
        InvoiceVoidRequestView first = asked("key-1");

        assertThatThrownBy(() -> asked("key-2")).isInstanceOf(InvoiceVoidPendingExistsException.class);

        decide.reject(decider, requestId, "key-3", first.id());
        assertThat(asked("key-4").status()).isEqualTo(InvoiceVoidStatus.PENDING);
    }

    @Test
    void aRequestAfterTheHondurasDayOfTheIssuanceIsRefused() {
        voids.now = Instant.parse("2026-12-11T06:00:00Z");

        assertThatThrownBy(() -> asked("key-1")).isInstanceOf(InvoiceVoidWindowClosedException.class);

        voids.now = Instant.parse("2026-12-11T05:59:59Z");
        assertThat(asked("key-2").status()).as("the last second of the day is still the day").isEqualTo(InvoiceVoidStatus.PENDING);
    }

    @Test
    void aRequestForAnInvoiceThatIsCreditedOrHasNotesOrIsVoidedIsRefusedWithItsOwnCode() {
        invoiceIs(FiscalDocumentStatus.ISSUED, true);
        assertThatThrownBy(() -> asked("key-1")).isInstanceOf(InvoiceHasCreditNotesException.class);
        invoiceIs(FiscalDocumentStatus.CREDITED, false);
        assertThatThrownBy(() -> asked("key-2")).isInstanceOf(InvoiceHasCreditNotesException.class);
        invoiceIs(FiscalDocumentStatus.VOIDED, false);
        assertThatThrownBy(() -> asked("key-3")).isInstanceOf(FiscalDocumentAlreadyVoidedException.class);
        assertThat(state()).isEqualTo("0:0|0|0");
    }

    @Test
    void aTextOutsideTheBoundsOrAReasonOutsideTheCatalogIsRefused() {
        assertThatThrownBy(() -> request.request(requester, requestId, "key-1", invoiceId, "other", "demasiado corto"))
                .isInstanceOf(InvoiceVoidReasonInvalidException.class);
        assertThatThrownBy(() -> request.request(requester, requestId, "key-2", invoiceId, "amount_error", TEXT))
                .isInstanceOf(InvoiceVoidReasonInvalidException.class);
        assertThatThrownBy(() -> request.request(requester, requestId, "key-3", invoiceId, "other", null))
                .isInstanceOf(InvoiceVoidReasonInvalidException.class);
        assertThat(state()).isEqualTo("0:0|0|0");
    }

    // --- the decision ---

    @Test
    void anApprovalWritesTheDecisionMovesTheInvoiceAndAuditsTheTwoPeopleWithTheCodeAlone() {
        InvoiceVoidRequestView asked = request.request(requester, requestId, "key-1", invoiceId, "other", PRIVATE_WORDS + " otra vez");
        voids.events.clear();
        voids.now = Instant.parse("2026-12-10T20:00:00Z");

        InvoiceVoidRequestView approved = decide.approve(decider, requestId, "key-2", asked.id());

        assertThat(approved.status()).isEqualTo(InvoiceVoidStatus.APPROVED);
        assertThat(approved.decision().outcome()).isEqualTo("APPROVED");
        assertThat(approved.decision().decidedBy()).isEqualTo(decider.accountId());
        assertThat(approved.decision().decidedAt()).as("the clock of the database").isEqualTo(voids.now);
        assertThat(voids.counts()).isEqualTo("1:1");
        assertThat(documents.voided).containsExactly(invoiceId);
        assertThat(voids.events).as("the invoice is locked before the decision is written").containsExactly("lock", "insertDecision");
        assertThat(audit).hasSize(2);
        assertThat(audit.get(1)).satisfies(entry -> {
            assertThat(entry.action()).isEqualTo("invoicing.invoice-void.approved");
            assertThat(entry.actorId()).isEqualTo(decider.accountId());
            assertThat(entry.approverId()).isEqualTo(decider.accountId());
            assertThat(entry.entityId()).isEqualTo(invoiceId.toString());
            assertThat(entry.reason()).isEqualTo("other");
            assertThat(entry.beforeValue()).contains("\"status\":\"issued\"");
            assertThat(entry.afterValue()).contains("\"status\":\"voided\"").contains("\"requestedBy\":\"" + requester.accountId())
                    .contains("\"decidedBy\":\"" + decider.accountId()).doesNotContain(PRIVATE_WORDS);
        });
    }

    @Test
    void aRejectionWritesTheDecisionAndLeavesTheInvoiceAsItWas() {
        InvoiceVoidRequestView asked = asked("key-1");

        InvoiceVoidRequestView rejected = decide.reject(decider, requestId, "key-2", asked.id());

        assertThat(rejected.status()).isEqualTo(InvoiceVoidStatus.REJECTED);
        assertThat(documents.voided).isEmpty();
        assertThat(audit.get(1).action()).isEqualTo("invoicing.invoice-void.rejected");
        assertThat(audit.get(1).afterValue()).contains("\"status\":\"issued\"");
        assertThat(audit.get(1).reason()).isEqualTo("receiver_data_error");
    }

    @Test
    void theOneWhoIssuedTheInvoiceNeverDecidesItsVoid() {
        InvoiceVoidRequestView asked = asked("key-1");
        String before = state();

        assertThatThrownBy(() -> decide.approve(issuer, requestId, "key-2", asked.id()))
                .isInstanceOf(InvoiceVoidIssuerDecidesException.class);
        assertThatThrownBy(() -> decide.reject(issuer, requestId, "key-3", asked.id()))
                .isInstanceOf(InvoiceVoidIssuerDecidesException.class);
        assertThat(state()).isEqualTo(before);
        assertThat(transactionCalls).as("the refusals roll back").contains("rollback");
    }

    @Test
    void theOneWhoAskedNeverDecidesItsVoid() {
        InvoiceVoidRequestView asked = asked("key-1");
        String before = state();

        assertThatThrownBy(() -> decide.approve(requester, requestId, "key-2", asked.id()))
                .isInstanceOf(InvoiceVoidRequesterDecidesException.class);
        assertThatThrownBy(() -> decide.reject(requester, requestId, "key-3", asked.id()))
                .isInstanceOf(InvoiceVoidRequesterDecidesException.class);
        assertThat(state()).isEqualTo(before);
    }

    @Test
    void aRequestIsDecidedOnceWhateverTheKey() {
        InvoiceVoidRequestView asked = asked("key-1");
        decide.approve(decider, requestId, "key-2", asked.id());
        String before = state();

        assertThatThrownBy(() -> decide.approve(actor(), requestId, "key-3", asked.id()))
                .isInstanceOf(InvoiceVoidRequestDecidedException.class);
        assertThatThrownBy(() -> decide.reject(actor(), requestId, "key-4", asked.id()))
                .isInstanceOf(InvoiceVoidRequestDecidedException.class);
        assertThat(state()).isEqualTo(before);
    }

    @Test
    void aRequestOlderThan72HoursCannotBeDecidedButTheLastInstantCan() {
        InvoiceVoidRequestView asked = asked("key-1");
        voids.now = asked.requestedAt().plus(Duration.ofHours(72)).plusNanos(1_000);

        assertThatThrownBy(() -> decide.reject(decider, requestId, "key-2", asked.id()))
                .isInstanceOf(InvoiceVoidRequestExpiredException.class);
        assertThatThrownBy(() -> decide.approve(decider, requestId, "key-3", asked.id()))
                .isInstanceOf(InvoiceVoidRequestExpiredException.class);
        assertThat(view.get(decider, requestId, asked.id()).status()).as("it reads as expired").isEqualTo(InvoiceVoidStatus.EXPIRED);

        voids.now = asked.requestedAt().plus(Duration.ofHours(72));
        assertThat(decide.reject(decider, requestId, "key-4", asked.id()).status()).as("up to and including the 72nd hour")
                .isEqualTo(InvoiceVoidStatus.REJECTED);
    }

    @Test
    void anApprovalOnAnotherHondurasDayThanTheIssuanceIsRefusedButARejectionIsNot() {
        InvoiceVoidRequestView asked = asked("key-1");
        voids.now = Instant.parse("2026-12-11T06:00:00Z");

        assertThatThrownBy(() -> decide.approve(decider, requestId, "key-2", asked.id()))
                .isInstanceOf(InvoiceVoidWindowClosedException.class);
        assertThat(documents.voided).isEmpty();
        assertThat(decide.reject(decider, requestId, "key-3", asked.id()).status()).isEqualTo(InvoiceVoidStatus.REJECTED);
    }

    @Test
    void anApprovalOfAnInvoiceThatGotCreditNotesOrWasVoidedMeanwhileIsRefused() {
        InvoiceVoidRequestView asked = asked("key-1");
        invoiceIs(FiscalDocumentStatus.CREDITED, true);
        assertThatThrownBy(() -> decide.approve(decider, requestId, "key-2", asked.id()))
                .isInstanceOf(InvoiceHasCreditNotesException.class);
        invoiceIs(FiscalDocumentStatus.VOIDED, false);
        assertThatThrownBy(() -> decide.approve(decider, requestId, "key-3", asked.id()))
                .isInstanceOf(FiscalDocumentAlreadyVoidedException.class);
        assertThat(documents.voided).isEmpty();
    }

    @Test
    void theSameKeyAndTheSameDecisionAnswerTheSameDecisionAndAnotherRequestIsRefused() {
        InvoiceVoidRequestView asked = asked("key-1");
        InvoiceVoidRequestView approved = decide.approve(decider, requestId, "key-2", asked.id());
        String before = state();

        InvoiceVoidRequestView again = decide.approve(decider, requestId, "key-2", asked.id());

        assertThat(again.decision().outcome()).isEqualTo("APPROVED");
        assertThat(again.id()).isEqualTo(approved.id());
        assertThat(state()).as("nothing written or audited twice").isEqualTo(before);
        assertThatThrownBy(() -> decide.reject(decider, requestId, "key-2", asked.id()))
                .as("the same key for the opposite decision").isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThatThrownBy(() -> decide.approve(actor(), requestId, "key-2", asked.id()))
                .as("the same key for another person").isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThat(state()).isEqualTo(before);
    }

    @Test
    void aDecisionThatLosesTheRaceForItsKeyAnswersTheReplayOfTheWinner() {
        InvoiceVoidRequestView asked = asked("key-1");
        decide.approve(decider, requestId, "key-2", asked.id());
        voids.loseTheNextRace = true;

        assertThat(decide.approve(decider, requestId, "key-2", asked.id()).status()).isEqualTo(InvoiceVoidStatus.APPROVED);
    }

    @Test
    void aMissingKeyOrAnUnknownRequestOrOneOutOfReachIsRefused() {
        InvoiceVoidRequestView asked = asked("key-1");
        assertThatThrownBy(() -> decide.approve(decider, requestId, null, asked.id()))
                .isInstanceOf(IdempotencyKeyRequiredException.class);
        assertThatThrownBy(() -> decide.approve(decider, requestId, "key-2", UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);
        readablePayments.clear();
        assertThatThrownBy(() -> decide.approve(decider, requestId, "key-3", asked.id()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(documents.voided).isEmpty();
    }

    // --- the reads ---

    @Test
    void theListFiltersByDerivedStatusAndHidesWhatIsOutOfReach() {
        InvoiceVoidRequestView asked = asked("key-1");

        assertThat(view.list(decider, requestId, 0, 50, null, "PENDING", null).items()).extracting(InvoiceVoidRequestView::id)
                .containsExactly(asked.id());
        assertThat(view.list(decider, requestId, 0, 50, null, "APPROVED", null).items()).isEmpty();
        voids.now = asked.requestedAt().plus(Duration.ofHours(73));
        assertThat(view.list(decider, requestId, 0, 50, null, "EXPIRED", null).items()).extracting(InvoiceVoidRequestView::status)
                .containsExactly(InvoiceVoidStatus.EXPIRED);
        assertThat(view.list(decider, requestId, 0, 50, "requestedAt,asc", null, invoiceId).total()).isOne();
        assertThatThrownBy(() -> view.list(decider, requestId, 0, 50, "reasonText", null, null))
                .isInstanceOf(InvalidCaiRangeValueException.class);
        for (String unknown : new String[] {"UNKNOWN", "pending", " PENDING", "PENDING ", ""}) {
            assertThatThrownBy(() -> view.list(decider, requestId, 0, 50, null, unknown, null)).as("[" + unknown + "]")
                    .isInstanceOf(InvalidInvoiceVoidValueException.class).isNotInstanceOf(InvalidCaiRangeValueException.class);
        }
        readablePayments.clear();
        assertThatThrownBy(() -> view.get(decider, requestId, asked.id())).isInstanceOf(ResourceNotFoundException.class);
    }
}
