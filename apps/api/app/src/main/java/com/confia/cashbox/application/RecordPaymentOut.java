package com.confia.cashbox.application;

import com.confia.cashbox.application.api.CashPaymentReversals;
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
 * The {@code payment_out} movement of the reversal of a cash payment (docs/cortes/payments-reversal.md; INV-21), written INSIDE the
 * transaction of {@code payments}: the session where the money was collected is locked {@code FOR UPDATE} (so the movement and a
 * concurrent close take turns), read again under the lock, and only while it is still open the movement is inserted and audited;
 * nothing is committed here. The author is the actor of the transaction (the approver of the reversal). The movement key is derived
 * from the payment, so the movement is permanent and unique per payment. The expected cash never ends below zero (INV-23).
 */
public final class RecordPaymentOut implements CashPaymentReversals {

    private static final String KEY_PREFIX = "payment-out:";

    private final TransactionRunner transactionRunner;
    private final CashSessionRepository sessions;
    private final CashMovementRepository movements;
    private final AuditLogWriter auditLogWriter;
    private final Clock clock;

    public RecordPaymentOut(TransactionRunner transactionRunner, CashSessionRepository sessions,
            CashMovementRepository movements, AuditLogWriter auditLogWriter, Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.movements = Objects.requireNonNull(movements, "movements");
        this.auditLogWriter = Objects.requireNonNull(auditLogWriter, "auditLogWriter");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public boolean isSessionOpen(AuthenticatedActor actor, UUID sessionId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(sessionId, "sessionId");
        requireTransaction();
        return sessions.findById(new InstitutionId(actor.institutionId()), sessionId).filter(CashSession::isOpen).isPresent();
    }

    @Override
    public Optional<PaymentOut> recordPaymentOut(AuthenticatedActor actor, UUID requestId, UUID paymentId, UUID sessionId,
            Money amount) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(amount, "amount");
        requireTransaction();
        InstitutionId institution = new InstitutionId(actor.institutionId());
        // Locked, and read again under the lock: a close that committed while this waited is seen now.
        Optional<CashSession> locked = sessions.findForUpdate(institution, sessionId).filter(CashSession::isOpen);
        if (locked.isEmpty()) {
            return Optional.empty();
        }
        CashSession session = locked.get();
        List<CashMovement> existing = movements.findBySession(institution, session.id());
        String hash = CashboxRequests.hash("payment-out", actor.accountId(), paymentId, amount.toPlainString());
        CashMovement movement = session.recordMovement(UUID.randomUUID(), MovementType.PAYMENT_OUT, amount, null, existing,
                actor.accountId(), clock.instant(), KEY_PREFIX + paymentId, hash);
        movements.insert(institution, movement);
        auditLogWriter.append(CashboxAudit.movementRecorded(actor, requestId, movement));
        return Optional.of(new PaymentOut(movement.id()));
    }

    private void requireTransaction() {
        if (!transactionRunner.isTransactionActive()) {
            throw new IllegalStateException("a payment_out movement is written inside the transaction of the reversal");
        }
    }
}
