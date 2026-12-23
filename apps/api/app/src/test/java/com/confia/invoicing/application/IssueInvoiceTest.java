package com.confia.invoicing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.charges.application.api.ChargeFiscalSnapshots.ChargeFiscalSnapshot;
import com.confia.guardians.application.billing.GuardianBillingDirectory;
import com.confia.invoicing.domain.CaiRange;
import com.confia.invoicing.domain.CaiRangeDeadlinePassedException;
import com.confia.invoicing.domain.CaiRangeExhaustedException;
import com.confia.invoicing.domain.CaiRangeStatus;
import com.confia.invoicing.domain.IdempotencyKeyRequiredException;
import com.confia.invoicing.domain.InvoiceReceiverMissingException;
import com.confia.invoicing.domain.NoActiveCaiRangeException;
import com.confia.invoicing.domain.PaymentAlreadyInvoicedException;
import com.confia.invoicing.domain.PaymentNotInvoiceableException;
import com.confia.invoicing.domain.PaymentNothingToInvoiceException;
import com.confia.invoicing.domain.ResourceNotFoundException;
import com.confia.invoicing.infrastructure.Sha256ContentHasher;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.kernel.Percentage;
import com.confia.organization.application.directory.InstitutionIdentityDirectory.InstitutionIdentity;
import com.confia.payments.application.api.InvoiceablePayments.Allocation;
import com.confia.payments.application.api.InvoiceablePayments.PaymentFacts;
import com.confia.shared.audit.AuditEntry;
import com.confia.shared.audit.AuditLogWriter;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.AuthenticationMethod;
import com.confia.shared.security.IdempotencyPayloadMismatchException;
import com.confia.shared.security.TransactionRunner;
import com.confia.support.JdbcStubTransactions;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The issuance of an invoice over in-memory ports (docs/cortes/invoicing-invoice-issuance.md): what is written, in which transaction,
 * with which audit entry, and what each refusal leaves untouched (the counter above all). The institution, the people and the amounts
 * are fictional.
 */
class IssueInvoiceTest {

    private static final Instant NOW = Instant.parse("2026-12-10T15:00:00Z");
    private static final LocalDate DEADLINE = LocalDate.of(2026, 12, 10);
    private static final String EST = "001";
    private static final String POINT = "002";
    private static final String RTN = "08011999123456";

    private final List<String> transactionCalls = new ArrayList<>();
    private final List<AuditEntry> audit = new ArrayList<>();
    private final TransactionRunner runner = JdbcStubTransactions.runner(transactionCalls);
    private final AuditLogWriter auditWriter = audit::add;
    private final UUID institutionUuid = UUID.randomUUID();
    private final InstitutionId institution = new InstitutionId(institutionUuid);
    private final AuthenticatedActor cashier = actor(institutionUuid);
    private final String requestId = UUID.randomUUID().toString();
    private final InMemoryCaiRanges ranges = new InMemoryCaiRanges();
    private final InMemoryFiscalDocuments documents = new InMemoryFiscalDocuments();
    private final Map<UUID, PaymentFacts> payments = new HashMap<>();
    private final Map<UUID, ChargeFiscalSnapshot> charges = new HashMap<>();
    private final Map<UUID, GuardianBillingDirectory.BillingIdentity> guardians = new HashMap<>();
    private final Map<UUID, GuardianBillingDirectory.BillingIdentity> recipients = new HashMap<>();
    private final List<String> protectedRtns = new ArrayList<>();

    private static AuthenticatedActor actor(UUID institutionId) {
        return new AuthenticatedActor(UUID.randomUUID(), institutionId, UUID.randomUUID(), UUID.randomUUID(),
                Set.of(AuthenticationMethod.PASSWORD), NOW, NOW.plusSeconds(900));
    }

