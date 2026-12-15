package com.confia.payments.application;

import com.confia.kernel.InstitutionId;
import com.confia.payments.application.CreditRefundRepository.RefundFile;
import com.confia.payments.domain.CreditRefundDecision;
import com.confia.payments.domain.CreditRefundLine;
import com.confia.students.application.directory.StudentDirectory;
import com.confia.students.application.directory.StudentRef;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Turns the requests to refund credit into what the web layer shows: the status derived at {@code now}, the code of the student and,
 * for an approval, the lines that reserve the credit, read in one query for the whole page. It reads only.
 */
final class CreditRefundViews {

    private final StudentDirectory students;
    private final CreditRefundRepository refunds;

    CreditRefundViews(StudentDirectory students, CreditRefundRepository refunds) {
        this.students = Objects.requireNonNull(students, "students");
        this.refunds = Objects.requireNonNull(refunds, "refunds");
    }

    CreditRefundView of(InstitutionId institution, RefundFile file, Instant now) {
        return views(institution, List.of(file), now).get(0);
    }

    List<CreditRefundView> views(InstitutionId institution, List<RefundFile> files, Instant now) {
        Set<UUID> studentIds = new HashSet<>();
        files.forEach(file -> studentIds.add(file.request().studentId()));
        Map<UUID, StudentRef> refs = studentIds.isEmpty() ? Map.of() : students.findAll(institution, studentIds);
        List<UUID> approvals = files.stream().map(RefundFile::decision)
                .filter(decision -> decision != null && decision.kind() == com.confia.payments.domain.RefundDecisionKind.APPROVED)
                .map(CreditRefundDecision::id).toList();
        Map<UUID, List<CreditRefundLine>> lines = approvals.isEmpty() ? Map.of() : refunds.linesOf(institution, approvals);
        return files.stream().map(file -> view(file, refs, lines, now)).toList();
    }

    private static CreditRefundView view(RefundFile file, Map<UUID, StudentRef> refs, Map<UUID, List<CreditRefundLine>> lines,
            Instant now) {
        var request = file.request();
        var decision = file.decision();
        var cancellation = file.cancellation();
        var delivery = file.delivery();
        CreditRefundView.Decision seenDecision = decision == null ? null
                : new CreditRefundView.Decision(decision.kind().name(), decision.decidedBy(), decision.decidedAt(),
                        decision.reason() == null ? null : decision.reason().text());
        CreditRefundView.Cancellation seenCancellation = cancellation == null ? null
                : new CreditRefundView.Cancellation(cancellation.cancelledBy(), cancellation.cancelledAt(),
                        cancellation.reason().text());
        CreditRefundView.Delivery seenDelivery = delivery == null ? null
                : new CreditRefundView.Delivery(delivery.deliveredBy(), delivery.deliveredAt(), delivery.ledgerTransactionId(),
                        delivery.cashSessionId(), delivery.cashMovementId(),
                        delivery.transfer() == null ? null : delivery.transfer().bankName(),
                        delivery.transfer() == null ? null : delivery.transfer().reference());
        List<CreditRefundView.Line> reserved = decision == null ? List.<CreditRefundView.Line>of()
                : lines.getOrDefault(decision.id(), List.of()).stream()
                        .map(line -> new CreditRefundView.Line(line.paymentId(), line.amount())).toList();
        StudentRef student = refs.get(request.studentId());
        return new CreditRefundView(request.id(), request.studentId(), student == null ? null : student.studentCode(),
                request.guardianId(), request.method().name(), request.amount(), request.reason().text(), request.requestedBy(),
                request.requestedAt(), request.expiresAt(), request.statusAt(decision, cancellation, delivery, now).name(),
                seenDecision, seenCancellation, seenDelivery, reserved);
    }
}
