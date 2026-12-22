package com.confia.invoicing.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.CurrencyMismatchException;
import com.confia.kernel.Money;
import com.confia.kernel.Percentage;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * One invoice line per applied charge, with the tax and the discount of the charge prorated to the amount applied and
 * rounded once to two decimals HALF_UP (docs/cortes/invoicing-invoice-issuance.md, "Líneas"; PENDING VALIDATION WITH THE
 * ACCOUNTANT).
 */
class FiscalDocumentLineTest {

    private static final UUID CHARGE = UUID.fromString("00000000-0000-0000-0000-00000000c001");
    private static final Percentage RATE = Percentage.of("15");

    private static Money hnl(String amount) {
        return Money.of(amount, CurrencyCode.HNL);
    }

    private static Money usd(String amount) {
        return Money.of(amount, CurrencyCode.USD);
    }

    private static InvoiceSourceLine taxable(String applied, String total, String discount, String tax) {
        return new InvoiceSourceLine(CHARGE, "Tuition 2026-03", hnl(applied), hnl(total), hnl(discount), hnl(tax), RATE);
    }

    @Test
    void aFullyAppliedTaxableChargeKeepsItsTaxAndDiscountExactly() {
        FiscalDocumentLine line = FiscalDocumentLine.from(1, taxable("1150.00", "1150.00", "0.00", "150.00"));

        assertThat(line.lineNumber()).isEqualTo(1);
        assertThat(line.chargeId()).isEqualTo(CHARGE);
        assertThat(line.description()).isEqualTo("Tuition 2026-03");
        assertThat(line.quantity()).isEqualTo(1);
        assertThat(line.taxAmount()).isEqualTo(hnl("150.00"));
        assertThat(line.discountAmount()).isEqualTo(hnl("0.00"));
        assertThat(line.unitPrice()).isEqualTo(hnl("1000.00"));
        assertThat(line.lineTotal()).isEqualTo(hnl("1150.00"));
        assertThat(line.taxRatePercent()).isEqualTo(RATE);
    }

    @Test
    void aPartialPaymentProratesTheTaxAndTheDiscountToTheAmountApplied() {
        // Charge: base 1000, discount 100, tax 135 (15% of 900), total 1035. Half of it is paid.
        FiscalDocumentLine line = FiscalDocumentLine.from(2, taxable("517.50", "1035.00", "100.00", "135.00"));

        assertThat(line.taxAmount()).isEqualTo(hnl("67.50"));
        assertThat(line.discountAmount()).isEqualTo(hnl("50.00"));
        assertThat(line.unitPrice()).isEqualTo(hnl("500.00"));
        assertThat(line.lineTotal()).isEqualTo(hnl("517.50"));
    }

    @Test
    void theLineIdentityHoldsUnitPriceMinusDiscountPlusTaxIsTheLineTotal() {
        FiscalDocumentLine line = FiscalDocumentLine.from(1, taxable("333.33", "1035.00", "100.00", "135.00"));

        assertThat(line.unitPrice().subtract(line.discountAmount()).add(line.taxAmount())).isEqualTo(line.lineTotal());
        assertThat(line.lineTotal()).isEqualTo(hnl("333.33"));
    }

    @Test
    void aShareOfExactlyHalfACentRoundsUpAndOneBelowItRoundsDown() {
        // tax 0.01 x 0.50 / 1.00 = 0.005 -> 0.01 ; x 0.49 / 1.00 = 0.0049 -> 0.00
        assertThat(FiscalDocumentLine.from(1, taxable("0.50", "1.00", "0.00", "0.01")).taxAmount())
                .isEqualTo(hnl("0.01"));
        assertThat(FiscalDocumentLine.from(1, taxable("0.49", "1.00", "0.00", "0.01")).taxAmount())
                .isEqualTo(hnl("0.00"));
        assertThat(FiscalDocumentLine.from(1, taxable("0.51", "1.00", "0.00", "0.01")).taxAmount())
                .isEqualTo(hnl("0.01"));
    }

    @Test
    void theShareIsRoundedOnceFromTheExactQuotientNotInTwoSteps() {
        // 0.03 x 0.1665 / 1.00 is not reachable with minor units, so use thirds: tax 0.10 x 1.00 / 3.00 = 0.03333 -> 0.03
        // and tax 0.05 x 1.00 / 3.00 = 0.016666 -> 0.02.
        assertThat(FiscalDocumentLine.from(1, taxable("1.00", "3.00", "0.00", "0.10")).taxAmount())
                .isEqualTo(hnl("0.03"));
        assertThat(FiscalDocumentLine.from(1, taxable("1.00", "3.00", "0.00", "0.05")).taxAmount())
                .isEqualTo(hnl("0.02"));
        // A double rounding (first to four decimals, then to two) would turn the exact share 0.004995 into 0.01; one
        // rounding of the exact quotient gives 0.00. 0.37 x 0.27 / 20.00 = 0.004995.
        assertThat(FiscalDocumentLine.from(1, taxable("0.27", "20.00", "0.00", "0.37")).taxAmount())
                .isEqualTo(hnl("0.00"));
    }

