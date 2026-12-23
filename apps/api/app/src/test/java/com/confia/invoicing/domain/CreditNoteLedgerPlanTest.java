package com.confia.invoicing.domain;

import static com.confia.invoicing.domain.CreditNoteFixtures.CHARGE_A;
import static com.confia.invoicing.domain.CreditNoteFixtures.CHARGE_B;
import static com.confia.invoicing.domain.CreditNoteFixtures.CHARGE_C;
import static com.confia.invoicing.domain.CreditNoteFixtures.LINE_A;
import static com.confia.invoicing.domain.CreditNoteFixtures.LINE_B;
import static com.confia.invoicing.domain.CreditNoteFixtures.LINE_C;
import static com.confia.invoicing.domain.CreditNoteFixtures.hnl;
import static com.confia.invoicing.domain.CreditNoteFixtures.invoice;
import static com.confia.invoicing.domain.CreditNoteFixtures.lineA;
import static com.confia.invoicing.domain.CreditNoteFixtures.lineB;
import static com.confia.invoicing.domain.CreditNoteFixtures.lineC;
import static com.confia.invoicing.domain.CreditNoteFixtures.note;
import static com.confia.invoicing.domain.CreditNoteFixtures.request;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.invoicing.domain.CreditNoteLedgerPlan.Entry;
import com.confia.invoicing.domain.CreditNoteLedgerPlan.Side;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.Money;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The ledger entries of a credit note (docs/cortes/invoicing-credit-notes.md, "Libro mayor"): built from the postings the charges made
 * when they accrued, with their accounts and never the current map, capped per charge by what the posting recorded net of earlier
 * notes, for one student only. The fiscal values are PROVISIONAL (risk R02); every name and amount is fictional.
 */
class CreditNoteLedgerPlanTest {

    private static final UUID STUDENT = UUID.fromString("00000000-0000-0000-0000-0000000000f1");
    private static final UUID OTHER_STUDENT = UUID.fromString("00000000-0000-0000-0000-0000000000f2");
    private static final UUID RECEIVABLE = UUID.fromString("00000000-0000-0000-0000-000000000a01");
    private static final UUID REVENUE = UUID.fromString("00000000-0000-0000-0000-000000000a02");
    private static final UUID OLD_REVENUE = UUID.fromString("00000000-0000-0000-0000-000000000a03");
    private static final UUID BENEFITS = UUID.fromString("00000000-0000-0000-0000-000000000a04");
    private static final UUID TAX = UUID.fromString("00000000-0000-0000-0000-000000000a05");

    private static OriginalChargePosting posting(UUID charge, UUID student, UUID revenueAccount, String revenue,
            String benefits, String tax) {
        return new OriginalChargePosting(charge, student, RECEIVABLE, revenueAccount, hnl(revenue),
                "0.00".equals(benefits) ? null : BENEFITS, hnl(benefits), "0.00".equals(tax) ? null : TAX, hnl(tax));
    }

    private static Money sum(CreditNoteLedgerPlan plan, Side side) {
        return plan.entries().stream().filter(entry -> entry.side() == side).map(Entry::amount).reduce(Money.zero(
                CurrencyCode.HNL), Money::add);
    }

    private static PreviouslyCredited credited(String base, String discount, String tax) {
        return new PreviouslyCredited(hnl(base), hnl(discount), hnl(tax));
    }

    @Test
    void aWholeNoteMirrorsThePostingOfItsChargeWithTheAccountsThePostingUsed() {
        CreditNote whole = note(invoice(lineC()), request(LINE_C, "1035.00"));
        Map<UUID, OriginalChargePosting> postings = Map.of(CHARGE_C,
                posting(CHARGE_C, STUDENT, OLD_REVENUE, "1000.00", "100.00", "135.00"));

        CreditNoteLedgerPlan plan = CreditNoteLedgerPlan.of(whole, postings, Map.of());

        assertThat(plan.studentId()).isEqualTo(STUDENT);
        assertThat(plan.total()).isEqualTo(hnl("1035.00"));
        assertThat(plan.entries()).containsExactlyInAnyOrder(
                new Entry(OLD_REVENUE, null, Side.DEBIT, hnl("1000.00")),
                new Entry(BENEFITS, null, Side.CREDIT, hnl("100.00")),
                new Entry(TAX, null, Side.DEBIT, hnl("135.00")),
                new Entry(RECEIVABLE, STUDENT, Side.CREDIT, hnl("1035.00")));
        assertThat(sum(plan, Side.DEBIT)).isEqualTo(sum(plan, Side.CREDIT));
    }

