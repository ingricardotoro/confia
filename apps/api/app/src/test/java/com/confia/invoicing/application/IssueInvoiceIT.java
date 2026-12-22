package com.confia.invoicing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.invoicing.InvoicingFixture;
import com.confia.invoicing.domain.CaiRangeDeadlinePassedException;
import com.confia.invoicing.domain.CaiRangeExhaustedException;
import com.confia.invoicing.domain.InvoiceReceiverMissingException;
import com.confia.invoicing.domain.NoActiveCaiRangeException;
import com.confia.invoicing.domain.PaymentAlreadyInvoicedException;
import com.confia.invoicing.domain.PaymentNotInvoiceableException;
import com.confia.invoicing.domain.ResourceNotFoundException;
import com.confia.kernel.AeadIntegrityException;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.payments.application.PaymentDetail;
import com.confia.shared.security.IdempotencyPayloadMismatchException;
import com.confia.shared.security.SecurityContext;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;

/**
 * The issuance of an invoice against a real PostgreSQL (docs/cortes/invoicing-invoice-issuance.md): the document, its lines and the
 * counter in one transaction, the encrypted RTN, the audit entry, the refusals that leave the counter untouched, the block of the
 * reversal of an invoiced payment, the isolation between institutions and the concurrency that docs/09 (F5) demands: fifty
 * simultaneous issuances of fifty payments on one range take fifty consecutive numbers, and simultaneous issuances of one payment
 * produce one invoice. Institutions, people, amounts and the RTN are fictional.
 */
class IssueInvoiceIT extends InvoicingFixture {

    private static Money hnl(String amount) {
        return Money.of(amount, CurrencyCode.HNL);
    }

    private InvoiceView issue(Pay pay, UUID payment, String key) {
        return issueInvoice().issue(pay.cashier(), request(), key, payment, EST, POINT);
    }

    private InvoiceView issue(Pay pay, UUID payment) {
        return issue(pay, payment, "inv-" + UUID.randomUUID());
    }

    private long counter(Pay pay) throws SQLException {
        return scalar(pay.institution(), "select current_number from invoicing_cai_range where institution_id = ? "
                + "and emission_point_code = '" + POINT + "'", pay.institution());
    }

    private long documents(Pay pay) throws SQLException {
        return scalar(pay.institution(), "select count(*) from invoicing_fiscal_document where institution_id = ?",
                pay.institution());
    }

    // --- the happy path ---

    @Test
    void theInvoiceOfACashPaymentStoresTheDocumentItsLinesAndMovesTheCounterInOneTransaction() throws SQLException {
        Pay pay = seedInvoicing(1);
        PaymentDetail payment = cashPaymentOf(pay, 0, "1650.00");
        long ledgerBefore = scalar(pay.institution(), "select count(*) from ledger_transaction where institution_id = ?",
                pay.institution());

        InvoiceView invoice = issue(pay, payment.id());

        assertThat(invoice.number()).isEqualTo("001-002-01-00000001");
        assertThat(invoice.grandTotal()).isEqualTo(hnl("1650.00"));
        assertThat(invoice.taxTotal()).isEqualTo(hnl("150.00"));
        assertThat(invoice.lines()).hasSize(1);
        assertThat(invoice.lines().getFirst().description()).startsWith("Colegiatura");
        assertThat(invoice.issuer().name()).isEqualTo("Colegio de prueba");
        assertThat(invoice.receiverName()).isEqualTo("Maria Perez");
        assertThat(counter(pay)).isEqualTo(1);
        assertThat(documents(pay)).isEqualTo(1);
        assertThat(scalar(pay.institution(), "select count(*) from invoicing_fiscal_document_line where institution_id = ?",
                pay.institution())).isEqualTo(1);
        assertThat(scalar(pay.institution(), "select count(*) from ledger_transaction where institution_id = ?",
                pay.institution())).as("issuing posts nothing to the ledger").isEqualTo(ledgerBefore);
        InvoiceView read = viewInvoices().get(pay.accountant(), request(), invoice.id());
        assertThat(read.number()).isEqualTo(invoice.number());
        assertThat(read.contentHash()).isEqualTo(invoice.contentHash());
        assertThat(read.lines().getFirst().lineTotal()).isEqualTo(hnl("1650.00"));
        assertThat(read.receiverHasRtn()).isTrue();
    }