    private IssueInvoice service(String instant) {
        GuardianBillingDirectory directory = new GuardianBillingDirectory() {
            @Override
            public Optional<BillingIdentity> findGuardian(InstitutionId institutionId, UUID guardianId) {
                return Optional.ofNullable(guardians.get(guardianId));
            }

            @Override
            public Optional<BillingIdentity> findBillingRecipient(InstitutionId institutionId, UUID studentId) {
                return Optional.ofNullable(recipients.get(studentId));
            }
        };
        return new IssueInvoice(runner, ranges, documents,
                new com.confia.payments.application.api.InvoiceablePayments() {
                    @Override
                    public Optional<PaymentFacts> lockForInvoicing(AuthenticatedActor actor, InstitutionId inst, UUID paymentId) {
                        return Optional.ofNullable(payments.get(paymentId));
                    }

                    @Override
                    public boolean canRead(AuthenticatedActor actor, InstitutionId inst, UUID paymentId) {
                        return payments.containsKey(paymentId);
                    }

                    @Override
                    public Optional<PaymentFacts> find(AuthenticatedActor actor, InstitutionId inst, UUID paymentId) {
                        return Optional.ofNullable(payments.get(paymentId));
                    }

                    @Override
                    public Optional<Set<UUID>> restrictedTo(AuthenticatedActor actor, InstitutionId inst) {
                        return Optional.empty();
                    }
                },
                (inst, ids) -> {
                    Map<UUID, ChargeFiscalSnapshot> found = new HashMap<>();
                    ids.forEach(id -> {
                        if (charges.containsKey(id)) {
                            found.put(id, charges.get(id));
                        }
                    });
                    return found;
                }, directory,
                inst -> Optional.of(new InstitutionIdentity("Colegio Ejemplo", "08019000000001", "Col. Centro, Tegucigalpa")),
                (inst, documentId, rtn) -> {
                    protectedRtns.add(rtn);
                    return "v1:dek:iv:ct:tag";
                }, new Sha256ContentHasher(), auditWriter, Clock.fixed(Instant.parse(instant), ZoneOffset.UTC));
    }

    private final IssueInvoice service = service("2026-12-10T15:00:00Z");

    private static Money hnl(String amount) {
        return Money.of(amount, CurrencyCode.HNL);
    }

    private static Money usd(String amount) {
        return Money.of(amount, CurrencyCode.USD);
    }

    /** An active range of the point, with {@code current} numbers already used. */
    private CaiRange activeRange(long from, long to, long used, LocalDate deadline, CaiRangeStatus status) {
        CaiRange pending = CaiRange.register(UUID.randomUUID(), "A1B2C3-D4E5F6", "invoice", EST, POINT, from, to,
                LocalDate.of(2026, 11, 30), deadline, UUID.randomUUID(), NOW.minusSeconds(86_400));
        CaiRange active = pending.activate(UUID.randomUUID(), LocalDate.of(2026, 12, 1), NOW.minusSeconds(80_000));
        CaiRange range = CaiRange.rehydrate(active.id(), active.cai(), active.documentType(), active.establishmentCode(),
                active.emissionPointCode(), from, to, from - 1 + used, active.authorizedOn(), active.issuanceDeadline(),
                status, active.registeredBy(), active.activatedBy(), active.activatedAt(), null, null, null,
                active.version(), active.createdAt(), active.updatedAt());
        ranges.rows.put(new InMemoryCaiRanges.Key(institution, range.id()), range);
        return range;
    }

    private CaiRange activeRange(long from, long to) {
        return activeRange(from, to, 0, DEADLINE, CaiRangeStatus.ACTIVE);
    }

    private ChargeFiscalSnapshot charge(String total, String discount, String tax, String rate) {
        ChargeFiscalSnapshot snapshot = new ChargeFiscalSnapshot(UUID.randomUUID(), "Mensualidad", "2026-12", hnl(total),
                hnl(discount), hnl(tax), rate == null ? null : Percentage.of(rate));
        charges.put(snapshot.chargeId(), snapshot);
        return snapshot;
    }

    private UUID guardian(String name, String rtn) {
        UUID id = UUID.randomUUID();
        guardians.put(id, new GuardianBillingDirectory.BillingIdentity(id, name, rtn));
        return id;
    }

    private PaymentFacts payment(String status, UUID guardianId, Money amount, Allocation... allocations) {
        PaymentFacts facts = new PaymentFacts(UUID.randomUUID(), UUID.randomUUID(), guardianId, status, amount,
                List.of(allocations));
        payments.put(facts.id(), facts);
        return facts;
    }

