package com.confia.charges.application;

import com.confia.charges.domain.AdjustmentDecision;
import com.confia.charges.domain.AdjustmentRequest;
import com.confia.kernel.InstitutionId;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Output port of the adjustments: the requests and their decisions. It inserts and reads: no operation updates or deletes anything,
 * and the database refuses them to every role (INV-47). The ledger transaction an approval posts is written by the ledger, before
 * the decision that names it, in the same database transaction.
 */
public interface AdjustmentRepository {

    /**
     * Inserts the request.
     *
     * @throws RequestKeyTakenException when another request committed the same key a moment ago
     */
    void insertRequest(InstitutionId institution, AdjustmentRequest request);

    Optional<AdjustmentRequest> findRequest(InstitutionId institution, UUID requestId);

    Optional<AdjustmentRequest> findRequestByKey(InstitutionId institution, String requestKey);

    /**
     * Inserts the decision.
     *
     * @throws RequestKeyTakenException when another decision committed the same key a moment ago
     * @throws com.confia.charges.domain.AdjustmentAlreadyDecidedException when another decision on the request committed first
     */
    void insertDecision(InstitutionId institution, AdjustmentDecision decision);

    Optional<AdjustmentDecision> findDecision(InstitutionId institution, UUID requestId);

    Optional<AdjustmentDecision> findDecisionByKey(InstitutionId institution, String requestKey);

    /** One request with its decision, when it has one. */
    Optional<AdjustmentFile> find(InstitutionId institution, UUID requestId);

    /**
     * The requests, narrowed by the derived status at {@code now}, by the student and by the charge, one page, sorted by a field of
     * {@link AdjustmentFilter#SORT_FIELDS}. The sort is applied by the database and always ends on the identifier.
     */
    Page<AdjustmentFile> list(InstitutionId institution, AdjustmentFilter filter, PageRequest page, Instant now);

    /** A request and its decision: what the status is derived from. */
    record AdjustmentFile(AdjustmentRequest request, AdjustmentDecision decision) {
    }

    /** Another request or decision took the key a moment ago: the caller starts again and finds it by key. */
    final class RequestKeyTakenException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        public RequestKeyTakenException() {
            super("the request key is already in use", null, false, false);
        }
    }
}
