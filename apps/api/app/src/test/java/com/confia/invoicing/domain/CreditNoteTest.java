package com.confia.invoicing.domain;

import static com.confia.invoicing.domain.CreditNoteFixtures.ISSUED_AT;
import static com.confia.invoicing.domain.CreditNoteFixtures.ISSUER;
import static com.confia.invoicing.domain.CreditNoteFixtures.INVOICE;
import static com.confia.invoicing.domain.CreditNoteFixtures.INVOICE_ISSUER;
import static com.confia.invoicing.domain.CreditNoteFixtures.LINE_A;
import static com.confia.invoicing.domain.CreditNoteFixtures.LINE_B;
import static com.confia.invoicing.domain.CreditNoteFixtures.LINE_C;
import static com.confia.invoicing.domain.CreditNoteFixtures.LINE_D;
import static com.confia.invoicing.domain.CreditNoteFixtures.NOTE;
import static com.confia.invoicing.domain.CreditNoteFixtures.NOTE_ISSUER;
import static com.confia.invoicing.domain.CreditNoteFixtures.PAYMENT;
import static com.confia.invoicing.domain.CreditNoteFixtures.RANGE;
import static com.confia.invoicing.domain.CreditNoteFixtures.RATE;
import static com.confia.invoicing.domain.CreditNoteFixtures.RECEIVER;
import static com.confia.invoicing.domain.CreditNoteFixtures.allocation;
import static com.confia.invoicing.domain.CreditNoteFixtures.hnl;
import static com.confia.invoicing.domain.CreditNoteFixtures.invoice;
import static com.confia.invoicing.domain.CreditNoteFixtures.line;
import static com.confia.invoicing.domain.CreditNoteFixtures.lineA;
import static com.confia.invoicing.domain.CreditNoteFixtures.lineB;
import static com.confia.invoicing.domain.CreditNoteFixtures.lineC;
import static com.confia.invoicing.domain.CreditNoteFixtures.lineD;
import static com.confia.invoicing.domain.CreditNoteFixtures.note;
import static com.confia.invoicing.domain.CreditNoteFixtures.range;
import static com.confia.invoicing.domain.CreditNoteFixtures.request;
import static com.confia.invoicing.domain.CreditNoteFixtures.usd;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.CurrencyMismatchException;
import com.confia.kernel.Money;
import com.confia.kernel.Percentage;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The credit note of an issued invoice: what it credits by line, the proration of the tax and the discount (HALF_UP to two
 * decimals, from the exact quotient), the exact remainder of a line that is credited whole, the rounding difference across the
 * lines of a note, the exact totals (INV-30), the refusals, and the canonical content that is hashed outside the domain (INV-25).
 * The fiscal values (credit by line, the proration, the type code 03 and the reasons) are PROVISIONAL, pending the accountant
 * (risk R02). Names, RTN and amounts are fictional.
 */
class CreditNoteTest {

    private static final UUID LINE_E1 = UUID.fromString("00000000-0000-0000-0000-0000000a00e1");
    private static final UUID LINE_E2 = UUID.fromString("00000000-0000-0000-0000-0000000a00e2");

    private static CreditableLine plain(UUID id, int number, String base, String discount, Percentage rate, String tax,
            String total) {
        return CreditableLine.untouched(id, line(UUID.nameUUIDFromBytes(id.toString().getBytes()), number, CurrencyCode.HNL, base,
                discount, rate, tax, total));
    }

    private static CreditableLine withCredited(CreditableLine line, String total, String tax, String discount) {
        return new CreditableLine(line.lineId(), line.line(), hnl(total), hnl(tax), hnl(discount));
    }

    private static CreditNoteLine only(CreditNote note) {
        assertThat(note.lines()).hasSize(1);
        return note.lines().getFirst();
    }

    // --- The first partial note ---

    @Test
    void aFirstPartialNoteCreditsTheAmountAskedWithItsTaxProratedFromTheOriginalLine() {
        CreditNote note = note(invoice(lineA()), request(LINE_A, "575.00"));

        CreditNoteLine credited = only(note);
        assertThat(credited.originalLineId()).isEqualTo(LINE_A);
        FiscalDocumentLine line = credited.line();
        assertThat(line.lineNumber()).isEqualTo(1);
        assertThat(line.chargeId()).isEqualTo(CreditNoteFixtures.CHARGE_A);
        assertThat(line.description()).isEqualTo("Tuition 2026-01");
        assertThat(line.quantity()).isEqualTo(1);
        assertThat(line.taxRatePercent()).isEqualTo(RATE);
        assertThat(line.taxAmount()).isEqualTo(hnl("75.00"));
        assertThat(line.discountAmount()).isEqualTo(hnl("0.00"));
        assertThat(line.unitPrice()).isEqualTo(hnl("500.00"));
        assertThat(line.lineTotal()).isEqualTo(hnl("575.00"));
        assertThat(note.subtotal()).isEqualTo(hnl("500.00"));
        assertThat(note.discountTotal()).isEqualTo(hnl("0.00"));
        assertThat(note.taxTotal()).isEqualTo(hnl("75.00"));
        assertThat(note.grandTotal()).isEqualTo(hnl("575.00"));
        assertThat(note.completesInvoice()).isFalse();
    }

