package com.confia.invoicing.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** The provisional catalog of reasons to void an invoice (pending the accountant, risk R02). */
class InvoiceVoidReasonTest {

    @Test
    void theCatalogIsTheFourCodesOfTheSliceNote() {
        assertThat(InvoiceVoidReason.values()).extracting(InvoiceVoidReason::code).containsExactly("receiver_data_error",
                "payment_registered_in_error", "issued_in_error", "other");
    }

    @Test
    void aCodeParsesToItsReasonAndNothingElseDoes() {
        for (InvoiceVoidReason reason : InvoiceVoidReason.values()) {
            assertThat(InvoiceVoidReason.parse(reason.code())).isEqualTo(reason);
        }
        for (String bad : new String[] {"OTHER", "Other", " other", "", "unknown", null}) {
            assertThatThrownBy(() -> InvoiceVoidReason.parse(bad)).isInstanceOf(InvoiceVoidReasonInvalidException.class);
        }
    }

    @Test
    void everyProblemCodeIsKebabCaseAndUnique() {
        java.util.List<String> codes = java.util.List.of(FiscalDocumentAlreadyVoidedException.CODE, InvoiceHasCreditNotesException.CODE,
                InvoiceVoidWindowClosedException.CODE, InvoiceVoidPendingExistsException.CODE,
                InvoiceVoidReasonInvalidException.CODE, InvoiceVoidIssuerDecidesException.CODE,
                InvoiceVoidRequesterDecidesException.CODE, InvoiceVoidRequestDecidedException.CODE,
                InvoiceVoidRequestExpiredException.CODE);

        assertThat(codes).doesNotHaveDuplicates().allMatch(code -> code.matches("[a-z]+(-[a-z]+)*"));
        assertThat(new FiscalDocumentAlreadyVoidedException().code()).isEqualTo("fiscal-document-already-voided");
    }
}