    @Test
    void aPartialNoteCreditsItsProratedShareOnTheSameAccounts() {
        CreditNote half = note(invoice(lineC()), request(LINE_C, "517.50"));
        Map<UUID, OriginalChargePosting> postings = Map.of(CHARGE_C,
                posting(CHARGE_C, STUDENT, REVENUE, "1000.00", "100.00", "135.00"));

        CreditNoteLedgerPlan plan = CreditNoteLedgerPlan.of(half, postings, Map.of());

        assertThat(plan.total()).isEqualTo(hnl("517.50"));
        assertThat(plan.entries()).containsExactlyInAnyOrder(
                new Entry(REVENUE, null, Side.DEBIT, hnl("500.00")),
                new Entry(BENEFITS, null, Side.CREDIT, hnl("50.00")),
                new Entry(TAX, null, Side.DEBIT, hnl("67.50")),
                new Entry(RECEIVABLE, STUDENT, Side.CREDIT, hnl("517.50")));
        assertThat(sum(plan, Side.DEBIT)).isEqualTo(sum(plan, Side.CREDIT));
    }

    @Test
    void anExemptLineWithNoDiscountPostsOnlyTheRevenueAndTheReceivable() {
        CreditNote exempt = note(invoice(lineB()), request(LINE_B, "500.00"));
        Map<UUID, OriginalChargePosting> postings = Map.of(CHARGE_B,
                posting(CHARGE_B, STUDENT, REVENUE, "500.00", "0.00", "0.00"));

        CreditNoteLedgerPlan plan = CreditNoteLedgerPlan.of(exempt, postings, Map.of());

        assertThat(plan.entries()).containsExactlyInAnyOrder(new Entry(REVENUE, null, Side.DEBIT, hnl("500.00")),
                new Entry(RECEIVABLE, STUDENT, Side.CREDIT, hnl("500.00")));
    }

    @Test
    void chargesThatPostedToTheSameAccountShareOneEntryPerAccountAndSide() {
        CreditNote both = note(invoice(lineA(), lineB()), request(LINE_A, "1150.00"), request(LINE_B, "500.00"));
        Map<UUID, OriginalChargePosting> postings = Map.of(
                CHARGE_A, posting(CHARGE_A, STUDENT, REVENUE, "1000.00", "0.00", "150.00"),
                CHARGE_B, posting(CHARGE_B, STUDENT, REVENUE, "500.00", "0.00", "0.00"));

        CreditNoteLedgerPlan plan = CreditNoteLedgerPlan.of(both, postings, Map.of());

        assertThat(plan.entries()).containsExactlyInAnyOrder(new Entry(REVENUE, null, Side.DEBIT, hnl("1500.00")),
                new Entry(TAX, null, Side.DEBIT, hnl("150.00")),
                new Entry(RECEIVABLE, STUDENT, Side.CREDIT, hnl("1650.00")));
        assertThat(plan.total()).isEqualTo(hnl("1650.00"));
    }

    @Test
    void theAccountsOfEachChargeAreThoseOfItsOwnPostingEvenWhenTheChargesPostedToDifferentOnes() {
        CreditNote both = note(invoice(lineA(), lineB()), request(LINE_A, "1150.00"), request(LINE_B, "500.00"));
        Map<UUID, OriginalChargePosting> postings = Map.of(
                CHARGE_A, posting(CHARGE_A, STUDENT, OLD_REVENUE, "1000.00", "0.00", "150.00"),
                CHARGE_B, posting(CHARGE_B, STUDENT, REVENUE, "500.00", "0.00", "0.00"));

        CreditNoteLedgerPlan plan = CreditNoteLedgerPlan.of(both, postings, Map.of());

        assertThat(plan.entries()).contains(new Entry(OLD_REVENUE, null, Side.DEBIT, hnl("1000.00")),
                new Entry(REVENUE, null, Side.DEBIT, hnl("500.00")));
    }

