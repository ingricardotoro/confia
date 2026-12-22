package com.confia.invoicing.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.CurrencyMismatchException;
import com.confia.kernel.Money;
import com.confia.kernel.Percentage;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The invoice of a confirmed payment: content, exact totals (INV-30), the number taken from the range and the deterministic canonical content that is hashed outside the domain (INV-25). Fiscal values are PROVISIONAL, pending the accountant (risk R02).
 */
class FiscalDocumentTest {

    private static final Instant T0 = Instant.parse("2026-12-01T15:00:00Z");
    private static final Instant ISSUED_AT = Instant.parse("2026-12-02T15:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 2);
    private static final UUID DOCUMENT = UUID.fromString("00000000-0000-0000-0000-00000000d001");
    private static final UUID RANGE = UUID.fromString("00000000-0000-0000-0000-00000000a001");
    private static final UUID PAYMENT = UUID.fromString("00000000-0000-0000-0000-00000000b001");
    private static final UUID ISSUER_USER = UUID.fromString("00000000-0000-0000-0000-00000000e001");
    private static final UUID REGISTRANT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID APPROVER = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
    private static final UUID CHARGE_1 = UUID.fromString("00000000-0000-0000-0000-00000000c001");
    private static final UUID CHARGE_2 = UUID.fromString("00000000-0000-0000-0000-00000000c002");
    private static final UUID CHARGE_3 = UUID.fromString("00000000-0000-0000-0000-00000000c003");
    private static final Percentage RATE = Percentage.of("15");
    private static final DocumentIssuer ISSUER = new DocumentIssuer("Colegio Ejemplo", "08011999123456", "Col. Centro");
    private static final DocumentReceiver RECEIVER = new DocumentReceiver("Maria Perez", "08011980123456");

    private static Money hnl(String amount) {
        return Money.of(amount, CurrencyCode.HNL);
    }

    private static CaiRange range(String type) {
        return CaiRange.rehydrate(RANGE, "A1B2C3-D4E5F6", FiscalDocumentType.parse(type), "001", "002", 1, 1000, 0,
                LocalDate.of(2026, 11, 30), LocalDate.of(2027, 11, 30), CaiRangeStatus.ACTIVE, REGISTRANT, APPROVER, T0,
                null, null, null, 1, T0, T0);
    }

    private static CaiRangeAllocation allocation() {
        return range("invoice").allocate(TODAY, ISSUED_AT);
    }

    private static InvoiceSourceLine source(UUID charge, String applied, String total, String discount, String tax) {
        return new InvoiceSourceLine(charge, "Tuition 2026-03", hnl(applied), hnl(total), hnl(discount), hnl(tax), RATE);
    }

    private static FiscalDocument issue(CaiRangeAllocation allocation, DocumentReceiver receiver, UUID payment,
            List<InvoiceSourceLine> lines, Instant issuedAt) {
        return FiscalDocument.issue(DOCUMENT, allocation, ISSUER, receiver, payment, lines, ISSUER_USER, issuedAt);
    }

    private static FiscalDocument oneLine() {
        return issue(allocation(), RECEIVER, PAYMENT, List.of(source(CHARGE_1, "1150.00", "1150.00", "0.00", "150.00")),
                ISSUED_AT);
    }

    // --- Content ---

    @Test
    void anInvoiceCopiesTheNumberAndWhatTheRangeAuthorized() {
        FiscalDocument invoice = oneLine();

        assertThat(invoice.id()).isEqualTo(DOCUMENT);
        assertThat(invoice.documentType()).isEqualTo(FiscalDocumentType.INVOICE);
        assertThat(invoice.status()).isEqualTo(FiscalDocumentStatus.ISSUED);
        assertThat(invoice.caiRangeId()).isEqualTo(RANGE);
        assertThat(invoice.number().format()).isEqualTo("001-002-01-00000001");
        assertThat(invoice.number().sequenceNumber()).isEqualTo(1);
        assertThat(invoice.cai()).isEqualTo("A1B2C3-D4E5F6");
        assertThat(invoice.authorizedFrom()).isEqualTo(1);
        assertThat(invoice.authorizedTo()).isEqualTo(1000);
        assertThat(invoice.issuanceDeadline()).isEqualTo(LocalDate.of(2027, 11, 30));
        assertThat(invoice.issuedAt()).isEqualTo(ISSUED_AT);
        assertThat(invoice.issuer()).isEqualTo(ISSUER);
        assertThat(invoice.receiver()).isEqualTo(RECEIVER);
        assertThat(invoice.paymentId()).isEqualTo(PAYMENT);
        assertThat(invoice.issuedBy()).isEqualTo(ISSUER_USER);
    }

    @Test
    void theNumberIsTheOneTheAllocationTookNotTheOneBefore() {
        CaiRange used = CaiRange.rehydrate(RANGE, "A1B2C3-D4E5F6", FiscalDocumentType.INVOICE, "001", "002", 1, 1000, 41,
                LocalDate.of(2026, 11, 30), LocalDate.of(2027, 11, 30), CaiRangeStatus.ACTIVE, REGISTRANT, APPROVER, T0,
                null, null, null, 1, T0, T0);

        FiscalDocument invoice = issue(used.allocate(TODAY, ISSUED_AT), RECEIVER, PAYMENT,
                List.of(source(CHARGE_1, "10.00", "10.00", "0.00", "0.00")), ISSUED_AT);

        assertThat(invoice.number().sequenceNumber()).isEqualTo(42);
        assertThat(invoice.number().format()).isEqualTo("001-002-01-00000042");
    }

    @Test
    void theIssuanceInstantIsTruncatedToMicrosecondsLikeTheDatabaseKeepsIt() {
        FiscalDocument invoice = issue(allocation(), RECEIVER, PAYMENT,
                List.of(source(CHARGE_1, "10.00", "10.00", "0.00", "0.00")), Instant.parse("2026-12-02T15:00:00.123456789Z"));

        assertThat(invoice.issuedAt()).isEqualTo(Instant.parse("2026-12-02T15:00:00.123456Z"));
    }

    @Test
    void theReceiverMayHaveNoRtn() {
        FiscalDocument invoice = issue(allocation(), new DocumentReceiver("Maria Perez", null), PAYMENT,
                List.of(source(CHARGE_1, "10.00", "10.00", "0.00", "0.00")), ISSUED_AT);

        assertThat(invoice.receiver().rtn()).isNull();
    }

    // --- Totals (INV-30) ---

    @Test
    void theTotalsAreTheExactSumsOfTheLinesAndTheGrandTotalIsWhatWasPaid() {
        FiscalDocument invoice = issue(allocation(), RECEIVER, PAYMENT,
                List.of(source(CHARGE_1, "1150.00", "1150.00", "0.00", "150.00"),
                        source(CHARGE_2, "517.50", "1035.00", "100.00", "135.00")),
                ISSUED_AT);

        assertThat(invoice.lines()).hasSize(2);
        assertThat(invoice.lines().get(0).lineNumber()).isEqualTo(1);
        assertThat(invoice.lines().get(1).lineNumber()).isEqualTo(2);
        assertThat(invoice.subtotal()).isEqualTo(hnl("1500.00"));
        assertThat(invoice.discountTotal()).isEqualTo(hnl("50.00"));
        assertThat(invoice.taxTotal()).isEqualTo(hnl("217.50"));
        assertThat(invoice.grandTotal()).isEqualTo(hnl("1667.50"));
        assertThat(invoice.subtotal().subtract(invoice.discountTotal()).add(invoice.taxTotal()))
                .isEqualTo(invoice.grandTotal());
    }

    @Test
    void roundedLineTaxesStillSumExactlyToTheTaxTotal() {
        // Three charges, each paid one half: every line tax is 0.005 rounded up to 0.01, so the sum is 0.03 and not the
        // 0.015 of the unrounded shares. The document always reports the sum of the lines it shows.
        List<InvoiceSourceLine> lines = List.of(source(CHARGE_1, "0.50", "1.00", "0.00", "0.01"),
                source(CHARGE_2, "0.50", "1.00", "0.00", "0.01"), source(CHARGE_3, "0.50", "1.00", "0.00", "0.01"));

        FiscalDocument invoice = issue(allocation(), RECEIVER, PAYMENT, lines, ISSUED_AT);

        assertThat(invoice.taxTotal()).isEqualTo(hnl("0.03"));
        assertThat(invoice.grandTotal()).isEqualTo(hnl("1.50"));
        assertThat(invoice.subtotal()).isEqualTo(hnl("1.47"));
        Money sumOfLines = Money.zero(CurrencyCode.HNL);
        for (FiscalDocumentLine line : invoice.lines()) {
            sumOfLines = sumOfLines.add(line.taxAmount());
        }
        assertThat(sumOfLines).isEqualTo(invoice.taxTotal());
    }

    @Test
    void aLineThatRoundsItsTaxToZeroStillBalances() {
        FiscalDocument invoice = issue(allocation(), RECEIVER, PAYMENT,
                List.of(source(CHARGE_1, "0.49", "1.00", "0.00", "0.01")), ISSUED_AT);

        assertThat(invoice.taxTotal()).isEqualTo(hnl("0.00"));
        assertThat(invoice.subtotal()).isEqualTo(hnl("0.49"));
        assertThat(invoice.grandTotal()).isEqualTo(hnl("0.49"));
    }

    @Test
    void aUsdInvoiceKeepsItsCurrencyThroughoutAndNeverMixesWithLempiras() {
        Money usd = Money.of("10.00", CurrencyCode.USD);
        InvoiceSourceLine dollars = new InvoiceSourceLine(CHARGE_1, "Fee", usd, usd, Money.zero(CurrencyCode.USD),
                Money.zero(CurrencyCode.USD), null);

        FiscalDocument invoice = issue(allocation(), RECEIVER, PAYMENT, List.of(dollars), ISSUED_AT);
        assertThat(invoice.grandTotal()).isEqualTo(usd);
        assertThat(invoice.currency()).isEqualTo(CurrencyCode.USD);

        assertThatThrownBy(() -> issue(allocation(), RECEIVER, PAYMENT,
                List.of(dollars, source(CHARGE_2, "10.00", "10.00", "0.00", "0.00")), ISSUED_AT))
                .isInstanceOf(CurrencyMismatchException.class);
    }

    @Test
    void anExemptLineTogetherWithATaxableOneIsSupported() {
        InvoiceSourceLine exempt = new InvoiceSourceLine(CHARGE_2, "Enrollment", hnl("200.00"), hnl("200.00"),
                hnl("0.00"), hnl("0.00"), null);

        FiscalDocument invoice = issue(allocation(), RECEIVER, PAYMENT,
                List.of(source(CHARGE_1, "1150.00", "1150.00", "0.00", "150.00"), exempt), ISSUED_AT);

        assertThat(invoice.taxTotal()).isEqualTo(hnl("150.00"));
        assertThat(invoice.grandTotal()).isEqualTo(hnl("1350.00"));
        assertThat(invoice.lines().get(1).taxRatePercent()).isNull();
    }

    // --- What is refused ---

    @Test
    void anInvoiceNeedsAtLeastOneLineAndNeverTwoLinesForTheSameCharge() {
        assertThatThrownBy(() -> issue(allocation(), RECEIVER, PAYMENT, List.of(), ISSUED_AT))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> issue(allocation(), RECEIVER, PAYMENT,
                List.of(source(CHARGE_1, "1.00", "1.00", "0.00", "0.00"), source(CHARGE_1, "1.00", "1.00", "0.00", "0.00")),
                ISSUED_AT)).isInstanceOf(InvalidFiscalDocumentException.class);
    }

