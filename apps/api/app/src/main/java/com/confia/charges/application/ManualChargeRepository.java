package com.confia.charges.application;

import com.confia.charges.domain.ManualChargeDecision;
import com.confia.charges.domain.ManualChargeRequest;
import com.confia.kernel.InstitutionId;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Output port of the manual charges: the requests, their decisions and the {@code MANUAL} charge an approval creates. It inserts and
 * reads: no operation updates or deletes anything, and the database refuses them to every role (INV-47). The charge is inserted AFTER
 * its ledger transaction and BEFORE the decision that names it, all in the same database transaction.
 */
public interface ManualChargeRepository {

    /**
     * Inserts the request.
     *
     * @throws RequestKeyTakenException when another request committed the same key a moment ago
     * @throws com.confia.charges.domain.StudentNotEnrolledException when the student has no enrollment in the institution
     */
    void insertRequest(InstitutionId institution, ManualChargeRequest request);

    Optional<ManualChargeRequest> findRequest(InstitutionId institution, UUID requestId);

    Optional<ManualChargeRequest> findRequestByKey(InstitutionId institution, String requestKey);

    /** Inserts the {@code MANUAL} charge the approval creates, with the ledger transaction that posted it. */
    void insertCharge(InstitutionId institution, UUID chargeId, ManualChargeRequest request, UUID ledgerTransactionId,
            UUID createdBy);

    /**
     * Inserts the decision.
     *
     * @throws RequestKeyTakenException when another decision committed the same key a moment ago
     * @throws com.confia.charges.domain.ManualChargeAlreadyDecidedException when another decision on the request committed first
     */
    void insertDecision(InstitutionId institution, ManualChargeDecision decision);

    Optional<ManualChargeDecision> findDecision(InstitutionId institution, UUID requestId);

    Optional<ManualChargeDecision> findDecisionByKey(InstitutionId institution, String requestKey);

    /** One request with its decision, when it has one. */
    Optional<ManualChargeFile> find(InstitutionId institution, UUID requestId);

    /**
     * The requests, narrowed by the derived status at {@code now} and by the student, one page, sorted by a field of {@link
     * ManualChargeFilter#SORT_FIELDS}. The sort is applied by the database and always ends on the identifier so pages are stable.
     */
    Page<ManualChargeFile> list(InstitutionId institution, ManualChargeFilter filter, PageRequest page, Instant now);

    /** A request and its decision: what the status is derived from. */
    record ManualChargeFile(ManualChargeRequest request, ManualChargeDecision decision) {
    }

    /** Another request or decision took the key a moment ago: the caller starts again and finds it by key. */
    final class RequestKeyTakenException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        public RequestKeyTakenException() {
            super("the request key is already in use", null, false, false);
        }
    }
}
