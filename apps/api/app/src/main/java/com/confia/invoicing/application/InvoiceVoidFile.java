package com.confia.invoicing.application;

import com.confia.invoicing.domain.InvoiceVoidDecision;
import com.confia.invoicing.domain.InvoiceVoidRequest;
import java.util.Objects;
import java.util.UUID;

/**
 * A void request as the repository reads it: the domain request with its decision, the number and payment of its invoice, who issued the
 * invoice, and the hashes of the two requests that wrote it (the one that asked and, when decided, the one that decided), which answer
 * a repetition of an Idempotency-Key.
 *
 * @param decisionHash the hash of the request that decided, or {@code null} while the request has no decision
 */
public record InvoiceVoidFile(InvoiceVoidRequest request, String invoiceNumber, UUID paymentId, UUID issuedBy,
        String requestHash, String decisionHash) {

    public InvoiceVoidFile {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(invoiceNumber, "invoiceNumber");
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(issuedBy, "issuedBy");
        Objects.requireNonNull(requestHash, "requestHash");
    }

    /** Whether the request that wrote the void request was this one. */
    public boolean askedBy(String hash) {
        return requestHash.equals(hash);
    }

    /** Whether the request that decided was this one. */
    public boolean decidedBy(String hash) {
        return decisionHash != null && decisionHash.equals(hash);
    }

    /** The same file with the decision of the request, written by the request of this hash. */
    public InvoiceVoidFile decided(InvoiceVoidDecision made, String hash) {
        return new InvoiceVoidFile(request.decided(made), invoiceNumber, paymentId, issuedBy, requestHash, hash);
    }

    @Override
    public String toString() {
        return "InvoiceVoidFile[id=" + request.id() + ", invoiceId=" + request.invoiceId() + "]";
    }
}
