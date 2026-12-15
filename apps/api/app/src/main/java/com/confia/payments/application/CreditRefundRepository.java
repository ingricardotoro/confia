package com.confia.payments.application;

import com.confia.kernel.InstitutionId;
import com.confia.payments.domain.CreditRefundCancellation;
import com.confia.payments.domain.CreditRefundDecision;
import com.confia.payments.domain.CreditRefundDelivery;
import com.confia.payments.domain.CreditRefundLine;
import com.confia.payments.domain.CreditRefundRequest;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Output port of the refunds of the credit balance of a student (docs/cortes/payments-credit-refund.md): the requests, their
 * decisions, the lines that reserve the credit an approval takes, the cancellations and the deliveries. It inserts and reads: nothing
 * is updated or deleted, and the database refuses both to every role. The ledger transaction a delivery posts is written by the
 * ledger and the cash movement by {@code cashbox}, before the delivery that names them, in the same database transaction.
 */
public interface CreditRefundRepository {

    /** @throws RequestKeyTakenException when another request committed the same key a moment ago */
    void insertRequest(InstitutionId institution, CreditRefundRequest request);

    Optional<CreditRefundRequest> findRequest(InstitutionId institution, UUID requestId);

    Optional<CreditRefundRequest> findRequestByKey(InstitutionId institution, String requestKey);

    /**
     * @throws RequestKeyTakenException when another decision committed the same key a moment ago
     * @throws com.confia.payments.domain.CreditRefundAlreadyDecidedException when another decision on the request committed first
     */
    void insertDecision(InstitutionId institution, CreditRefundDecision decision);

    Optional<CreditRefundDecision> findDecision(InstitutionId institution, UUID requestId);

    Optional<CreditRefundDecision> findDecisionByKey(InstitutionId institution, String requestKey);

    /** Reserves a part of a payment for the approval, at its place (from 1); written in the transaction of the decision. */
    void insertLine(InstitutionId institution, UUID decisionId, CreditRefundLine line, int position);

    /** The lines of these approvals, by decision, each list in the order the lines were written; a decision with none is absent. */
    Map<UUID, List<CreditRefundLine>> linesOf(InstitutionId institution, Collection<UUID> decisionIds);

    /**
     * @throws RequestKeyTakenException when another cancellation committed the same key a moment ago
     * @throws com.confia.payments.domain.CreditRefundAlreadyDecidedException when another cancellation of the request committed first
     */
    void insertCancellation(InstitutionId institution, CreditRefundCancellation cancellation);

    Optional<CreditRefundCancellation> findCancellation(InstitutionId institution, UUID requestId);

    Optional<CreditRefundCancellation> findCancellationByKey(InstitutionId institution, String requestKey);

    /**
     * @throws RequestKeyTakenException when another delivery committed the same key a moment ago
     * @throws com.confia.payments.domain.CreditRefundAlreadyDecidedException when another delivery of the request committed first
     */
    void insertDelivery(InstitutionId institution, CreditRefundDelivery delivery);

    Optional<CreditRefundDelivery> findDelivery(InstitutionId institution, UUID requestId);

    Optional<CreditRefundDelivery> findDeliveryByKey(InstitutionId institution, String requestKey);

    /** One request with its decision, cancellation and delivery, when it has them. */
    Optional<RefundFile> find(InstitutionId institution, UUID requestId);

    /**
     * The requests, narrowed by the derived status at {@code now} and by student; one page, sorted by a field of {@link
     * RefundFilter#SORT_FIELDS} and always ending on the identifier.
     */
    Page<RefundFile> list(InstitutionId institution, RefundFilter filter, PageRequest page, Instant now);

    /** Whether a line of an approved, not cancelled refund names this payment: its credit is reserved or already paid out. */
    boolean paymentHasRefunds(InstitutionId institution, UUID paymentId);

    /** A request and its records: what the status is derived from. Each record is {@code null} when the request has none. */
    record RefundFile(CreditRefundRequest request, CreditRefundDecision decision, CreditRefundCancellation cancellation,
            CreditRefundDelivery delivery) {
    }
}