    @Test
    void whatEarlierNotesCreditedCountsAgainstThePostingAndTheLastRemainderFitsExactly() {
        CreditNote rest = note(invoice(lineC()), request(LINE_C, "1035.00"));
        Map<UUID, OriginalChargePosting> postings = Map.of(CHARGE_C,
                posting(CHARGE_C, STUDENT, REVENUE, "1000.00", "100.00", "135.00"));

        // Nothing earlier: the posting is exactly the note. Anything earlier makes the note exceed the posting.
        assertThat(CreditNoteLedgerPlan.of(rest, postings, Map.of(CHARGE_C, credited("0.00", "0.00", "0.00"))).total())
                .isEqualTo(hnl("1035.00"));
        assertThatThrownBy(() -> CreditNoteLedgerPlan.of(rest, postings, Map.of(CHARGE_C, credited("0.01", "0.00", "0.00"))))
                .isInstanceOf(CreditNoteExceedsChargePostingException.class);
        assertThatThrownBy(() -> CreditNoteLedgerPlan.of(rest, postings, Map.of(CHARGE_C, credited("0.00", "0.01", "0.00"))))
                .isInstanceOf(CreditNoteExceedsChargePostingException.class);
        assertThatThrownBy(() -> CreditNoteLedgerPlan.of(rest, postings, Map.of(CHARGE_C, credited("0.00", "0.00", "0.01"))))
                .isInstanceOf(CreditNoteExceedsChargePostingException.class);
    }

    @Test
    void aPostingThatRecordedNoDiscountOrNoTaxCannotBeCreditedOneEvenWhenTheNoteAsksForIt() {
        // The charge posted 1,000.00 and no tax and no benefit, but the line the note credits carries both.
        CreditNote whole = note(invoice(lineC()), request(LINE_C, "1035.00"));
        Map<UUID, OriginalChargePosting> noTax = Map.of(CHARGE_C,
                posting(CHARGE_C, STUDENT, REVENUE, "1000.00", "100.00", "0.00"));
        Map<UUID, OriginalChargePosting> noBenefit = Map.of(CHARGE_C,
                posting(CHARGE_C, STUDENT, REVENUE, "1000.00", "0.00", "135.00"));

        assertThatThrownBy(() -> CreditNoteLedgerPlan.of(whole, noTax, Map.of()))
                .isInstanceOf(CreditNoteExceedsChargePostingException.class);
        assertThatThrownBy(() -> CreditNoteLedgerPlan.of(whole, noBenefit, Map.of()))
                .isInstanceOf(CreditNoteExceedsChargePostingException.class);
    }

    @Test
    void aBaseAbovePostedRevenueIsRefused() {
        CreditNote whole = note(invoice(lineA()), request(LINE_A, "1150.00"));
        Map<UUID, OriginalChargePosting> postings = Map.of(CHARGE_A,
                posting(CHARGE_A, STUDENT, REVENUE, "999.99", "0.00", "150.00"));

        assertThatThrownBy(() -> CreditNoteLedgerPlan.of(whole, postings, Map.of()))
                .isInstanceOf(CreditNoteExceedsChargePostingException.class);
    }

    @Test
    void chargesOfTwoStudentsAreRefusedBecauseANoteCreditsOneStudent() {
        CreditNote both = note(invoice(lineA(), lineB()), request(LINE_A, "1150.00"), request(LINE_B, "500.00"));
        Map<UUID, OriginalChargePosting> postings = Map.of(
                CHARGE_A, posting(CHARGE_A, STUDENT, REVENUE, "1000.00", "0.00", "150.00"),
                CHARGE_B, posting(CHARGE_B, OTHER_STUDENT, REVENUE, "500.00", "0.00", "0.00"));

        assertThatThrownBy(() -> CreditNoteLedgerPlan.of(both, postings, Map.of()))
                .isInstanceOf(CreditNoteStudentsDifferException.class);
    }

    @Test
    void aChargeWithoutItsPostingIsRefusedAsAnInvalidDocument() {
        CreditNote whole = note(invoice(lineA()), request(LINE_A, "1150.00"));

        assertThatThrownBy(() -> CreditNoteLedgerPlan.of(whole, Map.of(), Map.of()))
                .isInstanceOf(InvalidFiscalDocumentException.class);
    }