    @Test
    void theReceiverRtnIsStoredOnlyEncryptedAndDecryptsToTheRtnOfTheGuardianAndTheAuditNeverHoldsIt() throws SQLException {
        Pay pay = seedInvoicing(1);
        InvoiceView invoice = issue(pay, cashPaymentOf(pay, 0, "1650.00").id());

        String stored = text(pay, "select receiver_rtn_encrypted from invoicing_fiscal_document where institution_id = ? "
                + "and id = ?", pay.institution(), invoice.id());
        assertThat(stored).startsWith("v1:").doesNotContain(RTN);
        byte[] clear = transactionRunner().execute(
                new SecurityContext("", "system", pay.institution().toString(), UUID.randomUUID().toString()), () -> {
                    try {
                        return encryption().decrypt("invoicing_fiscal_document", "receiver_rtn_encrypted",
                                new InstitutionId(pay.institution()), pay.institution() + ":" + invoice.id(), stored);
                    } catch (AeadIntegrityException e) {
                        throw new IllegalStateException(e);
                    }
                });
        assertThat(new String(clear, java.nio.charset.StandardCharsets.UTF_8)).isEqualTo(RTN);
        String trail = text(pay, "select after_value::text || coalesce(before_value::text, '') from shared_audit_log "
                + "where institution_id = ? and action = 'invoicing.invoice.issued'", pay.institution());
        assertThat(trail).doesNotContain(RTN).doesNotContain("Perez").contains(invoice.number());
        assertThat(scalar(pay.institution(), "select count(*) from shared_audit_log where institution_id = ? and action = "
                + "'invoicing.invoice.issued' and entity_id = ?", pay.institution(), invoice.id().toString())).isEqualTo(1);
    }

    @Test
    void aGuardianWithoutRtnGivesAnInvoiceWithoutIt() throws SQLException {
        Pay pay = seedPayments(1);
        accrueFebruary(pay.env(), "feb");
        link(pay, guardian(pay, "Carlos", "Lopez", null), pay.student(0));
        activeRange(pay, EST, POINT, 1, 1000, todayInHonduras().plusDays(300));

        InvoiceView invoice = issue(pay, cashPaymentOf(pay, 0, "1650.00").id());

        assertThat(invoice.receiverHasRtn()).isFalse();
        assertThat(invoice.receiverName()).isEqualTo("Carlos Lopez");
        assertThat(text(pay, "select coalesce(receiver_rtn_encrypted, 'none') from invoicing_fiscal_document "
                + "where institution_id = ?", pay.institution())).isEqualTo("none");
    }

    @Test
    void aPartialPaymentIsProratedAndTheProratedLineIsWhatTheDatabaseStores() throws SQLException {
        Pay pay = seedInvoicing(1);
        // 825.00 is half of the 1,650.00 charge (1,500.00 + 150.00 tax): the tax of the line is 75.00 and the price 750.00.
        PaymentDetail payment = cashPaymentOf(pay, 0, "825.00");

        InvoiceView invoice = issue(pay, payment.id());

        assertThat(invoice.grandTotal()).isEqualTo(hnl("825.00"));
        assertThat(scalar(pay.institution(), "select count(*) from invoicing_fiscal_document_line where institution_id = ? "
                + "and tax_amount = 75.00 and unit_price = 750.00 and line_total = 825.00 and quantity = 1 "
                + "and tax_rate_percent = 10", pay.institution())).isEqualTo(1);
    }

    @Test
    void aPaymentThatCoversTwoChargesMakesTwoLinesWithTheExactTotals() throws SQLException {
        Pay pay = seedInvoicing(1);

        InvoiceView invoice = issue(pay, cashPaymentOf(pay, 0, "3300.00").id());

        assertThat(invoice.lines()).hasSize(2);
        assertThat(invoice.subtotal()).isEqualTo(hnl("3000.00"));
        assertThat(invoice.taxTotal()).isEqualTo(hnl("300.00"));
        assertThat(invoice.grandTotal()).isEqualTo(hnl("3300.00"));
    }

