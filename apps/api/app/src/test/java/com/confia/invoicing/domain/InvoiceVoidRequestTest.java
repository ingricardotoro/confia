package com.confia.invoicing.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The void request of an invoice and its decision (docs/cortes/invoicing-invoice-voids.md). The values are PROVISIONAL, pending the
 * accountant (risk R02): the same-day limit, the 72 hours, the catalog of reasons and that an invoice with credit notes is not voided.
 * Honduras is UTC-6 with no daylight saving, so its midnight is 06:00 UTC.
 */
class InvoiceVoidRequestTest {

    static final UUID INVOICE = UUID.fromString("00000000-0000-0000-0000-0000000000f1");
    static final UUID ISSUER = UUID.fromString("00000000-0000-0000-0000-00000000e001");
    static final UUID REQUESTER = UUID.fromString("00000000-0000-0000-0000-00000000e002");
    static final UUID DECIDER = UUID.fromString("00000000-0000-0000-0000-00000000e003");
    /** 10:00 in Honduras on 2026-12-23. */
    static final Instant ISSUED_AT = Instant.parse("2026-12-23T16:00:00Z");
    static final Instant REQUESTED_AT = Instant.parse("2026-12-23T17:00:00Z");
    static final String TEXT = "The receiver name was typed wrong";
    static final String EMOJI = new String(Character.toChars(0x1F600));

    static VoidableInvoice invoice(FiscalDocumentStatus status, boolean hasCreditNotes) {
        return new VoidableInvoice(INVOICE, FiscalDocumentType.INVOICE, status, ISSUER, ISSUED_AT, hasCreditNotes);
    }

    static VoidableInvoice issued() {
        return invoice(FiscalDocumentStatus.ISSUED, false);
    }

    static InvoiceVoidRequest requested() {
        return InvoiceVoidRequest.open(UUID.randomUUID(), issued(), InvoiceVoidReason.ISSUED_IN_ERROR, TEXT, REQUESTER,
                REQUESTED_AT, List.of());
    }

    // --- Opening the request ---

    @Test
    void anIssuedInvoiceWithoutNotesIsRequestedTheSameDayAndTheRequestIsPending() {
        InvoiceVoidRequest request = requested();

        assertThat(request.invoiceId()).isEqualTo(INVOICE);
        assertThat(request.reason()).isEqualTo(InvoiceVoidReason.ISSUED_IN_ERROR);
        assertThat(request.reasonText()).isEqualTo(TEXT);
        assertThat(request.requestedBy()).isEqualTo(REQUESTER);
        assertThat(request.requestedAt()).isEqualTo(REQUESTED_AT);
        assertThat(request.decision()).isEmpty();
        assertThat(request.status(REQUESTED_AT)).isEqualTo(InvoiceVoidStatus.PENDING);
        assertThat(request.expiresAt()).isEqualTo(REQUESTED_AT.plus(Duration.ofHours(72)));
    }

    @Test
    void theIssuerMayAskToVoidItsOwnInvoiceBecauseOnlyTheDecisionIsSegregated() {
        InvoiceVoidRequest request = InvoiceVoidRequest.open(UUID.randomUUID(), issued(), InvoiceVoidReason.OTHER, TEXT, ISSUER,
                REQUESTED_AT, List.of());

        assertThat(request.requestedBy()).isEqualTo(ISSUER);
    }

    @Test
    void theRequestIsKeptToTheMicrosecondLikeTheDatabaseKeepsIt() {
        InvoiceVoidRequest request = InvoiceVoidRequest.open(UUID.randomUUID(), issued(), InvoiceVoidReason.OTHER, TEXT,
                REQUESTER, Instant.parse("2026-12-23T17:00:00.123456789Z"), List.of());

        assertThat(request.requestedAt()).isEqualTo(Instant.parse("2026-12-23T17:00:00.123456Z"));
    }

