package com.confia.payments.application.api;

import com.confia.kernel.InstitutionId;
import java.util.UUID;

/**
 * Port that {@code invoicing} IMPLEMENTS to tell {@code payments} whether a payment has an issued invoice
 * (docs/cortes/invoicing-invoice-issuance.md): while voids and credit notes do not exist, such a payment is not reversed. It is an
 * inversion of the dependency, like {@code ChargePayments}: {@code payments} knows this interface, {@code invoicing} implements it,
 * and the module graph has no cycle. It runs inside the transaction of the caller. There is no "no invoicing" implementation in
 * production: a process that loads the use cases of {@code payments} without {@code invoicing} fails at startup.
 */
public interface InvoicedPayments {

    /** Whether an invoice was issued for the payment, whatever its status. */
    boolean hasInvoice(InstitutionId institutionId, UUID paymentId);
}