    @Test
    void theNoteCopiesTheNumberTheRangeAndWhoWroteItAndPointsToItsInvoice() {
        CreditNote note = note(invoice(lineA()), request(LINE_A, "575.00"));

        assertThat(note.id()).isEqualTo(NOTE);
        assertThat(note.documentType()).isEqualTo(FiscalDocumentType.CREDIT_NOTE);
        assertThat(note.status()).isEqualTo(FiscalDocumentStatus.ISSUED);
        assertThat(note.caiRangeId()).isEqualTo(RANGE);
        assertThat(note.number().format()).isEqualTo("001-002-03-00000001");
        assertThat(note.number().typeCode()).isEqualTo("03");
        assertThat(note.cai()).isEqualTo("A1B2C3-D4E5F6");
        assertThat(note.authorizedFrom()).isEqualTo(1);
        assertThat(note.authorizedTo()).isEqualTo(1000);
        assertThat(note.issuanceDeadline()).isEqualTo(java.time.LocalDate.of(2027, 11, 30));
        assertThat(note.issuedAt()).isEqualTo(ISSUED_AT);
        assertThat(note.issuer()).isEqualTo(ISSUER);
        assertThat(note.receiver()).isEqualTo(RECEIVER);
        assertThat(note.paymentId()).isEqualTo(PAYMENT);
        assertThat(note.originalInvoiceId()).isEqualTo(INVOICE);
        assertThat(note.reason()).isEqualTo(CreditNoteReason.AMOUNT_ERROR);
        assertThat(note.reasonText()).isNull();
        assertThat(note.issuedBy()).isEqualTo(NOTE_ISSUER);
        assertThat(note.currency()).isEqualTo(CurrencyCode.HNL);
    }

    @Test
    void theIssuanceInstantIsTruncatedToMicrosecondsLikeTheDatabaseKeepsIt() {
        CreditNote note = CreditNote.issue(NOTE, allocation(), invoice(lineA()), ISSUER, RECEIVER,
                List.of(request(LINE_A, "10.00")), CreditNoteReason.AMOUNT_ERROR, null, NOTE_ISSUER,
                Instant.parse("2026-12-02T15:00:00.123456789Z"));

        assertThat(note.issuedAt()).isEqualTo(Instant.parse("2026-12-02T15:00:00.123456Z"));
    }

    // --- A second partial note and the note that closes the line ---

    @Test
    void aSecondPartialNoteProratesFromTheOriginalLineAndNotFromWhatIsLeft() {
        CreditableLine afterTheFirst = withCredited(lineA(), "575.00", "75.00", "0.00");

        CreditNoteLine credited = only(note(invoice(afterTheFirst), request(LINE_A, "300.00")));

        // 150.00 x 300.00 / 1150.00 = 39.1304...
        assertThat(credited.line().taxAmount()).isEqualTo(hnl("39.13"));
        assertThat(credited.line().unitPrice()).isEqualTo(hnl("260.87"));
        assertThat(credited.line().lineTotal()).isEqualTo(hnl("300.00"));
    }

    @Test
    void theNoteThatCreditsWhatIsLeftOfALineCreditsExactlyTheRemainderOfTaxAndBaseNotAProportion() {
        // Earlier notes credited 1,000.00 with 130.44 of tax (the proration rounded up): 150.00 and 19.56 are left. The
        // proportion of 150.00 would give 19.57, which would credit a cent of tax more than the line has.
        CreditableLine almostAll = withCredited(lineA(), "1000.00", "130.44", "0.00");

        CreditNote closing = note(invoice(almostAll), request(LINE_A, "150.00"));

        assertThat(only(closing).line().taxAmount()).isEqualTo(hnl("19.56"));
        assertThat(only(closing).line().unitPrice()).isEqualTo(hnl("130.44"));
        assertThat(closing.completesInvoice()).isTrue();
    }

    @Test
    void theRemainderIncludesTheDiscountThatEarlierNotesLeft() {
        // Line C: 1,000.00 - 100.00 + 135.00 = 1,035.00. Credited so far: 1,000.00 with 130.43 of tax and 96.62 of discount.
        CreditableLine almostAll = withCredited(lineC(), "1000.00", "130.43", "96.62");

        CreditNoteLine closing = only(note(invoice(almostAll), request(LINE_C, "35.00")));

        assertThat(closing.line().taxAmount()).isEqualTo(hnl("4.57"));
        assertThat(closing.line().discountAmount()).isEqualTo(hnl("3.38"));
        assertThat(closing.line().unitPrice()).isEqualTo(hnl("33.81"));
    }