    @Test
    void onlyARangeOfInvoicesIssuesAnInvoice() {
        CaiRangeAllocation note = range("credit_note").allocate(TODAY, ISSUED_AT);

        assertThatThrownBy(() -> issue(note, RECEIVER, PAYMENT, List.of(source(CHARGE_1, "1.00", "1.00", "0.00", "0.00")),
                ISSUED_AT)).isInstanceOf(InvalidFiscalDocumentException.class);
    }

    @Test
    void aMalformedIssuerOrReceiverIsRefused() {
        assertThatThrownBy(() -> new DocumentIssuer(" ", "08011999123456", "Col. Centro"))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new DocumentIssuer("Colegio", "08-01", "Col. Centro"))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new DocumentIssuer("Colegio", "", "Col. Centro"))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new DocumentIssuer("Colegio", "08011999123456", " "))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new DocumentIssuer("x".repeat(201), "08011999123456", "Col. Centro"))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new DocumentIssuer("Colegio", "1".repeat(21), "Col. Centro"))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new DocumentIssuer("Colegio", "08011999123456", "x".repeat(501)))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new DocumentReceiver("", null)).isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new DocumentReceiver("Maria\u0007", null))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new DocumentReceiver("Maria", "0801-1980"))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new DocumentReceiver("Maria", " "))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThat(new DocumentIssuer("N".repeat(200), "1".repeat(20), "x".repeat(500)).rtn()).hasSize(20);
        assertThat(new DocumentReceiver(" Maria ", null).name()).isEqualTo("Maria");
    }

    @Test
    void missingInputsAreProgrammingErrors() {
        List<InvoiceSourceLine> lines = List.of(source(CHARGE_1, "1.00", "1.00", "0.00", "0.00"));
        assertThatThrownBy(() -> FiscalDocument.issue(null, allocation(), ISSUER, RECEIVER, PAYMENT, lines, ISSUER_USER,
                ISSUED_AT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> FiscalDocument.issue(DOCUMENT, null, ISSUER, RECEIVER, PAYMENT, lines, ISSUER_USER,
                ISSUED_AT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> FiscalDocument.issue(DOCUMENT, allocation(), null, RECEIVER, PAYMENT, lines, ISSUER_USER,
                ISSUED_AT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> FiscalDocument.issue(DOCUMENT, allocation(), ISSUER, null, PAYMENT, lines, ISSUER_USER,
                ISSUED_AT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> FiscalDocument.issue(DOCUMENT, allocation(), ISSUER, RECEIVER, null, lines, ISSUER_USER,
                ISSUED_AT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> FiscalDocument.issue(DOCUMENT, allocation(), ISSUER, RECEIVER, PAYMENT, null,
                ISSUER_USER, ISSUED_AT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> FiscalDocument.issue(DOCUMENT, allocation(), ISSUER, RECEIVER, PAYMENT, lines, null,
                ISSUED_AT)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> FiscalDocument.issue(DOCUMENT, allocation(), ISSUER, RECEIVER, PAYMENT, lines,
                ISSUER_USER, null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void theLinesOfADocumentCannotBeChangedFromOutside() {
        FiscalDocument invoice = oneLine();

        assertThatThrownBy(() -> invoice.lines().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    // --- Hash ---

    private static String f(String name, String value) {
        return name + "=" + (value == null ? "-" : value.length() + ":" + value) + "\n";
    }

    @Test
    void theCanonicalContentHasAFixedHeaderOrderAndLengthPrefixedValues() {
        FiscalDocument invoice = oneLine();

        String expected = "confia-fiscal-document/v1\n" + f("documentType", "invoice") + f("documentId", DOCUMENT.toString())
                + f("caiRangeId", RANGE.toString()) + f("number", "001-002-01-00000001")
                + f("establishmentCode", "001") + f("emissionPointCode", "002") + f("typeCode", "01")
                + f("sequenceNumber", "1") + f("cai", "A1B2C3-D4E5F6") + f("authorizedFrom", "1")
                + f("authorizedTo", "1000") + f("issuanceDeadline", "2027-11-30") + f("issuedAt", "2026-12-02T15:00:00Z")
                + f("issuer.name", "Colegio Ejemplo") + f("issuer.rtn", "08011999123456") + f("issuer.address", "Col. Centro")
                + f("receiver.name", "Maria Perez") + f("receiver.rtn", "08011980123456")
                + f("paymentId", PAYMENT.toString()) + f("issuedBy", ISSUER_USER.toString()) + f("currency", "HNL")
                + f("subtotal", "1000.0000") + f("discountTotal", "0.0000") + f("taxTotal", "150.0000")
                + f("grandTotal", "1150.0000") + f("lineCount", "1") + f("line.1.chargeId", CHARGE_1.toString())
                + f("line.1.description", "Tuition 2026-03") + f("line.1.quantity", "1")
                + f("line.1.unitPrice", "1000.0000") + f("line.1.discountAmount", "0.0000")
                + f("line.1.taxRatePercent", "15.0000") + f("line.1.taxAmount", "150.0000")
                + f("line.1.lineTotal", "1150.0000");
        assertThat(invoice.canonicalContent()).isEqualTo(expected);
        // The length prefix is in characters of the text that follows.
        assertThat(invoice.canonicalContent()).contains("\nissuer.name=15:Colegio Ejemplo\n").contains("\ncai=13:A1B2C3-D4E5F6\n");
    }

    @Test
    void anAbsentRtnAndAnExemptRateSerializeAsADash() {
        InvoiceSourceLine exempt = new InvoiceSourceLine(CHARGE_1, "Enrollment", hnl("200.00"), hnl("200.00"),
                hnl("0.00"), hnl("0.00"), null);

        String content = issue(allocation(), new DocumentReceiver("Maria Perez", null), PAYMENT, List.of(exempt),
                ISSUED_AT).canonicalContent();

        assertThat(content).contains("\nreceiver.rtn=-\n").contains("\nline.1.taxRatePercent=-\n");
    }

    @Test
    void aValueThatLooksLikeAnotherFieldCannotForgeOneBecauseOfTheLengthPrefix() {
        InvoiceSourceLine tricky = new InvoiceSourceLine(CHARGE_1, "a=b\\c\u00f1", hnl("1.00"), hnl("1.00"),
                hnl("0.00"), hnl("0.00"), null);
        String content = issue(allocation(), RECEIVER, PAYMENT, List.of(tricky), ISSUED_AT).canonicalContent();

        assertThat(content).contains("\nline.1.description=6:a=b\\c\u00f1\n");
        // Two different descriptions never share a serialization, even if one is the other plus a forged field.
        InvoiceSourceLine plain = new InvoiceSourceLine(CHARGE_1, "x", hnl("1.00"), hnl("1.00"), hnl("0.00"),
                hnl("0.00"), null);
        InvoiceSourceLine forged = new InvoiceSourceLine(CHARGE_1, "x\u2028line.1.quantity=1:9", hnl("1.00"),
                hnl("1.00"), hnl("0.00"), hnl("0.00"), null);
        assertThat(issue(allocation(), RECEIVER, PAYMENT, List.of(plain), ISSUED_AT).canonicalContent())
                .isNotEqualTo(issue(allocation(), RECEIVER, PAYMENT, List.of(forged), ISSUED_AT).canonicalContent());
    }

    @Test
    void anIssuerWithoutRtnIsRefusedAndTheStatusHasItsDatabaseCode() {
        assertThatThrownBy(() -> new DocumentIssuer("Colegio", null, "Col. Centro"))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThat(FiscalDocumentStatus.ISSUED.code()).isEqualTo("issued");
        assertThat(FiscalDocumentStatus.VOIDED.code()).isEqualTo("voided");
        assertThat(FiscalDocumentStatus.CREDITED.code()).isEqualTo("credited");
        assertThat(oneLine().status()).isEqualTo(FiscalDocumentStatus.ISSUED);
    }

    @Test
    void theSameContentAlwaysGivesTheSameHash() {
        assertThat(oneLine().canonicalContent()).isEqualTo(oneLine().canonicalContent());
    }

    @Test
    void anyChangeOfTheContentChangesTheHash() {
        String base = oneLine().canonicalContent();
        List<InvoiceSourceLine> line = List.of(source(CHARGE_1, "1150.00", "1150.00", "0.00", "150.00"));

        assertThat(issue(allocation(), new DocumentReceiver("Maria Perez", null), PAYMENT, line, ISSUED_AT).canonicalContent())
                .isNotEqualTo(base);
        assertThat(issue(allocation(), new DocumentReceiver("Maria Perez", "08011980123457"), PAYMENT, line, ISSUED_AT)
                .canonicalContent()).isNotEqualTo(base);
        assertThat(issue(allocation(), new DocumentReceiver("Maria Perea", "08011980123456"), PAYMENT, line, ISSUED_AT)
                .canonicalContent()).isNotEqualTo(base);
        assertThat(issue(allocation(), RECEIVER, UUID.randomUUID(), line, ISSUED_AT).canonicalContent()).isNotEqualTo(base);
        assertThat(issue(allocation(), RECEIVER, PAYMENT, line, ISSUED_AT.plusNanos(1000)).canonicalContent())
                .isNotEqualTo(base);
        assertThat(issue(allocation(), RECEIVER, PAYMENT,
                List.of(source(CHARGE_1, "1150.01", "1150.01", "0.00", "150.00")), ISSUED_AT).canonicalContent())
                .isNotEqualTo(base);
        assertThat(issue(allocation(), RECEIVER, PAYMENT,
                List.of(source(CHARGE_2, "1150.00", "1150.00", "0.00", "150.00")), ISSUED_AT).canonicalContent())
                .isNotEqualTo(base);
        assertThat(issue(allocation().range().allocate(TODAY, ISSUED_AT), RECEIVER, PAYMENT, line, ISSUED_AT)
                .canonicalContent()).isNotEqualTo(base);
        assertThat(FiscalDocument.issue(DOCUMENT, allocation(), new DocumentIssuer("Colegio Ejemplo", "08011999123456",
                "Col. Norte"), RECEIVER, PAYMENT, line, ISSUER_USER, ISSUED_AT).canonicalContent()).isNotEqualTo(base);
        assertThat(FiscalDocument.issue(DOCUMENT, allocation(), ISSUER, RECEIVER, PAYMENT, line, REGISTRANT, ISSUED_AT)
                .canonicalContent()).isNotEqualTo(base);
    }
}