    @Test
    void aTaxableChargeWithNoTaxHasAZeroTaxLineAndAnExemptChargeHasNoRate() {
        FiscalDocumentLine zero = FiscalDocumentLine.from(1, taxable("100.00", "100.00", "0.00", "0.00"));
        assertThat(zero.taxAmount()).isEqualTo(hnl("0.00"));
        assertThat(zero.taxRatePercent()).isEqualTo(RATE);

        FiscalDocumentLine exempt = FiscalDocumentLine.from(1,
                new InvoiceSourceLine(CHARGE, "Enrollment", hnl("200.00"), hnl("200.00"), hnl("20.00"), hnl("0.00"), null));
        assertThat(exempt.taxRatePercent()).isNull();
        assertThat(exempt.taxAmount()).isEqualTo(hnl("0.00"));
        assertThat(exempt.discountAmount()).isEqualTo(hnl("20.00"));
        assertThat(exempt.unitPrice()).isEqualTo(hnl("220.00"));
        assertThat(exempt.lineTotal()).isEqualTo(hnl("200.00"));
    }

    @Test
    void anExemptChargeThatCarriesTaxIsRefused() {
        assertThatThrownBy(() -> new InvoiceSourceLine(CHARGE, "Enrollment", hnl("200.00"), hnl("200.00"), hnl("0.00"),
                hnl("1.00"), null)).isInstanceOf(InvalidFiscalDocumentException.class);
    }

    @Test
    void aZeroRateIsNotATaxableRate() {
        assertThatThrownBy(() -> new InvoiceSourceLine(CHARGE, "Tuition", hnl("1.00"), hnl("1.00"), hnl("0.00"),
                hnl("0.00"), Percentage.of("0"))).isInstanceOf(InvalidFiscalDocumentException.class);
    }

    @Test
    void aUsdChargeProratesInUsdAndTheLineKeepsThatCurrency() {
        InvoiceSourceLine source = new InvoiceSourceLine(CHARGE, "Tuition", usd("50.00"), usd("115.00"), usd("0.00"),
                usd("15.00"), RATE);

        FiscalDocumentLine line = FiscalDocumentLine.from(1, source);

        assertThat(line.taxAmount()).isEqualTo(usd("6.52"));
        assertThat(line.lineTotal().currency()).isEqualTo(CurrencyCode.USD);
        assertThat(line.unitPrice()).isEqualTo(usd("43.48"));
    }

    @Test
    void amountsOfDifferentCurrenciesAreRefused() {
        assertThatThrownBy(() -> new InvoiceSourceLine(CHARGE, "Tuition", hnl("10.00"), usd("10.00"), usd("0.00"),
                usd("0.00"), null)).isInstanceOf(CurrencyMismatchException.class);
        assertThatThrownBy(() -> new InvoiceSourceLine(CHARGE, "Tuition", hnl("10.00"), hnl("10.00"), usd("0.00"),
                hnl("0.00"), null)).isInstanceOf(CurrencyMismatchException.class);
        assertThatThrownBy(() -> new InvoiceSourceLine(CHARGE, "Tuition", hnl("10.00"), hnl("10.00"), hnl("0.00"),
                usd("0.00"), null)).isInstanceOf(CurrencyMismatchException.class);
    }

    @Test
    void anAmountAppliedOfZeroNegativeOrAboveTheChargeTotalIsRefused() {
        for (String applied : new String[] {"0.00", "-1.00", "100.01"}) {
            assertThatThrownBy(() -> taxable(applied, "100.00", "0.00", "0.00")).as(applied)
                    .isInstanceOf(InvalidFiscalDocumentException.class);
        }
        assertThat(taxable("100.00", "100.00", "0.00", "0.00").applied()).isEqualTo(hnl("100.00"));
        assertThat(taxable("0.01", "100.00", "0.00", "0.00").applied()).isEqualTo(hnl("0.01"));
    }