    @Test
    void whatWasPaidBeyondTheChargesStaysOutOfTheInvoice() throws SQLException {
        Pay pay = seedInvoicing(1);
        // Two charges of 1,650.00 are open: the payment of 4,000.00 covers both and leaves 700.00 as credit.
        InvoiceView invoice = issue(pay, cashPaymentOf(pay, 0, "4000.00").id());

        assertThat(invoice.grandTotal()).isEqualTo(hnl("3300.00"));
    }

    // --- idempotency and refusals ---

    @Test
    void theSameKeyAnswersTheSameInvoiceAndAnotherKeyForTheSamePaymentIsRefusedWithoutMovingTheCounter() throws SQLException {
        Pay pay = seedInvoicing(1);
        UUID payment = cashPaymentOf(pay, 0, "1650.00").id();
        InvoiceView first = issue(pay, payment, "key-1");

        assertThat(issue(pay, payment, "key-1").id()).isEqualTo(first.id());
        assertThatThrownBy(() -> issue(pay, payment, "key-2")).isInstanceOf(PaymentAlreadyInvoicedException.class);
        assertThatThrownBy(() -> issueInvoice().issue(pay.cashier(), request(), "key-1", payment, EST, "009"))
                .isInstanceOf(IdempotencyPayloadMismatchException.class);

        assertThat(counter(pay)).isEqualTo(1);
        assertThat(documents(pay)).isEqualTo(1);
    }

    @Test
    void aDeclaredTransferAndAReversedPaymentAreNotInvoiced() throws SQLException {
        Pay pay = seedInvoicing(1);
        PaymentDetail declared = registerPayment().register(pay.cashier(), request(), "declare-1",
                transfer(pay.student(0), "1650.00", "REF-1"));
        PaymentDetail reversed = cashPaymentOf(pay, 0, "1650.00");
        UUID request = requestReversal().request(pay.accountant(), request(), "rev-1", reversed.id(),
                "Cobro duplicado del mismo recibo de caja").id();
        decideReversal().approve(pay.administrator(), request(), "rev-ok", request);

        assertThatThrownBy(() -> issue(pay, declared.id())).isInstanceOf(PaymentNotInvoiceableException.class);
        assertThatThrownBy(() -> issue(pay, reversed.id())).isInstanceOf(PaymentNotInvoiceableException.class);

        assertThat(counter(pay)).isZero();
        assertThat(documents(pay)).isZero();
    }

    @Test
    void aStudentWithoutBillingRecipientAndAPaymentWithoutGuardianIsRefusedAndTheCounterStays() throws SQLException {
        Pay pay = seedPayments(1);
        accrueFebruary(pay.env(), "feb");
        activeRange(pay, EST, POINT, 1, 1000, todayInHonduras().plusDays(300));
        UUID payment = cashPaymentOf(pay, 0, "1650.00").id();

        assertThatThrownBy(() -> issue(pay, payment)).isInstanceOf(InvoiceReceiverMissingException.class);

        assertThat(counter(pay)).isZero();
        assertThat(documents(pay)).isZero();
    }

    @Test
    void withoutAnActiveRangeForThePointOrWithASuspendedOneNothingIsIssued() throws SQLException {
        Pay pay = seedInvoicing(1);
        UUID payment = cashPaymentOf(pay, 0, "1650.00").id();

        assertThatThrownBy(() -> issueInvoice().issue(pay.cashier(), request(), "k-1", payment, EST, "009"))
                .isInstanceOf(NoActiveCaiRangeException.class);
        ownerExec(pay, "update invoicing_cai_range set status = 'suspended', suspended_by = ?, "
                + "suspended_at = clock_timestamp(), suspension_reason = 'Prueba de suspension' where institution_id = ?",
                pay.accountant().accountId(), pay.institution());
        assertThatThrownBy(() -> issue(pay, payment)).isInstanceOf(NoActiveCaiRangeException.class);

        assertThat(counter(pay)).isZero();
    }

