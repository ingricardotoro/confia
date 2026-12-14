package com.confia.payments.application;

import com.confia.kernel.InstitutionId;
import com.confia.payments.domain.CreditTransferDecision;
import com.confia.payments.domain.CreditTransferLine;
import com.confia.payments.domain.CreditTransferRequest;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Output port of the transfers of the credit balance of a student to a sibling (docs/cortes/payments-credit-transfer.md): the requests,
 * their decisions and the allocations an approval created. It inserts and reads: nothing is updated or deleted, and the database
 * refuses both to every role. The ledger transaction an approval posts is written by the ledger, and the allocations through {@link
 * PaymentAllocationRepository}, before the lines that name them, in the same database transaction.
 */
public interface CreditTransferRepository {

    /** @throws RequestKeyTakenException when another request committed the same key a moment ago */
    void insertRequest(InstitutionId institution, CreditTransferRequest request);

    Optional<CreditTransferRequest> findRequest(InstitutionId institution, UUID requestId);

    Optional<CreditTransferRequest> findRequestByKey(InstitutionId institution, String requestKey);

    /**
     * @throws RequestKeyTakenException when another decision committed the same key a moment ago
     * @throws com.confia.payments.domain.CreditTransferAlreadyDecidedException when another decision on the request committed first
     */
    void insertDecision(InstitutionId institution, CreditTransferDecision decision);

    Optional<CreditTransferDecision> findDecision(InstitutionId institution, UUID requestId);

    Optional<CreditTransferDecision> findDecisionByKey(InstitutionId institution, String requestKey);

    /** Links an allocation, already written in this transaction, to the approval that created it, at its place (from 1). */
    void link(InstitutionId institution, UUID decisionId, UUID allocationId, int position);

    /** The lines of these approvals, by decision, each list in the order the lines were written; a decision with none is absent. */
    Map<UUID, List<CreditTransferLine>> linesOf(InstitutionId institution, Collection<UUID> decisionIds);

    /** One request with its decision, when it has one. */
    Optional<TransferFile> find(InstitutionId institution, UUID requestId);

    /**
     * The requests, narrowed by the derived status at {@code now} and by student (the one that gives or the one that receives); one
     * page, sorted by a field of {@link TransferFilter#SORT_FIELDS} and always ending on the identifier.
     */
    Page<TransferFile> list(InstitutionId institution, TransferFilter filter, PageRequest page, Instant now);

    /** Whether an allocation of this payment is linked to an approved transfer: its credit already paid the debt of a sibling. */
    boolean paymentHasTransfers(InstitutionId institution, UUID paymentId);

    /** A request and its decision: what the status is derived from. */
    record TransferFile(CreditTransferRequest request, CreditTransferDecision decision) {
    }
}