    /** A confirmed payment of 1,650.00 that pays one whole taxed charge and names a guardian with an RTN. */
    private PaymentFacts fullPayment() {
        ChargeFiscalSnapshot charge = charge("1650.00", "0.00", "150.00", "10");
        return payment("confirmed", guardian("Maria Perez", RTN), hnl("1650.00"),
                new Allocation(charge.chargeId(), hnl("1650.00")));
    }

    private InvoiceView issue(IssueInvoice use, PaymentFacts payment, String key) {
        return use.issue(cashier, requestId, key, payment.id(), EST, POINT);
    }

    private InvoiceView issue(PaymentFacts payment) {
        return issue(service, payment, "key-" + payment.id());
    }

    private CaiRange stored(CaiRange range) {
        return ranges.rows.get(new InMemoryCaiRanges.Key(institution, range.id()));
    }

    // --- the happy path ---

    @Test
    void issuingTakesTheNextCorrelativeMovesTheCounterAndStoresTheDocumentInOneCommittedTransaction() {
        CaiRange range = activeRange(500, 1500);
        PaymentFacts payment = fullPayment();

        InvoiceView invoice = issue(payment);

        assertThat(invoice.number()).isEqualTo("001-002-01-00000500");
        assertThat(invoice.sequenceNumber()).isEqualTo(500);
        assertThat(invoice.status()).isEqualTo("issued");
        assertThat(invoice.caiRangeId()).isEqualTo(range.id());
        assertThat(invoice.paymentId()).isEqualTo(payment.id());
        assertThat(invoice.issuedBy()).isEqualTo(cashier.accountId());
        assertThat(invoice.issuer().name()).isEqualTo("Colegio Ejemplo");
        assertThat(invoice.receiverName()).isEqualTo("Maria Perez");
        assertThat(invoice.receiverHasRtn()).isTrue();
        assertThat(invoice.contentHash()).matches("[0-9a-f]{64}");
        assertThat(stored(range).currentNumber()).isEqualTo(500);
        assertThat(stored(range).status()).isEqualTo(CaiRangeStatus.ACTIVE);
        assertThat(documents.rows).hasSize(1);
        assertThat(documents.rows.get(invoice.id()).document().number().sequenceNumber()).isEqualTo(500);
        assertThat(transactionCalls).containsExactly("commit");
        assertThat(ranges.forUpdateLocks).isEqualTo(1);
    }

    @Test
    void theNextInvoiceOfTheRangeTakesTheNextNumberWithoutAGap() {
        activeRange(1, 100);

        InvoiceView first = issue(fullPayment());
        InvoiceView second = issue(fullPayment());

        assertThat(first.sequenceNumber()).isEqualTo(1);
        assertThat(second.sequenceNumber()).isEqualTo(2);
        assertThat(second.number()).isEqualTo("001-002-01-00000002");
    }

    @Test
    void theLinesAreOnePerChargeWithTheAmountsTheChargeFroze() {
        activeRange(1, 100);
        PaymentFacts payment = fullPayment();

        InvoiceView invoice = issue(payment);

        assertThat(invoice.lines()).hasSize(1);
        InvoiceView.Line line = invoice.lines().getFirst();
        assertThat(line.description()).isEqualTo("Mensualidad 2026-12");
        assertThat(line.unitPrice()).isEqualTo(hnl("1500.00"));
        assertThat(line.taxAmount()).isEqualTo(hnl("150.00"));
        assertThat(line.taxRatePercent()).isEqualTo(Percentage.of("10"));
        assertThat(line.lineTotal()).isEqualTo(hnl("1650.00"));
        assertThat(invoice.subtotal()).isEqualTo(hnl("1500.00"));
        assertThat(invoice.taxTotal()).isEqualTo(hnl("150.00"));
        assertThat(invoice.grandTotal()).isEqualTo(hnl("1650.00"));
    }

