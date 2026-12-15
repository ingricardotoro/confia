package com.confia.cashbox.application;

import com.confia.cashbox.application.api.CashRefunds;
import com.confia.cashbox.domain.CashMovement;
import com.confia.cashbox.domain.CashSession;
import com.confia.cashbox.domain.MovementType;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.shared.audit.AuditLogWriter;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.TransactionRunner;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The {@code refund_out} movement of the delivery of a cash refund (docs/cortes/payments-credit-refund.md; INV-21, INV-23), written
 * INSIDE the transaction of {@code payments}: the open session of the cashier who hands the money over is found and locked {@code FOR
 * UPDATE} (so the movement and a concurrent close take turns), read again under the lock, and only while it is still open the
 * movement is inserted and audited; nothing is committed here. The cashier is the actor of the transaction. The movement key is
 * derived from the refund, so the movement is permanent and unique per refund. The expected cash never ends below zero.
 */
public final class RecordRefundOut implements CashRefunds {

    private static final String KEY_PREFIX = "refund-out:";

    private final TransactionRunner transactionRunner;
    private final CashSessionRepository sessions;
    private final CashMovementRepository movements;
    private final AuditLogWriter auditLogWriter;
    private final Clock clock;

    public RecordRefundOut(TransactionRunner transactionRunner, CashSessionRepository sessions,
            CashMovementRepository movements, AuditLogWriter auditLogWriter, Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.movements = Objects.requireNonNull(movements, "movements");
        this.auditLogWriter = Objects.requireNonNull(auditLogWriter, "auditLogWriter");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public Optional<RefundOut> recordRefundOut(AuthenticatedActor actor, UUID requestId, UUID refundId, Money amount) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(refundId, "refundId");
        Objects.requireNonNull(amount, "amount");
        if (!transactionRunner.isTransactionActive()) {
            throw new IllegalStateException("a refund_out movement is written inside the transaction of the delivery");
        }
        InstitutionId institution = new InstitutionId(actor.institutionId());
        Optional<CashSession> open = sessions.findOpenByCashier(institution, actor.accountId());
        if (open.isEmpty()) {
            return Optional.empty();
        }
        // Locked, and read again under the lock: a close that committed while this waited is seen now.
        Optional<CashSession> locked = sessions.findForUpdate(institution, open.get().id()).filter(CashSession::isOpen);
        if (locked.isEmpty()) {
            return Optional.empty();
        }
        CashSession session = locked.get();
        List<CashMovement> existing = movements.findBySession(institution, session.id());
        String hash = CashboxRequests.hash("refund-out", actor.accountId(), refundId, amount.toPlainString());
        CashMovement movement = session.recordMovement(UUID.randomUUID(), MovementType.REFUND_OUT, amount, null, existing,
                actor.accountId(), clock.instant(), KEY_PREFIX + refundId, hash);
        movements.insert(institution, movement);
        auditLogWriter.append(CashboxAudit.movementRecorded(actor, requestId, movement));
        return Optional.of(new RefundOut(session.id(), movement.id()));
    }
}