    @Test
    void aVoidedInvoiceIsAlreadyVoided() {
        assertThatThrownBy(() -> InvoiceVoidRequest.open(UUID.randomUUID(), invoice(FiscalDocumentStatus.VOIDED, false),
                InvoiceVoidReason.OTHER, TEXT, REQUESTER, REQUESTED_AT, List.of()))
                .isInstanceOf(FiscalDocumentAlreadyVoidedException.class)
                .extracting("code").isEqualTo("fiscal-document-already-voided");
    }

    @Test
    void aCreditedInvoiceOrOneWithNotesIsCorrectedWithACreditNoteNotVoided() {
        assertThatThrownBy(() -> InvoiceVoidRequest.open(UUID.randomUUID(), invoice(FiscalDocumentStatus.CREDITED, true),
                InvoiceVoidReason.OTHER, TEXT, REQUESTER, REQUESTED_AT, List.of()))
                .isInstanceOf(InvoiceHasCreditNotesException.class).extracting("code").isEqualTo("invoice-has-credit-notes");
        assertThatThrownBy(() -> InvoiceVoidRequest.open(UUID.randomUUID(), invoice(FiscalDocumentStatus.ISSUED, true),
                InvoiceVoidReason.OTHER, TEXT, REQUESTER, REQUESTED_AT, List.of()))
                .isInstanceOf(InvoiceHasCreditNotesException.class);
        assertThatThrownBy(() -> InvoiceVoidRequest.open(UUID.randomUUID(), invoice(FiscalDocumentStatus.CREDITED, false),
                InvoiceVoidReason.OTHER, TEXT, REQUESTER, REQUESTED_AT, List.of()))
                .isInstanceOf(InvoiceHasCreditNotesException.class);
    }

    @Test
    void aCreditNoteIsNotVoidable() {
        assertThatThrownBy(() -> new VoidableInvoice(INVOICE, FiscalDocumentType.CREDIT_NOTE, FiscalDocumentStatus.ISSUED, ISSUER,
                ISSUED_AT, false)).isInstanceOf(InvalidFiscalDocumentException.class);
    }

    @Test
    void theLimitIsTheCalendarDayOfHondurasNotTheDayInUtc() {
        // Issued 21:00 of the 22nd in Honduras (03:00 UTC of the 23rd): a request at 14:00 of the 23rd shares the UTC day
        // and not the Honduras day.
        VoidableInvoice lateEvening = new VoidableInvoice(INVOICE, FiscalDocumentType.INVOICE, FiscalDocumentStatus.ISSUED, ISSUER,
                Instant.parse("2026-12-23T03:00:00Z"), false);
        assertThatThrownBy(() -> InvoiceVoidRequest.open(UUID.randomUUID(), lateEvening, InvoiceVoidReason.OTHER, TEXT, REQUESTER,
                Instant.parse("2026-12-23T20:00:00Z"), List.of()))
                .isInstanceOf(InvoiceVoidWindowClosedException.class).extracting("code").isEqualTo("invoice-void-window-closed");
        // The same evening, a request one minute before Honduras midnight is still in time.
        assertThat(InvoiceVoidRequest.open(UUID.randomUUID(), lateEvening, InvoiceVoidReason.OTHER, TEXT, REQUESTER,
                Instant.parse("2026-12-23T05:59:59.999999Z"), List.of()).status(Instant.parse("2026-12-23T06:00:00Z")))
                .isEqualTo(InvoiceVoidStatus.PENDING);
    }