    @Test
    void aPartialPaymentProratesTheTaxAndTheDiscountToWhatWasAppliedAndRoundsOnceHalfUp() {
        activeRange(1, 100);
        // 100.00 total = 85.00 base + 15.00 tax (rate 15 %); 33.33 applied: tax 15.00 x 33.33 / 100.00 = 4.9995 -> 5.00.
        ChargeFiscalSnapshot charge = charge("100.00", "0.00", "15.00", "15");
        PaymentFacts payment = payment("confirmed", guardian("Maria Perez", null), hnl("33.33"),
                new Allocation(charge.chargeId(), hnl("33.33")));

        InvoiceView invoice = issue(payment);

        InvoiceView.Line line = invoice.lines().getFirst();
        assertThat(line.taxAmount()).isEqualTo(hnl("5.00"));
        assertThat(line.unitPrice()).isEqualTo(hnl("28.33"));
        assertThat(line.lineTotal()).isEqualTo(hnl("33.33"));
        assertThat(invoice.grandTotal()).isEqualTo(hnl("33.33"));
        assertThat(documents.rows.get(invoice.id()).document().lines().getFirst().taxAmount()).isEqualTo(hnl("5.00"));
    }

    @Test
    void anExemptChargeCarriesNoTaxAndNoRate() {
        activeRange(1, 100);
        ChargeFiscalSnapshot charge = charge("800.00", "0.00", "0.00", null);
        PaymentFacts payment = payment("confirmed", guardian("Maria Perez", RTN), hnl("800.00"),
                new Allocation(charge.chargeId(), hnl("800.00")));

        InvoiceView invoice = issue(payment);

        InvoiceView.Line line = invoice.lines().getFirst();
        assertThat(line.taxRatePercent()).isNull();
        assertThat(line.taxAmount()).isEqualTo(hnl("0.00"));
        assertThat(invoice.taxTotal()).isEqualTo(hnl("0.00"));
        assertThat(invoice.grandTotal()).isEqualTo(hnl("800.00"));
    }

    @Test
    void aDiscountedChargeKeepsItsDiscountOnTheLineAndTheTotalsAddUp() {
        activeRange(1, 100);
        // 1,500.00 base, 300.00 discount, 15 % on the 1,200.00 left: 180.00 tax, 1,380.00 total.
        ChargeFiscalSnapshot charge = charge("1380.00", "300.00", "180.00", "15");
        PaymentFacts payment = payment("confirmed", guardian("Maria Perez", RTN), hnl("1380.00"),
                new Allocation(charge.chargeId(), hnl("1380.00")));

        InvoiceView invoice = issue(payment);

        InvoiceView.Line line = invoice.lines().getFirst();
        assertThat(line.unitPrice()).isEqualTo(hnl("1500.00"));
        assertThat(line.discountAmount()).isEqualTo(hnl("300.00"));
        assertThat(line.taxAmount()).isEqualTo(hnl("180.00"));
        assertThat(invoice.subtotal().subtract(invoice.discountTotal()).add(invoice.taxTotal()))
                .isEqualTo(invoice.grandTotal());
        assertThat(invoice.grandTotal()).isEqualTo(hnl("1380.00"));
    }

    @Test
    void aPaymentInDollarsIsInvoicedInDollars() {
        activeRange(1, 100);
        ChargeFiscalSnapshot snapshot = new ChargeFiscalSnapshot(UUID.randomUUID(), "Matricula", "2027-01", usd("115.00"),
                usd("0.00"), usd("15.00"), Percentage.of("15"));
        charges.put(snapshot.chargeId(), snapshot);
        PaymentFacts payment = payment("confirmed", guardian("Maria Perez", RTN), usd("115.00"),
                new Allocation(snapshot.chargeId(), usd("115.00")));

        InvoiceView invoice = issue(payment);

        assertThat(invoice.grandTotal()).isEqualTo(usd("115.00"));
        assertThat(invoice.grandTotal().currency()).isEqualTo(CurrencyCode.USD);
        assertThat(invoice.lines().getFirst().taxAmount()).isEqualTo(usd("15.00"));
    }