    @Test
    void anAmountThatIsNotAMultipleOfTheMinorUnitIsRefused() {
        assertThatThrownBy(() -> taxable("0.4995", "1.00", "0.00", "0.00"))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> taxable("0.50", "1.0050", "0.00", "0.00"))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> taxable("0.50", "1.00", "0.0010", "0.00"))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> taxable("0.50", "1.00", "0.00", "0.0010"))
                .isInstanceOf(InvalidFiscalDocumentException.class);
    }

    @Test
    void aNegativeDiscountOrTaxOrAZeroTotalIsRefused() {
        assertThatThrownBy(() -> taxable("1.00", "1.00", "-0.01", "0.00"))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> taxable("1.00", "1.00", "0.00", "-0.01"))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> taxable("1.00", "0.00", "0.00", "0.00"))
                .isInstanceOf(InvalidFiscalDocumentException.class);
    }

    @Test
    void aChargeWhoseProratedPriceWouldNotBePositiveIsRefused() {
        // Tax and discount that leave nothing as the base: unit price = applied - tax + discount must stay above zero.
        assertThatThrownBy(() -> FiscalDocumentLine.from(1, taxable("1.00", "1.00", "0.00", "1.00")))
                .isInstanceOf(InvalidFiscalDocumentException.class);
    }

    @Test
    void theDescriptionMustBeNonBlankShortAndFreeOfControlCharacters() {
        assertThatThrownBy(() -> new InvoiceSourceLine(CHARGE, " ", hnl("1.00"), hnl("1.00"), hnl("0.00"), hnl("0.00"),
                null)).isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new InvoiceSourceLine(CHARGE, null, hnl("1.00"), hnl("1.00"), hnl("0.00"), hnl("0.00"),
                null)).isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new InvoiceSourceLine(CHARGE, "a\nb", hnl("1.00"), hnl("1.00"), hnl("0.00"),
                hnl("0.00"), null)).isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new InvoiceSourceLine(CHARGE, "x".repeat(301), hnl("1.00"), hnl("1.00"), hnl("0.00"),
                hnl("0.00"), null)).isInstanceOf(InvalidFiscalDocumentException.class);
        assertThat(new InvoiceSourceLine(CHARGE, "x".repeat(300), hnl("1.00"), hnl("1.00"), hnl("0.00"), hnl("0.00"),
                null).description()).hasSize(300);
        assertThat(new InvoiceSourceLine(CHARGE, "  Tuition  ", hnl("1.00"), hnl("1.00"), hnl("0.00"), hnl("0.00"),
                null).description()).isEqualTo("Tuition");
    }

    @Test
    void aMissingChargeOrAmountIsAProgrammingErrorAndALineNumberBelowOneIsRefused() {
        assertThatThrownBy(() -> new InvoiceSourceLine(null, "Tuition", hnl("1.00"), hnl("1.00"), hnl("0.00"),
                hnl("0.00"), null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new InvoiceSourceLine(CHARGE, "Tuition", null, hnl("1.00"), hnl("0.00"), hnl("0.00"),
                null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> FiscalDocumentLine.from(0, taxable("1.00", "1.00", "0.00", "0.00")))
                .isInstanceOf(InvalidFiscalDocumentException.class);
    }

    @Test
    void theRecordItselfKeepsTheIdentityOfTheLine() {
        Money price = hnl("100.00");
        Money none = hnl("0.00");
        Money tax = hnl("15.00");
        assertThat(new FiscalDocumentLine(CHARGE, 1, "Tuition", 2, price, none, RATE, tax, hnl("215.00")).quantity())
                .isEqualTo(2);
        assertThatThrownBy(() -> new FiscalDocumentLine(CHARGE, 1, "Tuition", 1, price, none, RATE, tax, hnl("116.00")))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new FiscalDocumentLine(CHARGE, 1, "Tuition", 0, price, none, RATE, tax, hnl("15.00")))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new FiscalDocumentLine(CHARGE, 0, "Tuition", 1, price, none, RATE, tax, hnl("115.00")))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new FiscalDocumentLine(CHARGE, 1, "Tuition", 1, none, none, RATE, tax, hnl("15.00")))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        // An exempt line carries no tax; discount and tax are never negative.
        assertThatThrownBy(() -> new FiscalDocumentLine(CHARGE, 1, "Tuition", 1, price, none, null, tax, hnl("115.00")))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThat(new FiscalDocumentLine(CHARGE, 1, "Tuition", 1, price, none, null, none, hnl("100.00")).taxAmount())
                .isEqualTo(none);
        assertThatThrownBy(() -> new FiscalDocumentLine(CHARGE, 1, "Tuition", 1, price, hnl("-1.00"), RATE, hnl("16.00"),
                hnl("115.00"))).isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new FiscalDocumentLine(CHARGE, 1, "Tuition", 1, price, hnl("15.00"), RATE,
                hnl("-15.00"), hnl("70.00"))).isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new FiscalDocumentLine(null, 1, "Tuition", 1, price, none, RATE, tax, hnl("115.00")))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new FiscalDocumentLine(CHARGE, 1, null, 1, price, none, RATE, tax, hnl("115.00")))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new FiscalDocumentLine(CHARGE, 1, "Tuition", 1, null, none, RATE, tax, hnl("115.00")))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new FiscalDocumentLine(CHARGE, 1, "Tuition", 1, price, null, RATE, tax, hnl("115.00")))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new FiscalDocumentLine(CHARGE, 1, "Tuition", 1, price, none, RATE, null, hnl("115.00")))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new FiscalDocumentLine(CHARGE, 1, "Tuition", 1, price, none, RATE, tax, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> FiscalDocumentLine.from(1, null)).isInstanceOf(NullPointerException.class);
    }
}
