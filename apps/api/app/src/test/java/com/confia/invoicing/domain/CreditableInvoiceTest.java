package com.confia.invoicing.domain;

import static com.confia.invoicing.domain.CreditNoteFixtures.CHARGE_A;
import static com.confia.invoicing.domain.CreditNoteFixtures.INVOICE;
import static com.confia.invoicing.domain.CreditNoteFixtures.INVOICE_ISSUER;
import static com.confia.invoicing.domain.CreditNoteFixtures.LINE_A;
import static com.confia.invoicing.domain.CreditNoteFixtures.LINE_B;
import static com.confia.invoicing.domain.CreditNoteFixtures.PAYMENT;
import static com.confia.invoicing.domain.CreditNoteFixtures.RATE;
import static com.confia.invoicing.domain.CreditNoteFixtures.hnl;
import static com.confia.invoicing.domain.CreditNoteFixtures.line;
import static com.confia.invoicing.domain.CreditNoteFixtures.lineA;
import static com.confia.invoicing.domain.CreditNoteFixtures.lineB;
import static com.confia.invoicing.domain.CreditNoteFixtures.note;
import static com.confia.invoicing.domain.CreditNoteFixtures.request;
import static com.confia.invoicing.domain.CreditNoteFixtures.usd;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.CurrencyMismatchException;
import com.confia.kernel.Money;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * What a credit note is built from: the invoice with what earlier notes credited of each of its lines, and the reasons of the
 * provisional catalog (pending the accountant, risk R02).
 */
class CreditableInvoiceTest {

    // --- A line and what was credited of it ---

    @Test
    void aLineThatNobodyCreditedHasEverythingLeft() {
        CreditableLine untouched = lineA();

        assertThat(untouched.remainingTotal()).isEqualTo(hnl("1150.00"));
        assertThat(untouched.remainingTax()).isEqualTo(hnl("150.00"));
        assertThat(untouched.remainingDiscount()).isEqualTo(hnl("0.00"));
        assertThat(untouched.creditedTotal()).isEqualTo(hnl("0.00"));
        assertThat(untouched.lineId()).isEqualTo(LINE_A);
    }

    @Test
    void theBaseThatIsLeftIsWhatIsLeftOfTheTotalLessTheTaxPlusTheDiscount() {
        CreditableLine credited = new CreditableLine(LINE_A, lineA().line(), hnl("575.00"), hnl("75.00"), hnl("0.00"));

        assertThat(credited.remainingBase()).isEqualTo(hnl("500.00"));
        assertThat(lineA().remainingBase()).isEqualTo(hnl("1000.00"));
    }

    @Test
    void whatEarlierNotesCreditedIsTakenOffWhatIsLeft() {
        CreditableLine line = CreditableLine.untouched(LINE_A,
                line(CHARGE_A, 1, CurrencyCode.HNL, "1000.00", "100.00", RATE, "135.00", "1035.00"));
        CreditableLine credited = new CreditableLine(LINE_A, line.line(), hnl("500.00"), hnl("60.00"), hnl("40.00"));

        assertThat(credited.remainingTotal()).isEqualTo(hnl("535.00"));
        assertThat(credited.remainingTax()).isEqualTo(hnl("75.00"));
        assertThat(credited.remainingDiscount()).isEqualTo(hnl("60.00"));
    }

    @Test
    void whatWasCreditedIsNeverNegativeNorMoreThanTheLineHasInTotalTaxOrDiscount() {
        FiscalDocumentLine base = lineA().line();
        for (Money[] bad : new Money[][] {{hnl("-0.01"), hnl("0.00"), hnl("0.00")}, {hnl("0.00"), hnl("-0.01"), hnl("0.00")},
                {hnl("0.00"), hnl("0.00"), hnl("-0.01")}, {hnl("1150.01"), hnl("0.00"), hnl("0.00")},
                {hnl("0.00"), hnl("150.01"), hnl("0.00")}, {hnl("0.00"), hnl("0.00"), hnl("0.01")},
                // 1,150.00 credited with 149.99 of tax is 1,000.01 of base, above the 1,000.00 of the line
                {hnl("1150.00"), hnl("149.99"), hnl("0.00")}}) {
            assertThatThrownBy(() -> new CreditableLine(LINE_A, base, bad[0], bad[1], bad[2]))
                    .isInstanceOf(InvalidFiscalDocumentException.class);
        }
        // The limits themselves are accepted.
        assertThat(new CreditableLine(LINE_A, base, hnl("1150.00"), hnl("150.00"), hnl("0.00")).remainingTotal())
                .isEqualTo(hnl("0.00"));
    }