    @Test
    void severalChargesMakeSeveralLinesInTheOrderTheyWereApplied() {
        activeRange(1, 100);
        ChargeFiscalSnapshot first = charge("1650.00", "0.00", "150.00", "10");
        ChargeFiscalSnapshot second = charge("500.00", "0.00", "0.00", null);
        PaymentFacts payment = payment("confirmed", guardian("Maria Perez", RTN), hnl("2150.00"),
                new Allocation(first.chargeId(), hnl("1650.00")), new Allocation(second.chargeId(), hnl("500.00")));

        InvoiceView invoice = issue(payment);

        assertThat(invoice.lines()).extracting(InvoiceView.Line::chargeId)
                .containsExactly(first.chargeId(), second.chargeId());
        assertThat(invoice.lines()).extracting(InvoiceView.Line::lineNumber).containsExactly(1, 2);
        assertThat(invoice.grandTotal()).isEqualTo(hnl("2150.00"));
    }

    // --- the receiver ---

    @Test
    void theReceiverRtnIsEncryptedByTheProtectorAndNeverStoredOrAuditedInTheClear() {
        activeRange(1, 100);

        InvoiceView invoice = issue(fullPayment());

        assertThat(protectedRtns).containsExactly(RTN);
        assertThat(documents.rows.get(invoice.id()).receiverRtnEncrypted()).isEqualTo("v1:dek:iv:ct:tag");
        assertThat(audit).hasSize(1);
        String trail = audit.getFirst().afterValue() + audit.getFirst().beforeValue();
        assertThat(trail).doesNotContain(RTN).doesNotContain("Maria");
        assertThat(invoice.toString()).doesNotContain(RTN).doesNotContain("Maria");
    }

    @Test
    void aReceiverWithoutRtnIsInvoicedWithoutItAndNothingIsEncrypted() {
        activeRange(1, 100);
        ChargeFiscalSnapshot charge = charge("1650.00", "0.00", "150.00", "10");
        PaymentFacts payment = payment("confirmed", guardian("Maria Perez", null), hnl("1650.00"),
                new Allocation(charge.chargeId(), hnl("1650.00")));

        InvoiceView invoice = issue(payment);

        assertThat(invoice.receiverHasRtn()).isFalse();
        assertThat(protectedRtns).isEmpty();
        assertThat(documents.rows.get(invoice.id()).receiverRtnEncrypted()).isNull();
    }

    @Test
    void aPaymentWithoutGuardianIsInvoicedToTheBillingRecipientOfTheStudent() {
        activeRange(1, 100);
        ChargeFiscalSnapshot charge = charge("1650.00", "0.00", "150.00", "10");
        PaymentFacts payment = payment("confirmed", null, hnl("1650.00"), new Allocation(charge.chargeId(), hnl("1650.00")));
        recipients.put(payment.studentId(),
                new GuardianBillingDirectory.BillingIdentity(UUID.randomUUID(), "Carlos Lopez", RTN));

        InvoiceView invoice = issue(payment);

        assertThat(invoice.receiverName()).isEqualTo("Carlos Lopez");
        assertThat(invoice.receiverHasRtn()).isTrue();
    }

    @Test
    void aPaymentWithoutGuardianAndWithoutBillingRecipientIsRefusedAndConsumesNoNumber() {
        CaiRange range = activeRange(1, 100);
        ChargeFiscalSnapshot charge = charge("1650.00", "0.00", "150.00", "10");
        PaymentFacts payment = payment("confirmed", null, hnl("1650.00"), new Allocation(charge.chargeId(), hnl("1650.00")));

        assertThatThrownBy(() -> issue(payment)).isInstanceOf(InvoiceReceiverMissingException.class);

        assertThat(stored(range).currentNumber()).isZero();
        assertThat(documents.rows).isEmpty();
        assertThat(audit).isEmpty();
        assertThat(transactionCalls).containsExactly("rollback");
    }

    // --- what is refused, and what stays untouched ---

    @Test
    void onlyAConfirmedPaymentIsInvoiced() {
        CaiRange range = activeRange(1, 100);
        for (String status : List.of("declared", "rejected", "reversed")) {
            PaymentFacts payment = payment(status, guardian("Maria Perez", RTN), hnl("1650.00"));

            assertThatThrownBy(() -> issue(payment)).as(status).isInstanceOf(PaymentNotInvoiceableException.class);
        }

        assertThat(stored(range).currentNumber()).isZero();
        assertThat(documents.rows).isEmpty();
    }