    @Test
    void aPostingInAnotherCurrencyThanTheNoteIsRefused() {
        CreditNote whole = note(invoice(lineB()), request(LINE_B, "500.00"));
        OriginalChargePosting usd = new OriginalChargePosting(CHARGE_B, STUDENT, RECEIVABLE, REVENUE,
                Money.of("500.00", CurrencyCode.USD), null, Money.zero(CurrencyCode.USD), null,
                Money.zero(CurrencyCode.USD));

        assertThatThrownBy(() -> CreditNoteLedgerPlan.of(whole, Map.of(CHARGE_B, usd), Map.of()))
                .isInstanceOf(com.confia.kernel.CurrencyMismatchException.class);
    }

    @Test
    void aPostingThatNamesNoStudentOnItsReceivableCannotBeBuilt() {
        assertThatThrownBy(() -> new OriginalChargePosting(CHARGE_A, null, RECEIVABLE, REVENUE, hnl("1.00"), null,
                hnl("0.00"), null, hnl("0.00"))).isInstanceOf(NullPointerException.class);
    }

    @Test
    void aPostingRefusesNegativeAmountsAnAmountWithNoAccountAndMixedCurrencies() {
        assertThatThrownBy(() -> new OriginalChargePosting(CHARGE_A, STUDENT, RECEIVABLE, REVENUE, hnl("-1.00"), null,
                hnl("0.00"), null, hnl("0.00"))).isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new OriginalChargePosting(CHARGE_A, STUDENT, RECEIVABLE, REVENUE, hnl("1.00"), null,
                hnl("1.00"), null, hnl("0.00"))).as("a benefit with no account").isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new OriginalChargePosting(CHARGE_A, STUDENT, RECEIVABLE, REVENUE, hnl("1.00"), null,
                hnl("0.00"), null, hnl("1.00"))).as("a tax with no account").isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new OriginalChargePosting(CHARGE_A, STUDENT, RECEIVABLE, REVENUE, hnl("1.00"), BENEFITS,
                Money.of("0.00", CurrencyCode.USD), null, hnl("0.00")))
                        .isInstanceOf(com.confia.kernel.CurrencyMismatchException.class);
    }

    @Test
    void whatEarlierNotesCreditedIsNeverNegativeAndStaysInOneCurrency() {
        assertThatThrownBy(() -> credited("-0.01", "0.00", "0.00")).isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> credited("0.00", "-0.01", "0.00")).isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> credited("0.00", "0.00", "-0.01")).isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new PreviouslyCredited(hnl("0.00"), hnl("0.00"), Money.of("0.00", CurrencyCode.USD)))
                .isInstanceOf(com.confia.kernel.CurrencyMismatchException.class);
        PreviouslyCredited none = PreviouslyCredited.none(CurrencyCode.USD);
        assertThat(none.base().isZero() && none.discount().isZero() && none.tax().isZero()).isTrue();
        assertThat(none.base().currency()).isEqualTo(CurrencyCode.USD);
    }

    @Test
    void theInputsOfThePlanAreNeverNull() {
        CreditNote whole = note(invoice(lineB()), request(LINE_B, "500.00"));

        assertThatThrownBy(() -> CreditNoteLedgerPlan.of(null, Map.of(), Map.of())).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> CreditNoteLedgerPlan.of(whole, null, Map.of())).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> CreditNoteLedgerPlan.of(whole, Map.of(), null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void theEntriesBalanceForAnyShareOfALineWithTaxAndDiscount() {
        Map<UUID, OriginalChargePosting> postings = Map.of(CHARGE_C,
                posting(CHARGE_C, STUDENT, REVENUE, "1000.00", "100.00", "135.00"));
        for (String amount : List.of("0.01", "0.02", "1.00", "333.33", "517.50", "1034.99", "1035.00")) {
            CreditNote partial = note(invoice(lineC()), request(LINE_C, amount));
            try {
                CreditNoteLedgerPlan plan = CreditNoteLedgerPlan.of(partial, postings, Map.of());
                assertThat(sum(plan, Side.DEBIT)).as(amount).isEqualTo(sum(plan, Side.CREDIT));
                assertThat(plan.total()).as(amount).isEqualTo(partial.grandTotal());
            } catch (CreditNoteExceedsUncreditedException e) {
                // A cent that cannot carry its share of the tax and the discount is refused by the note itself, before the plan.
            }
        }
    }
}
