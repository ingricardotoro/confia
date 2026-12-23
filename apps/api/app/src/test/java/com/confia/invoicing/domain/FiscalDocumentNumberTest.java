package com.confia.invoicing.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** The number of a fiscal document, EEE-PPP-TT-CCCCCCCC (docs/04, section 2; lengths and the type code are PROVISIONAL). */
class FiscalDocumentNumberTest {

    @Test
    void formatsTheFourSegmentsWithTheInvoiceTypeCodeAndEightDigitsOfCorrelative() {
        FiscalDocumentNumber number = FiscalDocumentNumber.of(FiscalDocumentType.INVOICE, "001", "002", 1);

        assertThat(number.establishmentCode()).isEqualTo("001");
        assertThat(number.emissionPointCode()).isEqualTo("002");
        assertThat(number.typeCode()).isEqualTo("01");
        assertThat(number.sequenceNumber()).isEqualTo(1);
        assertThat(number.format()).isEqualTo("001-002-01-00000001");
    }

    @Test
    void padsShortCodesWithZerosAndNeverTruncatesALongerOneNorALargeCorrelative() {
        assertThat(FiscalDocumentNumber.of(FiscalDocumentType.INVOICE, "1", "22", 99_999_999L).format())
                .isEqualTo("001-022-01-99999999");
        assertThat(FiscalDocumentNumber.of(FiscalDocumentType.INVOICE, "ABCD", "1234567890", 100_000_000L).format())
                .isEqualTo("ABCD-1234567890-01-100000000");
        assertThat(FiscalDocumentNumber.of(FiscalDocumentType.INVOICE, "001", "001", 9_007_199_254_740_991L).format())
                .isEqualTo("001-001-01-9007199254740991");
    }

    @Test
    void aNumberBelowOneOrOfAMalformedCodeIsRefused() {
        assertThatThrownBy(() -> FiscalDocumentNumber.of(FiscalDocumentType.INVOICE, "001", "001", 0))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> FiscalDocumentNumber.of(FiscalDocumentType.INVOICE, "001", "001", -5))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> FiscalDocumentNumber.of(FiscalDocumentType.INVOICE, "", "001", 1))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> FiscalDocumentNumber.of(FiscalDocumentType.INVOICE, "001", "0-1", 1))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> FiscalDocumentNumber.of(FiscalDocumentType.INVOICE, "00000000001", "001", 1))
                .isInstanceOf(InvalidFiscalDocumentException.class);
    }

    @Test
    void theCreditNoteHasItsOwnProvisionalTypeCode() {
        FiscalDocumentNumber number = FiscalDocumentNumber.of(FiscalDocumentType.CREDIT_NOTE, "001", "002", 7);

        assertThat(number.typeCode()).isEqualTo("03");
        assertThat(FiscalDocumentNumber.CREDIT_NOTE_TYPE_CODE).isEqualTo("03");
        assertThat(number.format()).isEqualTo("001-002-03-00000007");
        assertThat(FiscalDocumentNumber.of(FiscalDocumentType.INVOICE, "001", "002", 7).typeCode()).isEqualTo("01");
    }

    @Test
    void onlyTheInvoiceAndTheCreditNoteHaveACodeInThisCut() {
        for (FiscalDocumentType other : new FiscalDocumentType[] {FiscalDocumentType.DEBIT_NOTE, FiscalDocumentType.RECEIPT}) {
            assertThatThrownBy(() -> FiscalDocumentNumber.of(other, "001", "001", 1)).as(other.code())
                    .isInstanceOf(InvalidFiscalDocumentException.class);
        }
        assertThatThrownBy(() -> FiscalDocumentNumber.of(null, "001", "001", 1))
                .isInstanceOf(InvalidFiscalDocumentException.class);
    }

    @Test
    void theRecordRefusesEverySegmentThatIsMissingOrMalformed() {
        long max = CaiRange.MAX_NUMBER;
        assertThat(new FiscalDocumentNumber("001", "001", "01", max).sequenceNumber()).isEqualTo(max);
        assertThatThrownBy(() -> new FiscalDocumentNumber("001", "001", "01", max + 1))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new FiscalDocumentNumber(null, "001", "01", 1))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new FiscalDocumentNumber("001", null, "01", 1))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new FiscalDocumentNumber("001", "001", null, 1))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new FiscalDocumentNumber("001", "001", "1", 1))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new FiscalDocumentNumber("001", "001", "001", 1))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> new FiscalDocumentNumber("001", "00 1", "01", 1))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThat(new FiscalDocumentNumber("1234567890", "1234567890", "99", 1).format())
                .isEqualTo("1234567890-1234567890-99-00000001");
    }
}