    @Test
    void aPaymentOfAnotherInstitutionOrOutOfReachIsAsAbsentAsOneThatDoesNotExist() {
        activeRange(1, 100);

        assertThatThrownBy(() -> service.issue(cashier, requestId, "key-1", UUID.randomUUID(), EST, POINT))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(documents.rows).isEmpty();
    }

    @Test
    void aPaymentAppliedToNoChargeHasNothingToInvoice() {
        CaiRange range = activeRange(1, 100);
        PaymentFacts payment = payment("confirmed", guardian("Maria Perez", RTN), hnl("500.00"));

        assertThatThrownBy(() -> issue(payment)).isInstanceOf(PaymentNothingToInvoiceException.class);

        assertThat(stored(range).currentNumber()).isZero();
    }

    @Test
    void aPaymentThatAlreadyHasAnInvoiceIsRefusedWithAnotherKeyAndTheCounterDoesNotMove() {
        CaiRange range = activeRange(1, 100);
        PaymentFacts payment = fullPayment();
        InvoiceView first = issue(service, payment, "key-a");

        assertThatThrownBy(() -> issue(service, payment, "key-b")).isInstanceOf(PaymentAlreadyInvoicedException.class);

        assertThat(stored(range).currentNumber()).isEqualTo(1);
        assertThat(documents.rows).hasSize(1);
        assertThat(first.sequenceNumber()).isEqualTo(1);
    }

    @Test
    void theSameKeyAndTheSameRequestAnswerTheInvoiceThatExistsWithoutIssuingAnother() {
        CaiRange range = activeRange(1, 100);
        PaymentFacts payment = fullPayment();
        InvoiceView first = issue(service, payment, "key-a");

        InvoiceView again = issue(service, payment, "key-a");

        assertThat(again).isEqualTo(first);
        assertThat(stored(range).currentNumber()).isEqualTo(1);
        assertThat(documents.rows).hasSize(1);
        assertThat(audit).hasSize(1);
    }

    @Test
    void theSameKeyForAnotherPointOrAnotherPaymentOrAnotherPersonIsRefused() {
        activeRange(1, 100);
        PaymentFacts payment = fullPayment();
        issue(service, payment, "key-a");

        assertThatThrownBy(() -> service.issue(cashier, requestId, "key-a", payment.id(), EST, "009"))
                .isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThatThrownBy(() -> service.issue(cashier, requestId, "key-a", fullPayment().id(), EST, POINT))
                .isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThatThrownBy(() -> service.issue(actor(institutionUuid), requestId, "key-a", payment.id(), EST, POINT))
                .isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThat(documents.rows).hasSize(1);
    }

    @Test
    void theKeyIsRequiredAndIsOneToHundredTwentyEightVisibleCharacters() {
        activeRange(1, 100);
        PaymentFacts payment = fullPayment();

        assertThatThrownBy(() -> issue(service, payment, null)).isInstanceOf(IdempotencyKeyRequiredException.class);
        assertThatThrownBy(() -> issue(service, payment, "  ")).isInstanceOf(IdempotencyKeyRequiredException.class);
        assertThatThrownBy(() -> issue(service, payment, "has space")).isInstanceOf(
                com.confia.invoicing.domain.InvalidFiscalDocumentException.class);
        assertThat(documents.rows).isEmpty();
    }

    // --- the range ---

    @Test
    void withoutAnActiveRangeForThePointNothingIsIssuedAndTheMessageIsItsOwn() {
        PaymentFacts payment = fullPayment();

        assertThatThrownBy(() -> issue(payment)).isInstanceOf(NoActiveCaiRangeException.class);
        assertThat(documents.rows).isEmpty();
        assertThat(transactionCalls).containsExactly("rollback");
    }

    @Test
    void aRangeOfAnotherPointOrAnotherInstitutionDoesNotIssueForThisOne() {
        CaiRange range = activeRange(1, 100);
        PaymentFacts payment = fullPayment();

        assertThatThrownBy(() -> service.issue(cashier, requestId, "key-x", payment.id(), "009", POINT))
                .isInstanceOf(NoActiveCaiRangeException.class);
        assertThatThrownBy(() -> service.issue(actor(UUID.randomUUID()), requestId, "key-y", payment.id(), EST, POINT))
                .isInstanceOf(NoActiveCaiRangeException.class);
        assertThat(stored(range).currentNumber()).isZero();
    }