    @Test
    void threePartialNotesOfOneLineSumExactlyToTheLineWhateverTheRoundingOfEachOne() {
        // 99.90 + 0.10 of tax = 100.00 credited in 33.33, 33.33 and the remainder 33.34. By proportion each tax is 0.03 and
        // the three would give 0.09; the closing note takes the 0.04 that is left, so the notes add up to the line.
        CreditNote first = note(invoice(lineD()), request(LINE_D, "33.33"));
        CreditableLine afterFirst = lineD().after(only(first));
        CreditNote second = note(invoice(afterFirst), request(LINE_D, "33.33"));
        CreditableLine afterSecond = afterFirst.after(only(second));
        CreditNote third = note(invoice(afterSecond), request(LINE_D, "33.34"));

        assertThat(only(first).line().taxAmount()).isEqualTo(hnl("0.03"));
        assertThat(only(second).line().taxAmount()).isEqualTo(hnl("0.03"));
        assertThat(only(third).line().taxAmount()).isEqualTo(hnl("0.04"));
        Money total = Money.zero(CurrencyCode.HNL);
        Money tax = Money.zero(CurrencyCode.HNL);
        Money base = Money.zero(CurrencyCode.HNL);
        for (CreditNote each : List.of(first, second, third)) {
            total = total.add(each.grandTotal());
            tax = tax.add(each.taxTotal());
            base = base.add(each.subtotal());
        }
        assertThat(total).isEqualTo(hnl("100.00"));
        assertThat(tax).isEqualTo(hnl("0.10"));
        assertThat(base).isEqualTo(hnl("99.90"));
        assertThat(third.completesInvoice()).isTrue();
        assertThat(second.completesInvoice()).isFalse();
    }

    // --- The limit of a line (INV-29) ---

    @Test
    void aNoteNeverCreditsMoreThanWhatIsLeftOfTheLine() {
        assertThatThrownBy(() -> note(invoice(lineA()), request(LINE_A, "1150.01")))
                .isInstanceOf(CreditNoteExceedsUncreditedException.class);
        CreditableLine halfCredited = withCredited(lineA(), "575.00", "75.00", "0.00");
        assertThatThrownBy(() -> note(invoice(halfCredited), request(LINE_A, "575.01")))
                .isInstanceOf(CreditNoteExceedsUncreditedException.class);
        // The whole remainder is accepted, to the cent.
        assertThat(only(note(invoice(halfCredited), request(LINE_A, "575.00"))).line().lineTotal()).isEqualTo(hnl("575.00"));
    }

    @Test
    void aLineThatIsAlreadyCreditedWholeAcceptsNothingMore() {
        CreditableLine all = withCredited(lineA(), "1150.00", "150.00", "0.00");

        assertThatThrownBy(() -> note(invoice(all), request(LINE_A, "0.01")))
                .isInstanceOf(CreditNoteExceedsUncreditedException.class);
    }