    @Test
    void theLastNumberIsIssuedAndExhaustsTheRangeAndTheNextIssuanceIsRefusedAsExhausted() throws SQLException {
        Pay pay = seedPayments(2);
        accrueFebruary(pay.env(), "feb");
        link(pay, guardian(pay, "Maria", "Perez", RTN), pay.student(0));
        link(pay, guardian(pay, "Pedro", "Gomez", RTN), pay.student(1));
        activeRange(pay, EST, POINT, 7, 7, todayInHonduras().plusDays(300));
        UUID first = cashPaymentOf(pay, 0, "1650.00").id();
        UUID second = cashPaymentOf(pay, 1, "1650.00").id();

        InvoiceView last = issue(pay, first);

        assertThat(last.sequenceNumber()).isEqualTo(7);
        assertThat(text(pay, "select status from invoicing_cai_range where institution_id = ?", pay.institution()))
                .isEqualTo("exhausted");
        assertThatThrownBy(() -> issue(pay, second)).isInstanceOf(CaiRangeExhaustedException.class);
        assertThat(documents(pay)).isEqualTo(1);
    }

    @Test
    void aRangeWhoseDeadlinePassedIssuesNothing() throws SQLException {
        Pay pay = seedPayments(1);
        accrueFebruary(pay.env(), "feb");
        link(pay, guardian(pay, "Maria", "Perez", RTN), pay.student(0));
        activeRange(pay, EST, POINT, 1, 1000, todayInHonduras().minusDays(1));
        UUID payment = cashPaymentOf(pay, 0, "1650.00").id();

        assertThatThrownBy(() -> issue(pay, payment)).isInstanceOf(CaiRangeDeadlinePassedException.class);

        assertThat(counter(pay)).isZero();
        assertThat(documents(pay)).isZero();
    }

    // --- isolation between institutions ---

    @Test
    void anInstitutionCannotIssueForNorReadTheInvoiceOfAnother() throws SQLException {
        Pay a = seedInvoicing(1);
        Pay b = seedInvoicing(1);
        UUID paymentOfA = cashPaymentOf(a, 0, "1650.00").id();
        InvoiceView invoiceOfA = issue(a, paymentOfA);

        assertThatThrownBy(() -> issueInvoice().issue(b.cashier(), request(), "cross-1", paymentOfA, EST, POINT))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> viewInvoices().get(b.accountant(), request(), invoiceOfA.id()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(viewInvoices().list(b.accountant(), request(), 0, 50, null, null).items()).isEmpty();
        assertThat(viewInvoices().list(b.accountant(), request(), 0, 50, null, paymentOfA).items()).isEmpty();
        assertThat(viewInvoices().list(a.accountant(), request(), 0, 50, null, paymentOfA).items()).hasSize(1);
        assertThat(countVisibleAsApplication(b.institution(), "invoicing_fiscal_document")).isZero();
        assertThat(countVisibleAsApplication(b.institution(), "invoicing_fiscal_document_line")).isZero();
        assertThat(countVisibleAsApplication(a.institution(), "invoicing_fiscal_document")).isEqualTo(1);
    }

    @Test
    void aCashierCannotInvoiceAPaymentRegisteredByAnotherCashier() throws SQLException {
        Pay pay = seedInvoicing(1);
        UUID payment = cashPaymentOf(pay, 0, "1650.00").id();

        assertThatThrownBy(() -> issueInvoice().issue(pay.otherCashier(), request(), "other-1", payment, EST, POINT))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(issueInvoice().issue(pay.accountant(), request(), "acc-1", payment, EST, POINT).paymentId())
                .isEqualTo(payment);
    }

    @Test
    void aCashierReadsOnlyTheInvoicesOfThePaymentsItRegisteredAndAccountingReadsAll() throws SQLException {
        Pay pay = seedInvoicing(2);
        openSession(pay.otherCashier(), "500.00");
        UUID own = cashPaymentOf(pay, 0, "1650.00").id();
        UUID foreign = registerPayment().register(pay.otherCashier(), request(), "pay-" + UUID.randomUUID(),
                cash(pay.student(1), "1650.00")).id();
        InvoiceView ownInvoice = issueInvoice().issue(pay.accountant(), request(), "own-1", own, EST, POINT);
        InvoiceView foreignInvoice = issueInvoice().issue(pay.accountant(), request(), "foreign-1", foreign, EST, POINT);

        assertThat(viewInvoices().get(pay.cashier(), request(), ownInvoice.id()).id()).isEqualTo(ownInvoice.id());
        assertThatThrownBy(() -> viewInvoices().get(pay.cashier(), request(), foreignInvoice.id()))
                .isInstanceOf(ResourceNotFoundException.class);
        var cashierList = viewInvoices().list(pay.cashier(), request(), 0, 50, null, null);
        assertThat(cashierList.items()).extracting(InvoiceSummary::id).containsExactly(ownInvoice.id());
        assertThat(cashierList.total()).isEqualTo(1);
        assertThat(viewInvoices().list(pay.cashier(), request(), 0, 50, null, foreign).items()).isEmpty();
        assertThat(viewInvoices().list(pay.otherCashier(), request(), 0, 50, null, null).items())
                .extracting(InvoiceSummary::id).containsExactly(foreignInvoice.id());
        assertThat(viewInvoices().get(pay.accountant(), request(), foreignInvoice.id()).id()).isEqualTo(foreignInvoice.id());
        var accountingList = viewInvoices().list(pay.accountant(), request(), 0, 50, null, null);
        assertThat(accountingList.total()).isEqualTo(2);
        assertThat(viewInvoices().get(pay.administrator(), request(), ownInvoice.id()).id()).isEqualTo(ownInvoice.id());
    }

    // --- concurrency (docs/09, F5) ---

    @Test
    void fiftySimultaneousIssuancesOfFiftyPaymentsTakeFiftyConsecutiveNumbersWithoutCollisionOrGap() throws Exception {
        Pay pay = seedInvoicing(50);
        List<UUID> payments = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            payments.add(cashPaymentOf(pay, i, "1650.00").id());
        }

        List<Object> results = race(50, i -> {
            try {
                return issue(pay, payments.get(i), "race-" + i);
            } catch (RuntimeException e) {
                return e;
            }
        });

        List<Object> failures = results.stream().filter(r -> !(r instanceof InvoiceView)).toList();
        assertThat(failures).as("every one of the fifty requests is issued on its first attempt, with no client retry").isEmpty();
        Set<Long> numbers = new HashSet<>();
        results.forEach(r -> numbers.add(((InvoiceView) r).sequenceNumber()));
        assertThat(numbers).hasSize(50);
        assertThat(numbers).containsExactlyInAnyOrderElementsOf(java.util.stream.LongStream.rangeClosed(1, 50).boxed().toList());
        assertThat(documents(pay)).isEqualTo(50);
        assertThat(counter(pay)).isEqualTo(50);
        assertThat(scalar(pay.institution(), "select count(distinct sequence_number) from invoicing_fiscal_document "
                + "where institution_id = ?", pay.institution())).isEqualTo(50);
        assertThat(scalar(pay.institution(), "select max(sequence_number) - min(sequence_number) + 1 from "
                + "invoicing_fiscal_document where institution_id = ?", pay.institution())).as("no gap").isEqualTo(50);
    }