    @Test
    void theLastMicrosecondOfTheDayIsInTimeAndMidnightOfHondurasIsNot() {
        VoidableInvoice morning = new VoidableInvoice(INVOICE, FiscalDocumentType.INVOICE, FiscalDocumentStatus.ISSUED, ISSUER,
                Instant.parse("2026-12-23T06:00:00Z"), false);
        assertThat(InvoiceVoidRequest.open(UUID.randomUUID(), morning, InvoiceVoidReason.OTHER, TEXT, REQUESTER,
                Instant.parse("2026-12-24T05:59:59.999999Z"), List.of())).isNotNull();
        assertThatThrownBy(() -> InvoiceVoidRequest.open(UUID.randomUUID(), morning, InvoiceVoidReason.OTHER, TEXT, REQUESTER,
                Instant.parse("2026-12-24T06:00:00Z"), List.of())).isInstanceOf(InvoiceVoidWindowClosedException.class);
        // One microsecond before the invoice existed is not "the same day" either.
        assertThatThrownBy(() -> InvoiceVoidRequest.open(UUID.randomUUID(), morning, InvoiceVoidReason.OTHER, TEXT, REQUESTER,
                Instant.parse("2026-12-23T05:59:59.999999Z"), List.of())).isInstanceOf(InvoiceVoidWindowClosedException.class);
    }

    @Test
    void aSecondPendingRequestOfTheSameInvoiceIsRefusedUntilTheFirstIsDecidedOrExpired() {
        InvoiceVoidRequest first = requested();
        Instant later = REQUESTED_AT.plusSeconds(60);
        assertThatThrownBy(() -> InvoiceVoidRequest.open(UUID.randomUUID(), issued(), InvoiceVoidReason.OTHER, TEXT, REQUESTER,
                later, List.of(first)))
                .isInstanceOf(InvoiceVoidPendingExistsException.class).extracting("code").isEqualTo("invoice-void-request-pending");

        // A rejected one no longer counts.
        InvoiceVoidDecision rejection = first.reject(UUID.randomUUID(), issued(), DECIDER, later);
        InvoiceVoidRequest rejected = first.decided(rejection);
        assertThat(InvoiceVoidRequest.open(UUID.randomUUID(), issued(), InvoiceVoidReason.OTHER, TEXT, REQUESTER, later,
                List.of(rejected))).isNotNull();
    }

    @Test
    void theSeventyTwoHourBoundaryIsInclusiveAndTheNextMicrosecondExpires() {
        // A morning invoice so that the 72 hours are not cut short by the day limit of the new request: the limit is exercised
        // on the first request, the expiry on the second.
        InvoiceVoidRequest first = requested();
        Instant exactly = first.expiresAt();
        assertThat(first.status(exactly)).isEqualTo(InvoiceVoidStatus.PENDING);
        assertThat(first.status(exactly.plusNanos(1_000))).isEqualTo(InvoiceVoidStatus.EXPIRED);
        assertThat(first.isPending(exactly)).isTrue();
        assertThat(first.isPending(exactly.plusNanos(1_000))).isFalse();
    }

    @Test
    void theReasonTextHasBetweenTwentyAndFiveHundredCharactersAfterStripping() {
        assertThatThrownBy(() -> open("a".repeat(19))).isInstanceOf(InvoiceVoidReasonInvalidException.class)
                .extracting("code").isEqualTo("invoice-void-reason-invalid");
        assertThat(open("a".repeat(20)).reasonText()).hasSize(20);
        assertThat(open("a".repeat(500)).reasonText()).hasSize(500);
        assertThatThrownBy(() -> open("a".repeat(501))).isInstanceOf(InvoiceVoidReasonInvalidException.class);
        // Spaces around do not count, and neither do they pad a short text.
        assertThat(open("   " + "a".repeat(20) + "   ").reasonText()).hasSize(20);
        assertThatThrownBy(() -> open("   " + "a".repeat(19) + "   ")).isInstanceOf(InvoiceVoidReasonInvalidException.class);
        assertThatThrownBy(() -> open(null)).isInstanceOf(InvoiceVoidReasonInvalidException.class);
        assertThatThrownBy(() -> open(" ".repeat(30))).isInstanceOf(InvoiceVoidReasonInvalidException.class);
    }