    @Test
    void whatWasCreditedIsInTheCurrencyOfTheLine() {
        FiscalDocumentLine base = lineA().line();

        assertThatThrownBy(() -> new CreditableLine(LINE_A, base, usd("1.00"), hnl("0.00"), hnl("0.00")))
                .isInstanceOf(CurrencyMismatchException.class);
        assertThatThrownBy(() -> new CreditableLine(LINE_A, base, hnl("1.00"), usd("0.00"), hnl("0.00")))
                .isInstanceOf(CurrencyMismatchException.class);
        assertThatThrownBy(() -> new CreditableLine(LINE_A, base, hnl("1.00"), hnl("0.00"), usd("0.00")))
                .isInstanceOf(CurrencyMismatchException.class);
    }

    @Test
    void aLineRequiresItsIdentifierItsContentAndItsAmounts() {
        FiscalDocumentLine base = lineA().line();
        Money zero = hnl("0.00");

        assertThatThrownBy(() -> new CreditableLine(null, base, zero, zero, zero)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CreditableLine(LINE_A, null, zero, zero, zero)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CreditableLine(LINE_A, base, null, zero, zero)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CreditableLine(LINE_A, base, zero, null, zero)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CreditableLine(LINE_A, base, zero, zero, null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> CreditableLine.untouched(LINE_A, null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void creditingALineAddsTheCreditedAmountsAndOnlyOfThatLine() {
        CreditNoteLine credited = note(CreditNoteFixtures.invoice(lineA()), request(LINE_A, "575.00")).lines().getFirst();

        CreditableLine after = lineA().after(credited);

        assertThat(after.creditedTotal()).isEqualTo(hnl("575.00"));
        assertThat(after.creditedTax()).isEqualTo(hnl("75.00"));
        assertThat(after.creditedDiscount()).isEqualTo(hnl("0.00"));
        assertThat(after.remainingTotal()).isEqualTo(hnl("575.00"));
        assertThat(after.line()).isEqualTo(lineA().line());
        assertThatThrownBy(() -> lineB().after(credited)).isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> after.after(null)).isInstanceOf(NullPointerException.class);
        // Crediting more than the line has is refused by the line itself.
        CreditableLine twice = after.after(credited);
        assertThat(twice.remainingTotal()).isEqualTo(hnl("0.00"));
        assertThatThrownBy(() -> twice.after(credited)).isInstanceOf(InvalidFiscalDocumentException.class);
    }

    @Test
    void aNoteLineNamesTheLineItCreditsAndItsContent() {
        FiscalDocumentLine content = lineA().line();

        assertThat(new CreditNoteLine(LINE_A, content).line()).isSameAs(content);
        assertThatThrownBy(() -> new CreditNoteLine(null, content)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CreditNoteLine(LINE_A, null)).isInstanceOf(NullPointerException.class);
    }

    // --- The invoice ---

    @Test
    void anInvoiceKnowsItsLinesItsCurrencyItsIssuerAndItsPayment() {
        CreditableInvoice invoice = new CreditableInvoice(INVOICE, FiscalDocumentType.INVOICE, FiscalDocumentStatus.CREDITED,
                INVOICE_ISSUER, PAYMENT, List.of(lineA(), lineB()));

        assertThat(invoice.id()).isEqualTo(INVOICE);
        assertThat(invoice.status()).isEqualTo(FiscalDocumentStatus.CREDITED);
        assertThat(invoice.issuedBy()).isEqualTo(INVOICE_ISSUER);
        assertThat(invoice.paymentId()).isEqualTo(PAYMENT);
        assertThat(invoice.currency()).isEqualTo(CurrencyCode.HNL);
        assertThat(invoice.lines()).hasSize(2);
        assertThat(invoice.line(LINE_B)).contains(lineB());
        assertThat(invoice.line(UUID.randomUUID())).isEmpty();
        assertThatThrownBy(() -> invoice.lines().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void onlyAnInvoiceWithLinesOfOneCurrencyAndDistinctIdentifiersIsCreditable() {
        assertThatThrownBy(() -> new CreditableInvoice(INVOICE, FiscalDocumentType.CREDIT_NOTE, FiscalDocumentStatus.ISSUED,
                INVOICE_ISSUER, PAYMENT, List.of(lineA()))).isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new CreditableInvoice(INVOICE, FiscalDocumentType.INVOICE, FiscalDocumentStatus.ISSUED,
                INVOICE_ISSUER, PAYMENT, List.of())).isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new CreditableInvoice(INVOICE, FiscalDocumentType.INVOICE, FiscalDocumentStatus.ISSUED,
                INVOICE_ISSUER, PAYMENT, List.of(lineA(), lineA()))).isInstanceOf(InvalidFiscalDocumentException.class);
        CreditableLine inUsd = CreditableLine.untouched(LINE_B,
                line(CreditNoteFixtures.CHARGE_B, 2, CurrencyCode.USD, "10.00", "0.00", null, "0.00", "10.00"));
        assertThatThrownBy(() -> new CreditableInvoice(INVOICE, FiscalDocumentType.INVOICE, FiscalDocumentStatus.ISSUED,
                INVOICE_ISSUER, PAYMENT, List.of(lineA(), inUsd))).isInstanceOf(CurrencyMismatchException.class);
    }

    @Test
    void anInvoiceRequiresEveryPart() {
        List<CreditableLine> lines = List.of(lineA());

        assertThatThrownBy(() -> new CreditableInvoice(null, FiscalDocumentType.INVOICE, FiscalDocumentStatus.ISSUED,
                INVOICE_ISSUER, PAYMENT, lines)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CreditableInvoice(INVOICE, null, FiscalDocumentStatus.ISSUED, INVOICE_ISSUER, PAYMENT,
                lines)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CreditableInvoice(INVOICE, FiscalDocumentType.INVOICE, null, INVOICE_ISSUER, PAYMENT,
                lines)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CreditableInvoice(INVOICE, FiscalDocumentType.INVOICE, FiscalDocumentStatus.ISSUED, null,
                PAYMENT, lines)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CreditableInvoice(INVOICE, FiscalDocumentType.INVOICE, FiscalDocumentStatus.ISSUED,
                INVOICE_ISSUER, null, lines)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CreditableInvoice(INVOICE, FiscalDocumentType.INVOICE, FiscalDocumentStatus.ISSUED,
                INVOICE_ISSUER, PAYMENT, null)).isInstanceOf(NullPointerException.class);
    }

    // --- The reasons ---

    @Test
    void theReasonsOfTheProvisionalCatalogHaveTheirCodesAndOnlyOtherNeedsText() {
        assertThat(CreditNoteReason.values()).extracting(CreditNoteReason::code).containsExactly("amount_error",
                "concept_error", "later_scholarship_or_discount", "payment_refund", "other");
        for (CreditNoteReason reason : CreditNoteReason.values()) {
            assertThat(CreditNoteReason.parse(reason.code())).isEqualTo(reason);
            assertThat(reason.requiresText()).as(reason.code()).isEqualTo(reason == CreditNoteReason.OTHER);
        }
    }

    @Test
    void aReasonThatIsNotOfTheCatalogIsRefused() {
        for (String bad : new String[] {null, "", "OTHER", "Other", "because", " other"}) {
            assertThatThrownBy(() -> CreditNoteReason.parse(bad)).as(String.valueOf(bad))
                    .isInstanceOf(InvalidFiscalDocumentException.class);
        }
    }

    @Test
    void theDomainErrorsHaveTheirStableCodes() {
        assertThat(new CreditNoteExceedsUncreditedException().code()).isEqualTo("credit-note-exceeds-uncredited");
        assertThat(new CreditNoteInvoiceVoidedException().code()).isEqualTo("credit-note-invoice-voided");
        assertThat(new CreditNoteSameActorException().code()).isEqualTo("credit-note-same-actor");
        assertThat(new CreditNoteReasonRequiredException().code()).isEqualTo("credit-note-reason-required");
    }
}
