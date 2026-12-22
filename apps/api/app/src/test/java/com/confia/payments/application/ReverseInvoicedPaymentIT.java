package com.confia.payments.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.invoicing.InvoicingFixture;
import com.confia.payments.domain.PaymentInvoicedException;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The reversal of a payment that has an issued invoice is refused (docs/cortes/invoicing-invoice-issuance.md, "Reverso"): while the
 * void and the credit note do not exist, an invoice cannot be corrected, so the payment under it is not reversed. The request is
 * refused and writes nothing; a request made before the invoice is refused at the approval, under the lock of the payment; a payment
 * without invoice is still reversed as before. Institutions, people and amounts are fictional.
 */
class ReverseInvoicedPaymentIT extends InvoicingFixture {

    private static final String WHY = "Cobro duplicado del mismo recibo de caja";

    @Test
    void anInvoicedPaymentCannotBeReversedAndNothingIsWrittenWhenTheRequestIsRefused() throws SQLException {
        Pay pay = seedInvoicing(1);
        UUID payment = cashPaymentOf(pay, 0, "1650.00").id();
        issueInvoice().issue(pay.cashier(), request(), "inv-1", payment, EST, POINT);

        assertThatThrownBy(() -> requestReversal().request(pay.accountant(), request(), "rev-1", payment, WHY))
                .isInstanceOf(PaymentInvoicedException.class);

        assertThat(scalar(pay.institution(), "select count(*) from payments_payment_reversal_request where institution_id = ?",
                pay.institution())).isZero();
        assertThat(scalar(pay.institution(), "select count(*) from shared_audit_log where institution_id = ? and action = "
                + "'payments.payment.reversal_requested'", pay.institution())).isZero();
        assertThat(getPayment().get(pay.accountant(), request(), payment).status()).isEqualTo("confirmed");
    }

    @Test
    void aReversalRequestedBeforeTheInvoiceIsRefusedAtTheApprovalAndThePaymentStaysConfirmed() throws SQLException {
        Pay pay = seedInvoicing(1);
        UUID payment = cashPaymentOf(pay, 0, "1650.00").id();
        UUID requested = requestReversal().request(pay.accountant(), request(), "rev-1", payment, WHY).id();
        issueInvoice().issue(pay.cashier(), request(), "inv-1", payment, EST, POINT);

        assertThatThrownBy(() -> decideReversal().approve(pay.administrator(), request(), "rev-ok", requested))
                .isInstanceOf(PaymentInvoicedException.class);

        assertThat(getPayment().get(pay.accountant(), request(), payment).status()).isEqualTo("confirmed");
        assertThat(scalar(pay.institution(), "select count(*) from ledger_transaction where institution_id = ? and kind = "
                + "'REVERSAL'", pay.institution())).isZero();
        assertThat(scalar(pay.institution(), "select count(*) from payments_payment_reversal_decision where institution_id = ?",
                pay.institution())).isZero();
    }

    @Test
    void aPaymentWithoutInvoiceIsStillReversedAsBefore() throws SQLException {
        Pay pay = seedInvoicing(1);
        UUID invoiced = cashPaymentOf(pay, 0, "1650.00").id();
        UUID plain = cashPaymentOf(pay, 0, "1650.00").id();
        issueInvoice().issue(pay.cashier(), request(), "inv-1", invoiced, EST, POINT);

        UUID requested = requestReversal().request(pay.accountant(), request(), "rev-1", plain, WHY).id();
        decideReversal().approve(pay.administrator(), request(), "rev-ok", requested);

        assertThat(getPayment().get(pay.accountant(), request(), plain).status()).isEqualTo("reversed");
        assertThat(getPayment().get(pay.accountant(), request(), invoiced).status()).isEqualTo("confirmed");
    }
}