    @Test
    void aTextWithAControlOrFormatCharacterIsRefused() {
        assertThatThrownBy(() -> open("The receiver name\nwas typed wrong")).isInstanceOf(InvoiceVoidReasonInvalidException.class);
        assertThatThrownBy(() -> open("The receiver name" + (char) 0 + "was typed wrong")).isInstanceOf(InvoiceVoidReasonInvalidException.class);
        assertThatThrownBy(() -> open("The receiver" + (char) 0x200B + "name was typed wrong")).isInstanceOf(InvoiceVoidReasonInvalidException.class);
        assertThatThrownBy(() -> open("The receiver" + (char) 0x202E + "name was typed wrong")).isInstanceOf(InvoiceVoidReasonInvalidException.class);
    }

    @Test
    void theLengthCountsCharactersNotUtf16Units() {
        // 10 emoji are 20 UTF-16 units and 10 characters: too short. 20 emoji are 20 characters: enough.
        assertThatThrownBy(() -> open(EMOJI.repeat(10))).isInstanceOf(InvoiceVoidReasonInvalidException.class);
        assertThat(open(EMOJI.repeat(20)).reasonText().codePointCount(0, 40)).isEqualTo(20);
        assertThat(open(EMOJI.repeat(500)).reasonText()).isNotEmpty();
        assertThatThrownBy(() -> open(EMOJI.repeat(501))).isInstanceOf(InvoiceVoidReasonInvalidException.class);
    }

    private static InvoiceVoidRequest open(String text) {
        return InvoiceVoidRequest.open(UUID.randomUUID(), issued(), InvoiceVoidReason.OTHER, text, REQUESTER, REQUESTED_AT,
                List.of());
    }

    // --- Approving ---

    @Test
    void anotherPersonApprovesInTimeAndTheInvoiceBecomesVoided() {
        InvoiceVoidRequest request = requested();
        Instant at = REQUESTED_AT.plus(Duration.ofHours(2));

        InvoiceVoidDecision decision = request.approve(UUID.randomUUID(), issued(), DECIDER, at);

        assertThat(decision.outcome()).isEqualTo(InvoiceVoidOutcome.APPROVED);
        assertThat(decision.requestId()).isEqualTo(request.id());
        assertThat(decision.decidedBy()).isEqualTo(DECIDER);
        assertThat(decision.decidedAt()).isEqualTo(at);
        assertThat(decision.invoiceStatusAfter(FiscalDocumentStatus.ISSUED)).isEqualTo(FiscalDocumentStatus.VOIDED);
        assertThat(request.decided(decision).status(at)).isEqualTo(InvoiceVoidStatus.APPROVED);
        assertThat(request.decided(decision).decision()).contains(decision);
    }

    @Test
    void theIssuerNeverDecides() {
        assertThatThrownBy(() -> requested().approve(UUID.randomUUID(), issued(), ISSUER, REQUESTED_AT.plusSeconds(1)))
                .isInstanceOf(InvoiceVoidIssuerDecidesException.class).extracting("code")
                .isEqualTo("invoice-void-issuer-cannot-decide");
        assertThatThrownBy(() -> requested().reject(UUID.randomUUID(), issued(), ISSUER, REQUESTED_AT.plusSeconds(1)))
                .isInstanceOf(InvoiceVoidIssuerDecidesException.class);
    }

    @Test
    void theRequesterNeverDecides() {
        assertThatThrownBy(() -> requested().approve(UUID.randomUUID(), issued(), REQUESTER, REQUESTED_AT.plusSeconds(1)))
                .isInstanceOf(InvoiceVoidRequesterDecidesException.class).extracting("code")
                .isEqualTo("invoice-void-requester-cannot-decide");
        assertThatThrownBy(() -> requested().reject(UUID.randomUUID(), issued(), REQUESTER, REQUESTED_AT.plusSeconds(1)))
                .isInstanceOf(InvoiceVoidRequesterDecidesException.class);
    }