    @Test
    void simultaneousIssuancesOfTheSamePaymentWithDifferentKeysProduceExactlyOneInvoiceAndOneNumber() throws Exception {
        Pay pay = seedInvoicing(1);
        UUID payment = cashPaymentOf(pay, 0, "1650.00").id();

        List<Object> results = race(12, i -> {
            try {
                return issue(pay, payment, "same-" + i);
            } catch (RuntimeException e) {
                return e;
            }
        });

        assertThat(results.stream().filter(r -> r instanceof InvoiceView)).hasSize(1);
        assertThat(results.stream().filter(r -> !(r instanceof InvoiceView)))
                .allMatch(r -> r instanceof PaymentAlreadyInvoicedException);
        assertThat(documents(pay)).isEqualTo(1);
        assertThat(counter(pay)).isEqualTo(1);
    }

    @Test
    void simultaneousIssuancesOfTheSamePaymentWithTheSameKeyAllAnswerTheSameInvoice() throws Exception {
        Pay pay = seedInvoicing(1);
        UUID payment = cashPaymentOf(pay, 0, "1650.00").id();

        List<Object> results = race(12, i -> {
            try {
                return issue(pay, payment, "one-key");
            } catch (RuntimeException e) {
                return e;
            }
        });

        assertThat(results).allMatch(r -> r instanceof InvoiceView);
        assertThat(results.stream().map(r -> ((InvoiceView) r).id()).distinct()).hasSize(1);
        assertThat(documents(pay)).isEqualTo(1);
        assertThat(counter(pay)).isEqualTo(1);
    }

    private List<Object> race(int threads, IntFunction<Object> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int index = i;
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
