package com.confia.invoicing.domain;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.Money;
import com.confia.kernel.Percentage;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * What the tests of the credit note share: an invoice with a taxed line, an exempt one and one with a discount, a range of
 * credit notes and the people. Names, RTN, CAI and amounts are fictional. The fiscal values are PROVISIONAL (risk R02).
 */
final class CreditNoteFixtures {

    static final Instant T0 = Instant.parse("2026-12-01T15:00:00Z");
    static final Instant ISSUED_AT = Instant.parse("2026-12-02T15:00:00Z");
    static final LocalDate TODAY = LocalDate.of(2026, 12, 2);
    static final UUID NOTE = UUID.fromString("00000000-0000-0000-0000-00000000d101");
    static final UUID INVOICE = UUID.fromString("00000000-0000-0000-0000-00000000d001");
    static final UUID RANGE = UUID.fromString("00000000-0000-0000-0000-00000000a002");
    static final UUID PAYMENT = UUID.fromString("00000000-0000-0000-0000-00000000b001");
    static final UUID INVOICE_ISSUER = UUID.fromString("00000000-0000-0000-0000-00000000e001");
    static final UUID NOTE_ISSUER = UUID.fromString("00000000-0000-0000-0000-00000000e002");
    static final UUID REGISTRANT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    static final UUID APPROVER = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
    static final UUID LINE_A = UUID.fromString("00000000-0000-0000-0000-0000000a0001");
    static final UUID LINE_B = UUID.fromString("00000000-0000-0000-0000-0000000a0002");
    static final UUID LINE_C = UUID.fromString("00000000-0000-0000-0000-0000000a0003");
    static final UUID LINE_D = UUID.fromString("00000000-0000-0000-0000-0000000a0004");
    static final UUID CHARGE_A = UUID.fromString("00000000-0000-0000-0000-00000000c001");
    static final UUID CHARGE_B = UUID.fromString("00000000-0000-0000-0000-00000000c002");
    static final UUID CHARGE_C = UUID.fromString("00000000-0000-0000-0000-00000000c003");
    static final UUID CHARGE_D = UUID.fromString("00000000-0000-0000-0000-00000000c004");
    static final Percentage RATE = Percentage.of("15");
    static final DocumentIssuer ISSUER = new DocumentIssuer("Colegio Ejemplo", "08011999123456", "Col. Centro");
    static final DocumentReceiver RECEIVER = new DocumentReceiver("Maria Perez", "08011980123456");

    private CreditNoteFixtures() {
    }

    static Money hnl(String amount) {
        return Money.of(amount, CurrencyCode.HNL);
    }

    static Money usd(String amount) {
        return Money.of(amount, CurrencyCode.USD);
    }

    /** A line of an invoice: the price before discount and without tax, the discount, the tax and the total. */
    static FiscalDocumentLine line(UUID charge, int number, CurrencyCode currency, String base, String discount,
            Percentage rate, String tax, String total) {
        return new FiscalDocumentLine(charge, number, "Tuition 2026-0" + number, 1, Money.of(base, currency),
                Money.of(discount, currency), rate, Money.of(tax, currency), Money.of(total, currency));
    }

    /** 1,000.00 + 150.00 of tax = 1,150.00. */
    static CreditableLine lineA() {
        return CreditableLine.untouched(LINE_A, line(CHARGE_A, 1, CurrencyCode.HNL, "1000.00", "0.00", RATE, "150.00", "1150.00"));
    }

    /** An exempt line of 500.00. */
    static CreditableLine lineB() {
        return CreditableLine.untouched(LINE_B, line(CHARGE_B, 2, CurrencyCode.HNL, "500.00", "0.00", null, "0.00", "500.00"));
    }

    /** 1,000.00 less 100.00 of discount plus 135.00 of tax = 1,035.00. */
    static CreditableLine lineC() {
        return CreditableLine.untouched(LINE_C, line(CHARGE_C, 3, CurrencyCode.HNL, "1000.00", "100.00", RATE, "135.00", "1035.00"));
    }

    /** 99.90 + 0.10 of tax = 100.00: a tax that three partial notes do not share exactly. */
    static CreditableLine lineD() {
        return CreditableLine.untouched(LINE_D, line(CHARGE_D, 4, CurrencyCode.HNL, "99.90", "0.00", Percentage.of("0.1"), "0.10",
                "100.00"));
    }

    static CreditableInvoice invoice(CreditableLine... lines) {
        return invoice(FiscalDocumentStatus.ISSUED, INVOICE_ISSUER, lines);
    }

    static CreditableInvoice invoice(FiscalDocumentStatus status, UUID issuedBy, CreditableLine... lines) {
        return new CreditableInvoice(INVOICE, FiscalDocumentType.INVOICE, status, issuedBy, PAYMENT, List.of(lines));
    }

    static CaiRange range(FiscalDocumentType type) {
        return CaiRange.rehydrate(RANGE, "A1B2C3-D4E5F6", type, "001", "002", 1, 1000, 0, LocalDate.of(2026, 11, 30),
                LocalDate.of(2027, 11, 30), CaiRangeStatus.ACTIVE, REGISTRANT, APPROVER, T0, null, null, null, 1, T0, T0);
    }

    static CaiRangeAllocation allocation() {
        return range(FiscalDocumentType.CREDIT_NOTE).allocate(TODAY, ISSUED_AT);
    }

    static CreditRequestLine request(UUID line, String amount) {
        return new CreditRequestLine(line, hnl(amount));
    }

    static CreditNote note(CreditableInvoice invoice, CreditRequestLine... requested) {
        return CreditNote.issue(NOTE, allocation(), invoice, ISSUER, RECEIVER, List.of(requested), CreditNoteReason.AMOUNT_ERROR,
                null, NOTE_ISSUER, ISSUED_AT);
    }
}