    @Test
    void whenTheRequesterIsTheIssuerTheTwoRulesStillRefuseTheSamePerson() {
        InvoiceVoidRequest byIssuer = InvoiceVoidRequest.open(UUID.randomUUID(), issued(), InvoiceVoidReason.OTHER, TEXT, ISSUER,
                REQUESTED_AT, List.of());

        assertThatThrownBy(() -> byIssuer.approve(UUID.randomUUID(), issued(), ISSUER, REQUESTED_AT.plusSeconds(1)))
                .isInstanceOf(InvoiceVoidIssuerDecidesException.class);
        assertThat(byIssuer.approve(UUID.randomUUID(), issued(), DECIDER, REQUESTED_AT.plusSeconds(1)).outcome())
                .isEqualTo(InvoiceVoidOutcome.APPROVED);
    }

    @Test
    void aRequestIsDecidedAtMostOnce() {
        InvoiceVoidRequest request = requested();
        InvoiceVoidRequest decided = request.decided(request.approve(UUID.randomUUID(), issued(), DECIDER,
                REQUESTED_AT.plusSeconds(1)));

        assertThatThrownBy(() -> decided.approve(UUID.randomUUID(), issued(), UUID.randomUUID(), REQUESTED_AT.plusSeconds(2)))
                .isInstanceOf(InvoiceVoidRequestDecidedException.class).extracting("code")
                .isEqualTo("invoice-void-request-already-decided");
        assertThatThrownBy(() -> decided.reject(UUID.randomUUID(), issued(), UUID.randomUUID(), REQUESTED_AT.plusSeconds(2)))
                .isInstanceOf(InvoiceVoidRequestDecidedException.class);
    }

    @Test
    void aDecisionAtExactlySeventyTwoHoursIsInTimeAndTheNextMicrosecondIsExpired() {
        InvoiceVoidRequest request = InvoiceVoidRequest.open(UUID.randomUUID(), issued(), InvoiceVoidReason.OTHER, TEXT, REQUESTER,
                REQUESTED_AT, List.of());
        // The decision day check applies to approvals; a rejection shows the expiry alone.
        assertThat(request.reject(UUID.randomUUID(), issued(), DECIDER, request.expiresAt()).outcome())
                .isEqualTo(InvoiceVoidOutcome.REJECTED);
        assertThatThrownBy(() -> request.reject(UUID.randomUUID(), issued(), DECIDER, request.expiresAt().plusNanos(1_000)))
                .isInstanceOf(InvoiceVoidRequestExpiredException.class).extracting("code")
                .isEqualTo("invoice-void-request-expired");
        assertThatThrownBy(() -> request.approve(UUID.randomUUID(), issued(), DECIDER, request.expiresAt().plusNanos(1_000)))
                .isInstanceOf(InvoiceVoidRequestExpiredException.class);
    }

    @Test
    void anApprovalOnAnotherDayOfHondurasIsOutOfTimeEvenWithinTheSeventyTwoHours() {
        InvoiceVoidRequest request = requested();
        // 12:00 of the 24th in Honduras: the request is 19 hours old and the invoice is of the 23rd.
        assertThatThrownBy(() -> request.approve(UUID.randomUUID(), issued(), DECIDER, Instant.parse("2026-12-24T18:00:00Z")))
                .isInstanceOf(InvoiceVoidWindowClosedException.class);
        // The last microsecond of the 23rd in Honduras still counts, and midnight does not.
        assertThat(request.approve(UUID.randomUUID(), issued(), DECIDER, Instant.parse("2026-12-24T05:59:59.999999Z")).outcome())
                .isEqualTo(InvoiceVoidOutcome.APPROVED);
        assertThatThrownBy(() -> request.approve(UUID.randomUUID(), issued(), DECIDER, Instant.parse("2026-12-24T06:00:00Z")))
                .isInstanceOf(InvoiceVoidWindowClosedException.class);
    }

    @Test
    void anInvoiceThatBecameCreditedOrVoidedMeanwhileIsNotApproved() {
        InvoiceVoidRequest request = requested();
        Instant at = REQUESTED_AT.plusSeconds(30);

        assertThatThrownBy(() -> request.approve(UUID.randomUUID(), invoice(FiscalDocumentStatus.CREDITED, true), DECIDER, at))
                .isInstanceOf(InvoiceHasCreditNotesException.class);
        assertThatThrownBy(() -> request.approve(UUID.randomUUID(), invoice(FiscalDocumentStatus.VOIDED, false), DECIDER, at))
                .isInstanceOf(FiscalDocumentAlreadyVoidedException.class);
    }