    @Test
    void aPendingOrSuspendedRangeIsNotAnActiveOne() {
        activeRange(1, 100, 0, DEADLINE, CaiRangeStatus.SUSPENDED);
        PaymentFacts payment = fullPayment();

        assertThatThrownBy(() -> issue(payment)).isInstanceOf(NoActiveCaiRangeException.class);
    }

    @Test
    void theLastNumberOfTheRangeIsIssuedAndTheRangeRunsOutWithIt() {
        CaiRange range = activeRange(1, 3, 2, DEADLINE, CaiRangeStatus.ACTIVE);

        InvoiceView last = issue(fullPayment());

        assertThat(last.sequenceNumber()).isEqualTo(3);
        assertThat(stored(range).currentNumber()).isEqualTo(3);
        assertThat(stored(range).status()).isEqualTo(CaiRangeStatus.EXHAUSTED);
    }

    @Test
    void afterTheLastNumberTheNextIssuanceIsRefusedAsExhaustedAndTheCounterStays() {
        CaiRange range = activeRange(1, 3, 2, DEADLINE, CaiRangeStatus.ACTIVE);
        issue(fullPayment());
        PaymentFacts next = fullPayment();

        assertThatThrownBy(() -> issue(next)).isInstanceOf(CaiRangeExhaustedException.class);

        assertThat(stored(range).currentNumber()).isEqualTo(3);
        assertThat(documents.rows).hasSize(1);
    }

    @Test
    void theDeadlineDayIsValidUntilTheLastMinuteInHondurasAndTheNextDayIsRefused() {
        activeRange(1, 100);
        // 05:59Z is 23:59 of 10 December in Honduras (UTC-6): still the deadline day.
        IssueInvoice lastMinute = service("2026-12-11T05:59:00Z");
        assertThat(issue(lastMinute, fullPayment(), "key-1").sequenceNumber()).isEqualTo(1);

        // 06:00Z is already 11 December in Honduras: past the deadline.
        IssueInvoice nextDay = service("2026-12-11T06:00:00Z");
        PaymentFacts payment = fullPayment();
        assertThatThrownBy(() -> issue(nextDay, payment, "key-2")).isInstanceOf(CaiRangeDeadlinePassedException.class);
        assertThat(documents.rows).hasSize(1);
    }

    // --- the audit ---

    @Test
    void theIssuanceIsAuditedOnceInTheSameTransactionWithTheNumberTheCounterAndTheHash() {
        activeRange(500, 1500);
        PaymentFacts payment = fullPayment();

        InvoiceView invoice = issue(payment);

        assertThat(audit).hasSize(1);
        AuditEntry entry = audit.getFirst();
        assertThat(entry.action()).isEqualTo("invoicing.invoice.issued");
        assertThat(entry.entityType()).isEqualTo("invoicing.fiscal_document");
        assertThat(entry.entityId()).isEqualTo(invoice.id().toString());
        assertThat(entry.institutionId()).isEqualTo(institutionUuid);
        assertThat(entry.actorId()).isEqualTo(cashier.accountId());
        assertThat(entry.outcome()).isEqualTo("success");
        assertThat(entry.beforeValue()).contains("\"currentNumber\":499");
        assertThat(entry.afterValue()).contains("\"number\":\"001-002-01-00000500\"", "\"currentNumber\":500",
                "\"grandTotal\":\"1650.0000\"", "\"contentHash\":\"" + invoice.contentHash() + "\"",
                "\"receiverHasRtn\":true");
        assertThat(transactionCalls).containsExactly("commit");
    }

    @Test
    void aRefusedIssuanceWritesNoAuditEntry() {
        activeRange(1, 100);

        assertThatThrownBy(() -> issue(payment("declared", guardian("Maria Perez", RTN), hnl("1650.00"))))
                .isInstanceOf(PaymentNotInvoiceableException.class);

        assertThat(audit).isEmpty();
    }
}