    @Test
    void anAmountThatIsNotAboveZeroNorAWholeNumberOfCentsIsRefusedAtTheRequestLine() {
        assertThatThrownBy(() -> request(LINE_A, "0.00")).isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> request(LINE_A, "-1.00")).isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> request(LINE_A, "0.001")).isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> request(LINE_A, "10.005")).isInstanceOf(InvalidFiscalDocumentException.class);
        assertThat(request(LINE_A, "0.01").amount()).isEqualTo(hnl("0.01"));
        assertThatThrownBy(() -> new CreditRequestLine(null, hnl("1.00"))).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CreditRequestLine(LINE_A, null)).isInstanceOf(NullPointerException.class);
    }

    // --- Lines of other kinds ---

    @Test
    void anExemptLineCreditsNoTaxAndKeepsNoRate() {
        CreditNoteLine credited = only(note(invoice(lineB()), request(LINE_B, "250.00")));

        assertThat(credited.line().taxRatePercent()).isNull();
        assertThat(credited.line().taxAmount()).isEqualTo(hnl("0.00"));
        assertThat(credited.line().discountAmount()).isEqualTo(hnl("0.00"));
        assertThat(credited.line().unitPrice()).isEqualTo(hnl("250.00"));
        CreditNote whole = note(invoice(lineB()), request(LINE_B, "500.00"));
        assertThat(only(whole).line().taxAmount()).isEqualTo(hnl("0.00"));
        assertThat(whole.completesInvoice()).isTrue();
    }

    @Test
    void aLineWithDiscountCreditsTheDiscountInProportionToo() {
        // Half of 1,035.00: tax 67.50 (of 135.00), discount 50.00 (of 100.00) and 500.00 of base: 500.00 - 50.00 + 67.50.
        CreditNoteLine credited = only(note(invoice(lineC()), request(LINE_C, "517.50")));

        assertThat(credited.line().taxAmount()).isEqualTo(hnl("67.50"));
        assertThat(credited.line().discountAmount()).isEqualTo(hnl("50.00"));
        assertThat(credited.line().unitPrice()).isEqualTo(hnl("500.00"));
        assertThat(credited.line().lineTotal()).isEqualTo(hnl("517.50"));
    }

    @Test
    void aNoteInDollarsCreditsDollars() {
        CreditableLine inUsd = CreditableLine.untouched(LINE_A,
                line(CreditNoteFixtures.CHARGE_A, 1, CurrencyCode.USD, "100.00", "0.00", RATE, "15.00", "115.00"));

        CreditNote note = note(invoice(inUsd), new CreditRequestLine(LINE_A, usd("57.50")));

        assertThat(note.currency()).isEqualTo(CurrencyCode.USD);
        assertThat(note.taxTotal()).isEqualTo(usd("7.50"));
        assertThat(note.subtotal()).isEqualTo(usd("50.00"));
        assertThat(note.grandTotal()).isEqualTo(usd("57.50"));
    }

    @Test
    void anAmountInAnotherCurrencyThanTheInvoiceIsRefusedNeverConverted() {
        assertThatThrownBy(() -> note(invoice(lineA()), new CreditRequestLine(LINE_A, usd("10.00"))))
                .isInstanceOf(CurrencyMismatchException.class);
    }

    @Test
    void severalLinesMakeOneNoteWhoseTotalsAreTheExactSumsOfItsLines() {
        CreditNote note = note(invoice(lineA(), lineB(), lineC()), request(LINE_A, "1150.00"), request(LINE_C, "517.50"),
                request(LINE_B, "100.00"));

        assertThat(note.lines()).hasSize(3);
        assertThat(note.lines().get(0).line().lineNumber()).isEqualTo(1);
        assertThat(note.lines().get(1).line().lineNumber()).isEqualTo(2);
        assertThat(note.lines().get(2).line().lineNumber()).isEqualTo(3);
        assertThat(note.lines().get(2).originalLineId()).isEqualTo(LINE_B);
        // base 1000.00 + 500.00 + 100.00, discount 50.00, tax 150.00 + 67.50
        assertThat(note.subtotal()).isEqualTo(hnl("1600.00"));
        assertThat(note.discountTotal()).isEqualTo(hnl("50.00"));
        assertThat(note.taxTotal()).isEqualTo(hnl("217.50"));
        assertThat(note.grandTotal()).isEqualTo(hnl("1767.50"));
        assertThat(note.subtotal().subtract(note.discountTotal()).add(note.taxTotal())).isEqualTo(note.grandTotal());
        assertThat(note.completesInvoice()).isFalse();
    }

    // --- The rounding difference across the lines of a note ---

    @Test
    void theRoundingDifferenceAcrossTheLinesOfANoteGoesToTheLastLineSoTheTaxOfTheNoteIsRoundedOnce() {
        // Two lines of 100.00 with 10.00 of tax, 0.05 credited of each: every share is 0.005, which rounds to 0.01, so line by
        // line the note would carry 0.02 of tax when the exact tax of the note is 0.01. The last line takes the difference.
        Percentage rate = Percentage.of("11.1111");
        CreditableLine e1 = plain(LINE_E1, 1, "90.00", "0.00", rate, "10.00", "100.00");
        CreditableLine e2 = plain(LINE_E2, 2, "90.00", "0.00", rate, "10.00", "100.00");

        CreditNote note = note(invoice(e1, e2), request(LINE_E1, "0.05"), request(LINE_E2, "0.05"));

        assertThat(note.lines().get(0).line().taxAmount()).isEqualTo(hnl("0.01"));
        assertThat(note.lines().get(0).line().unitPrice()).isEqualTo(hnl("0.04"));
        assertThat(note.lines().get(1).line().taxAmount()).isEqualTo(hnl("0.00"));
        assertThat(note.lines().get(1).line().unitPrice()).isEqualTo(hnl("0.05"));
        assertThat(note.taxTotal()).isEqualTo(hnl("0.01"));
        assertThat(note.subtotal()).isEqualTo(hnl("0.09"));
        assertThat(note.grandTotal()).isEqualTo(hnl("0.10"));
    }

    @Test
    void theRoundingDifferenceOfTheDiscountGoesToTheLastLineToo() {
        // 100.00 - 10.00 = 90.00 (exempt): 0.05 credited of each, every discount share is 0.00555... and rounds to 0.01.
        CreditableLine f1 = plain(LINE_E1, 1, "100.00", "10.00", null, "0.00", "90.00");
        CreditableLine f2 = plain(LINE_E2, 2, "100.00", "10.00", null, "0.00", "90.00");

        CreditNote note = note(invoice(f1, f2), request(LINE_E1, "0.05"), request(LINE_E2, "0.05"));

        assertThat(note.lines().get(0).line().discountAmount()).isEqualTo(hnl("0.01"));
        assertThat(note.lines().get(0).line().unitPrice()).isEqualTo(hnl("0.06"));
        assertThat(note.lines().get(1).line().discountAmount()).isEqualTo(hnl("0.00"));
        assertThat(note.lines().get(1).line().unitPrice()).isEqualTo(hnl("0.05"));
        assertThat(note.discountTotal()).isEqualTo(hnl("0.01"));
        assertThat(note.grandTotal()).isEqualTo(hnl("0.10"));
    }

    @Test
    void theLastLineThatIsNotCreditedWholeAbsorbsTheDifferenceAndALineCreditedWholeKeepsItsRemainder() {
        Percentage rate = Percentage.of("11.1111");
        CreditableLine e1 = plain(LINE_E1, 1, "90.00", "0.00", rate, "10.00", "100.00");
        CreditableLine e2 = plain(LINE_E2, 2, "90.00", "0.00", rate, "10.00", "100.00");

        CreditNote note = note(invoice(e1, e2, lineB()), request(LINE_E1, "0.05"), request(LINE_E2, "0.05"),
                request(LINE_B, "500.00"));

        assertThat(note.lines().get(1).line().taxAmount()).isEqualTo(hnl("0.00"));
        assertThat(note.lines().get(2).line().unitPrice()).isEqualTo(hnl("500.00"));
        assertThat(note.lines().get(2).line().taxAmount()).isEqualTo(hnl("0.00"));
        // A whole line first and a partial one last: the partial one is the last that takes a difference.
        CreditNote reversed = note(invoice(lineB(), e1, e2), request(LINE_B, "500.00"), request(LINE_E1, "0.05"),
                request(LINE_E2, "0.05"));
        assertThat(reversed.lines().get(0).line().unitPrice()).isEqualTo(hnl("500.00"));
        assertThat(reversed.lines().get(1).line().taxAmount()).isEqualTo(hnl("0.01"));
        assertThat(reversed.lines().get(2).line().taxAmount()).isEqualTo(hnl("0.00"));
    }

    @Test
    void theDifferenceGoesToTheLastLineThatCanTakeItNeverBelowZeroNorAboveWhatIsLeftOfALine() {
        // The last line would be at -0.01, so the line before it takes the difference.
        Percentage rate = Percentage.of("1.0101");
        CreditableLine g1 = plain(LINE_E1, 1, "99.00", "0.00", rate, "1.00", "100.00");
        CreditableLine g2 = plain(LINE_E2, 2, "99.00", "0.00", rate, "1.00", "100.00");
        CreditableLine g3 = plain(LINE_A, 3, "99.00", "0.00", rate, "1.00", "100.00");
        CreditNote below = note(invoice(g1, g2, g3), request(LINE_E1, "0.50"), request(LINE_E2, "0.50"), request(LINE_A, "0.01"));
        assertThat(below.lines().get(0).line().taxAmount()).isEqualTo(hnl("0.01"));
        assertThat(below.lines().get(1).line().taxAmount()).isEqualTo(hnl("0.00"));
        assertThat(below.lines().get(2).line().taxAmount()).isEqualTo(hnl("0.00"));
        assertThat(below.taxTotal()).isEqualTo(hnl("0.01"));

        // The last line has no tax left to take the cent, so the first one takes it.
        CreditableLine h1 = plain(LINE_E1, 1, "99.00", "0.00", rate, "1.00", "100.00");
        CreditableLine h2 = withCredited(plain(LINE_E2, 2, "99.00", "0.00", rate, "1.00", "100.00"), "0.00", "1.00", "0.00");
        CreditNote above = note(invoice(h1, h2), request(LINE_E1, "0.49"), request(LINE_E2, "0.49"));
        assertThat(above.lines().get(0).line().taxAmount()).isEqualTo(hnl("0.01"));
        assertThat(above.lines().get(1).line().taxAmount()).isEqualTo(hnl("0.00"));
        assertThat(above.taxTotal()).isEqualTo(hnl("0.01"));
    }

    @Test
    void whenNoLineCanTakeTheDifferenceTheLinesKeepTheirOwnRoundingAndTheNoteStaysValid() {
        // Both lines have no tax left: the exact tax of the note is 0.01 but nothing can carry it.
        Percentage rate = Percentage.of("1.0101");
        CreditableLine h1 = withCredited(plain(LINE_E1, 1, "99.00", "0.00", rate, "1.00", "100.00"), "0.00", "1.00", "0.00");
        CreditableLine h2 = withCredited(plain(LINE_E2, 2, "99.00", "0.00", rate, "1.00", "100.00"), "0.00", "1.00", "0.00");

        CreditNote note = note(invoice(h1, h2), request(LINE_E1, "0.49"), request(LINE_E2, "0.49"));

        assertThat(note.taxTotal()).isEqualTo(hnl("0.00"));
        assertThat(note.grandTotal()).isEqualTo(hnl("0.98"));
    }

    @Test
    void aSmallRequestIsNotRefusedBecauseTheDifferenceWouldTakeALineToAZeroBase() {
        // Repro of the verifier: the cent of difference used to land on the 0.01 line and make its tax equal its amount.
        CreditNote small = note(invoice(lineA(), lineC(), lineD()), request(LINE_A, "0.03"), request(LINE_C, "0.03"),
                request(LINE_D, "0.01"));
        assertThat(small.grandTotal()).isEqualTo(hnl("0.07"));
        for (CreditNoteLine credited : small.lines()) {
            assertThat(credited.line().unitPrice().isPositive()).isTrue();
        }
        CreditNote second = note(invoice(lineA(), lineC(), lineD()), request(LINE_A, "0.10"), request(LINE_C, "352.23"),
                request(LINE_D, "0.01"));
        assertThat(second.grandTotal()).isEqualTo(hnl("352.34"));
        for (CreditNoteLine credited : second.lines()) {
            assertThat(credited.line().unitPrice().isPositive()).isTrue();
        }
    }

    @Test
    void aLineWithNoBaseLeftTakesNoMoreEvenIfItsTotalIsNotSpentAndTheErrorIsADomainOne() {
        // 1,000.00 of 1,150.00 credited with no tax: all the base is gone and only the tax is left, which no line can carry.
        CreditableLine drifted = withCredited(lineA(), "1000.00", "0.00", "0.00");

        assertThatThrownBy(() -> note(invoice(drifted), request(LINE_A, "100.00")))
                .isInstanceOf(CreditNoteExceedsUncreditedException.class);
        assertThatThrownBy(() -> note(invoice(drifted), request(LINE_A, "150.00")))
                .isInstanceOf(CreditNoteExceedsUncreditedException.class);
    }

    @Test
    void whenTheProportionalTaxWouldCreditMoreBaseThanIsLeftTheTaxIsRaisedWithinWhatIsLeft() {
        // 100.00 line with 10.00 of tax, 90.00 of base. Earlier notes credited 89.98 of base (89.98 total, no tax): 0.02 of
        // base is left and a line keeps one cent of it for the closing note. A request of 10.00 by proportion has 1.00 of tax and
        // 9.00 of base, above the 0.01 it may take, so the tax is raised to 9.99 and the base falls to 0.01.
        CreditableLine drifted = withCredited(plain(LINE_E1, 1, "90.00", "0.00", Percentage.of("11.1111"), "10.00", "100.00"),
                "89.98", "0.00", "0.00");

        CreditNoteLine credited = only(note(invoice(drifted), request(LINE_E1, "10.00")));

        assertThat(credited.line().taxAmount()).isEqualTo(hnl("9.99"));
        assertThat(credited.line().unitPrice()).isEqualTo(hnl("0.01"));
    }

    @Test
    void theTaxOfALineIsNeverMoreThanWhatEarlierNotesLeftOfIt() {
        // 99.99 of 100.00 would carry 1.00 of the tax by proportion, but earlier notes left 0.01 of it.
        Percentage rate = Percentage.of("1.0101");
        CreditableLine drifted = withCredited(plain(LINE_E1, 1, "99.00", "0.00", rate, "1.00", "100.00"), "0.00", "0.99", "0.00");

        CreditNoteLine credited = only(note(invoice(drifted), request(LINE_E1, "99.99")));

        assertThat(credited.line().taxAmount()).isEqualTo(hnl("0.01"));
        assertThat(credited.line().unitPrice()).isEqualTo(hnl("99.98"));
    }

    @Test
    void theDiscountOfALineIsNeverMoreThanWhatEarlierNotesLeftOfIt() {
        CreditableLine drifted = withCredited(plain(LINE_E1, 1, "100.00", "10.00", null, "0.00", "90.00"), "0.00", "0.00", "9.99");

        CreditNoteLine credited = only(note(invoice(drifted), request(LINE_E1, "89.99")));

        assertThat(credited.line().discountAmount()).isEqualTo(hnl("0.01"));
        assertThat(credited.line().unitPrice()).isEqualTo(hnl("90.00"));
    }

    // --- Who and which invoice ---

    @Test
    void aVoidedInvoiceIsNeverCredited() {
        assertThatThrownBy(() -> note(invoice(FiscalDocumentStatus.VOIDED, INVOICE_ISSUER, lineA()), request(LINE_A, "10.00")))
                .isInstanceOf(CreditNoteInvoiceVoidedException.class);
    }

    @Test
    void anAlreadyCreditedInvoiceTakesAnotherNote() {
        CreditableLine halfCredited = withCredited(lineA(), "575.00", "75.00", "0.00");

        CreditNote note = note(invoice(FiscalDocumentStatus.CREDITED, INVOICE_ISSUER, halfCredited), request(LINE_A, "100.00"));

        assertThat(note.grandTotal()).isEqualTo(hnl("100.00"));
    }

    @Test
    void theOneWhoIssuedTheInvoiceNeverCreditsIt() {
        assertThatThrownBy(() -> CreditNote.issue(NOTE, allocation(), invoice(lineA()), ISSUER, RECEIVER,
                List.of(request(LINE_A, "10.00")), CreditNoteReason.AMOUNT_ERROR, null, INVOICE_ISSUER, ISSUED_AT))
                .isInstanceOf(CreditNoteSameActorException.class);
    }

    @Test
    void theNumberComesFromARangeOfCreditNotesAndNeverFromAnotherType() {
        for (FiscalDocumentType type : new FiscalDocumentType[] {FiscalDocumentType.INVOICE, FiscalDocumentType.DEBIT_NOTE,
                FiscalDocumentType.RECEIPT}) {
            CaiRangeAllocation wrong = range(type).allocate(CreditNoteFixtures.TODAY, ISSUED_AT);
            assertThatThrownBy(() -> CreditNote.issue(NOTE, wrong, invoice(lineA()), ISSUER, RECEIVER,
                    List.of(request(LINE_A, "10.00")), CreditNoteReason.AMOUNT_ERROR, null, NOTE_ISSUER, ISSUED_AT))
                    .as(type.code()).isInstanceOf(InvalidFiscalDocumentException.class);
        }
    }

    // --- What is asked ---

    @Test
    void aNoteAsksForAtLeastOneKnownLineAndNeverTheSameOneTwice() {
        assertThatThrownBy(() -> CreditNote.issue(NOTE, allocation(), invoice(lineA()), ISSUER, RECEIVER, List.of(),
                CreditNoteReason.AMOUNT_ERROR, null, NOTE_ISSUER, ISSUED_AT))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> note(invoice(lineA()), request(LINE_B, "10.00")))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> note(invoice(lineA()), request(LINE_A, "10.00"), request(LINE_A, "10.00")))
                .isInstanceOf(InvalidFiscalDocumentException.class);
    }

    @Test
    void theReasonOtherNeedsATextAndTheOthersMayCarryOne() {
        for (String missing : new String[] {null, "", "   "}) {
            assertThatThrownBy(() -> issueWith(CreditNoteReason.OTHER, missing))
                    .isInstanceOf(CreditNoteReasonRequiredException.class);
        }
        CreditNote other = issueWith(CreditNoteReason.OTHER, "  Duplicate enrollment fee  ");
        assertThat(other.reason()).isEqualTo(CreditNoteReason.OTHER);
        assertThat(other.reasonText()).isEqualTo("Duplicate enrollment fee");
        assertThat(issueWith(CreditNoteReason.CONCEPT_ERROR, " Wrong concept ").reasonText()).isEqualTo("Wrong concept");
        assertThat(issueWith(CreditNoteReason.CONCEPT_ERROR, "   ").reasonText()).isNull();
        assertThat(issueWith(CreditNoteReason.PAYMENT_REFUND, null).reasonText()).isNull();
        assertThat(issueWith(CreditNoteReason.OTHER, "x".repeat(500)).reasonText()).hasSize(500);
    }

    @Test
    void aReasonTextOfControlCharactersOrOfMoreThanFiveHundredCharactersIsRefused() {
        assertThatThrownBy(() -> issueWith(CreditNoteReason.OTHER, "x".repeat(501)))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> issueWith(CreditNoteReason.OTHER, "line\nbreak"))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> issueWith(CreditNoteReason.AMOUNT_ERROR, "tab\there"))
                .isInstanceOf(InvalidFiscalDocumentException.class);
    }

    private static CreditNote issueWith(CreditNoteReason reason, String text) {
        return CreditNote.issue(NOTE, allocation(), invoice(lineA()), ISSUER, RECEIVER, List.of(request(LINE_A, "10.00")),
                reason, text, NOTE_ISSUER, ISSUED_AT);
    }

    @Test
    void missingInputsAreProgrammingErrors() {
        CreditableInvoice invoice = invoice(lineA());
        List<CreditRequestLine> lines = List.of(request(LINE_A, "10.00"));
        assertThatThrownBy(() -> CreditNote.issue(null, allocation(), invoice, ISSUER, RECEIVER, lines,
                CreditNoteReason.AMOUNT_ERROR, null, NOTE_ISSUER, ISSUED_AT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> CreditNote.issue(NOTE, null, invoice, ISSUER, RECEIVER, lines, CreditNoteReason.AMOUNT_ERROR,
                null, NOTE_ISSUER, ISSUED_AT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> CreditNote.issue(NOTE, allocation(), null, ISSUER, RECEIVER, lines,
                CreditNoteReason.AMOUNT_ERROR, null, NOTE_ISSUER, ISSUED_AT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> CreditNote.issue(NOTE, allocation(), invoice, null, RECEIVER, lines,
                CreditNoteReason.AMOUNT_ERROR, null, NOTE_ISSUER, ISSUED_AT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> CreditNote.issue(NOTE, allocation(), invoice, ISSUER, null, lines,
                CreditNoteReason.AMOUNT_ERROR, null, NOTE_ISSUER, ISSUED_AT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> CreditNote.issue(NOTE, allocation(), invoice, ISSUER, RECEIVER, null,
                CreditNoteReason.AMOUNT_ERROR, null, NOTE_ISSUER, ISSUED_AT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> CreditNote.issue(NOTE, allocation(), invoice, ISSUER, RECEIVER, lines, null, null,
                NOTE_ISSUER, ISSUED_AT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> CreditNote.issue(NOTE, allocation(), invoice, ISSUER, RECEIVER, lines,
                CreditNoteReason.AMOUNT_ERROR, null, null, ISSUED_AT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> CreditNote.issue(NOTE, allocation(), invoice, ISSUER, RECEIVER, lines,
                CreditNoteReason.AMOUNT_ERROR, null, NOTE_ISSUER, null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void theLinesOfANoteCannotBeChangedFromOutside() {
        CreditNote note = note(invoice(lineA()), request(LINE_A, "10.00"));

        assertThatThrownBy(() -> note.lines().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    // --- Whether the note completes the invoice ---

    @Test
    void aNoteCompletesTheInvoiceOnlyWhenNothingIsLeftOfAnyLine() {
        assertThat(note(invoice(lineA(), lineB()), request(LINE_A, "1150.00"), request(LINE_B, "500.00")).completesInvoice())
                .isTrue();
        assertThat(note(invoice(lineA(), lineB()), request(LINE_A, "1150.00")).completesInvoice()).isFalse();
        assertThat(note(invoice(lineA(), lineB()), request(LINE_A, "1150.00"), request(LINE_B, "499.99")).completesInvoice())
                .isFalse();
        // A line that earlier notes credited whole needs no request.
        CreditableLine done = withCredited(lineA(), "1150.00", "150.00", "0.00");
        assertThat(note(invoice(done, lineB()), request(LINE_B, "500.00")).completesInvoice()).isTrue();
    }

    // --- The canonical content (INV-25) ---

    private static String f(String name, String value) {
        return name + "=" + (value == null ? "-" : value.length() + ":" + value) + "\n";
    }

    @Test
    void theCanonicalContentHasAFixedHeaderOrderAndLengthPrefixedValuesAndNamesTheOriginalAndTheReason() {
        CreditNote note = CreditNote.issue(NOTE, allocation(), invoice(lineA()), ISSUER, RECEIVER,
                List.of(request(LINE_A, "575.00")), CreditNoteReason.OTHER, "Duplicate", NOTE_ISSUER, ISSUED_AT);

        String expected = "confia-credit-note/v1\n" + f("documentType", "credit_note") + f("documentId", NOTE.toString())
                + f("caiRangeId", RANGE.toString()) + f("number", "001-002-03-00000001") + f("establishmentCode", "001")
                + f("emissionPointCode", "002") + f("typeCode", "03") + f("sequenceNumber", "1")
                + f("cai", "A1B2C3-D4E5F6") + f("authorizedFrom", "1") + f("authorizedTo", "1000")
                + f("issuanceDeadline", "2027-11-30") + f("issuedAt", "2026-12-02T15:00:00Z")
                + f("issuer.name", "Colegio Ejemplo") + f("issuer.rtn", "08011999123456") + f("issuer.address", "Col. Centro")
                + f("receiver.name", "Maria Perez") + f("receiver.rtn", "08011980123456")
                + f("paymentId", PAYMENT.toString()) + f("originalDocumentId", INVOICE.toString())
                + f("creditReason", "other") + f("creditReasonText", "Duplicate") + f("issuedBy", NOTE_ISSUER.toString())
                + f("currency", "HNL") + f("subtotal", "500.0000") + f("discountTotal", "0.0000") + f("taxTotal", "75.0000")
                + f("grandTotal", "575.0000") + f("lineCount", "1") + f("line.1.originalLineId", LINE_A.toString())
                + f("line.1.chargeId", CreditNoteFixtures.CHARGE_A.toString()) + f("line.1.description", "Tuition 2026-01")
                + f("line.1.quantity", "1") + f("line.1.unitPrice", "500.0000") + f("line.1.discountAmount", "0.0000")
                + f("line.1.taxRatePercent", "15.0000") + f("line.1.taxAmount", "75.0000") + f("line.1.lineTotal", "575.0000");
        assertThat(note.canonicalContent()).isEqualTo(expected);
    }

    @Test
    void aMissingReasonTextAndAnExemptRateAreWrittenAsADash() {
        String content = note(invoice(lineB()), request(LINE_B, "10.00")).canonicalContent();

        assertThat(content).contains("\ncreditReasonText=-\n").contains("\nline.1.taxRatePercent=-\n")
                .contains("\ncreditReason=12:amount_error\n");
    }

    @Test
    void theCanonicalContentIsDeterministicAndChangesWithTheReasonTheInvoiceAndTheLine() {
        String base = note(invoice(lineA()), request(LINE_A, "575.00")).canonicalContent();

        assertThat(note(invoice(lineA()), request(LINE_A, "575.00")).canonicalContent()).isEqualTo(base);
        assertThat(issueWith(CreditNoteReason.CONCEPT_ERROR, null).canonicalContent()).isNotEqualTo(
                issueWith(CreditNoteReason.AMOUNT_ERROR, null).canonicalContent());
        assertThat(issueWith(CreditNoteReason.OTHER, "a").canonicalContent())
                .isNotEqualTo(issueWith(CreditNoteReason.OTHER, "b").canonicalContent());
        CreditableInvoice another = new CreditableInvoice(UUID.randomUUID(), FiscalDocumentType.INVOICE,
                FiscalDocumentStatus.ISSUED, INVOICE_ISSUER, PAYMENT, List.of(lineA()));
        assertThat(note(another, request(LINE_A, "575.00")).canonicalContent()).isNotEqualTo(base);
        assertThat(note(invoice(lineA()), request(LINE_A, "575.01")).canonicalContent()).isNotEqualTo(base);
        CreditableLine otherLine = CreditableLine.untouched(UUID.randomUUID(), lineA().line());
        assertThat(note(invoice(otherLine), request(otherLine.lineId(), "575.00")).canonicalContent()).isNotEqualTo(base);
    }
}