    @Test
    void theApprovalIsForTheInvoiceOfTheRequest() {
        VoidableInvoice other = new VoidableInvoice(UUID.randomUUID(), FiscalDocumentType.INVOICE, FiscalDocumentStatus.ISSUED,
                ISSUER, ISSUED_AT, false);

        assertThatThrownBy(() -> requested().approve(UUID.randomUUID(), other, DECIDER, REQUESTED_AT.plusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aDecisionBeforeTheRequestIsAProgrammingError() {
        assertThatThrownBy(() -> requested().approve(UUID.randomUUID(), issued(), DECIDER, REQUESTED_AT.minusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // --- Rejecting ---

    @Test
    void aRejectionLeavesTheInvoiceAsItWasAndNeedsNoTimeLimitOfTheDay() {
        InvoiceVoidRequest request = requested();
        // Next day: an approval would be out of time, a rejection is still possible within the 72 hours.
        Instant nextDay = Instant.parse("2026-12-25T18:00:00Z");

        InvoiceVoidDecision rejection = request.reject(UUID.randomUUID(), issued(), DECIDER, nextDay);

        assertThat(rejection.outcome()).isEqualTo(InvoiceVoidOutcome.REJECTED);
        assertThat(rejection.invoiceStatusAfter(FiscalDocumentStatus.ISSUED)).isEqualTo(FiscalDocumentStatus.ISSUED);
        assertThat(rejection.invoiceStatusAfter(FiscalDocumentStatus.CREDITED)).isEqualTo(FiscalDocumentStatus.CREDITED);
        assertThat(request.decided(rejection).status(nextDay)).isEqualTo(InvoiceVoidStatus.REJECTED);
    }

    @Test
    void aDecisionOfAnotherRequestIsNotAttached() {
        InvoiceVoidRequest request = requested();
        InvoiceVoidDecision foreign = requested().reject(UUID.randomUUID(), issued(), DECIDER, REQUESTED_AT.plusSeconds(1));

        assertThatThrownBy(() -> request.decided(foreign)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aStoredRequestCarriesItsDecisionAndTheInvoiceStatusIsDerivedFromIt() {
        UUID id = UUID.randomUUID();
        InvoiceVoidDecision decision = new InvoiceVoidDecision(UUID.randomUUID(), id, InvoiceVoidOutcome.APPROVED, DECIDER,
                REQUESTED_AT.plusSeconds(5));
        InvoiceVoidRequest stored = InvoiceVoidRequest.rehydrate(id, INVOICE, InvoiceVoidReason.PAYMENT_REGISTERED_IN_ERROR, TEXT,
                REQUESTER, REQUESTED_AT, decision);

        assertThat(stored.status(REQUESTED_AT.plus(Duration.ofDays(30)))).as("a decision outlives the 72 hours")
                .isEqualTo(InvoiceVoidStatus.APPROVED);
        assertThat(stored.reason().code()).isEqualTo("payment_registered_in_error");
    }

    @Test
    void theDecisionRefusesWhatItCannotBe() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> new InvoiceVoidDecision(null, id, InvoiceVoidOutcome.APPROVED, DECIDER, REQUESTED_AT))
                .isInstanceOf(NullPointerException.class);
        assertThat(InvoiceVoidOutcome.APPROVED.code()).isEqualTo("APPROVED");
        assertThat(InvoiceVoidOutcome.REJECTED.code()).isEqualTo("REJECTED");
        assertThat(InvoiceVoidOutcome.parse("REJECTED")).isEqualTo(InvoiceVoidOutcome.REJECTED);
        assertThatThrownBy(() -> InvoiceVoidOutcome.parse("approved")).isInstanceOf(IllegalArgumentException.class);
    }
}
