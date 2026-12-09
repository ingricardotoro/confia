package com.confia.payments.application;

import com.confia.kernel.InstitutionId;
import com.confia.payments.domain.PaymentReversalDecision;
import com.confia.payments.domain.PaymentReversalRequest;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Output port of the reversals of payments: the requests and their decisions. It inserts and reads: no operation updates or deletes
 * anything, and the database refuses them to every role. The ledger transaction and the cash movement an approval posts are written
 * by the ledger and by cashbox, before the decision that names them, in the same database transaction.
 */
public interface PaymentReversalRepository {

    /** @throws RequestKeyTakenException when another request committed the same key a moment ago */
    void insertRequest(InstitutionId institution, PaymentReversalRequest request);

    Optional<PaymentReversalRequest> findRequest(InstitutionId institution, UUID requestId);

    Optional<PaymentReversalRequest> findRequestByKey(InstitutionId institution, String requestKey);

    /**
     * @throws RequestKeyTakenException when another decision committed the same key a moment ago
     * @throws com.confia.payments.domain.PaymentReversalAlreadyDecidedException when another decision on the request committed first
     */
    void insertDecision(InstitutionId institution, PaymentReversalDecision decision);

    Optional<PaymentReversalDecision> findDecision(InstitutionId institution, UUID requestId);

    Optional<PaymentReversalDecision> findDecisionByKey(InstitutionId institution, String requestKey);

    /** One request with its decision, when it has one. */
    Optional<ReversalFile> find(InstitutionId institution, UUID requestId);

    /** The newest request of the payment with its decision: the one in force. */
    Optional<ReversalFile> findLatestByPayment(InstitutionId institution, UUID paymentId);

    /**
     * The requests, narrowed by the derived status at {@code now}, by student and, for a reader limited to its own payments, by the
     * cashier who registered the payment; one page, sorted by a field of {@link ReversalFilter#SORT_FIELDS} and always ending on the
     * identifier.
     */
    Page<ReversalFile> list(InstitutionId institution, ReversalFilter filter, PageRequest page, Instant now);

    /** A request and its decision: what the status is derived from. */
    record ReversalFile(PaymentReversalRequest request, PaymentReversalDecision decision) {
    }
}
