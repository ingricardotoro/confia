package com.confia.payments.application;

import com.confia.kernel.InstitutionId;
import com.confia.payments.application.PaymentReversalRepository.ReversalFile;
import com.confia.payments.domain.PaymentReversalDecision;
import com.confia.payments.domain.PaymentReversalRequest;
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
 * Turns the requests of the institution into what the web layer shows: the status derived at {@code now}, the code of the student,
 * read in one query each for the whole page. It reads only.
 */
final class PaymentReversalViews {

    private final StudentDirectory students;

    PaymentReversalViews(StudentDirectory students) {
        this.students = Objects.requireNonNull(students, "students");
    }

    PaymentReversalView of(InstitutionId institution, PaymentReversalRequest request, PaymentReversalDecision decision,
            Instant now) {
        return views(institution, List.of(new ReversalFile(request, decision)), now).get(0);
    }

    List<PaymentReversalView> views(InstitutionId institution, List<ReversalFile> files, Instant now) {
        Set<UUID> studentIds = new HashSet<>();
        files.forEach(file -> studentIds.add(file.request().studentId()));
        Map<UUID, StudentRef> refs = studentIds.isEmpty() ? Map.of() : students.findAll(institution, studentIds);
        return files.stream().map(file -> view(file, refs.get(file.request().studentId()), now)).toList();
    }

    private PaymentReversalView view(ReversalFile file, StudentRef student, Instant now) {
        PaymentReversalRequest request = file.request();
        PaymentReversalDecision decision = file.decision();
        PaymentReversalView.Decision seen = decision == null ? null
                : new PaymentReversalView.Decision(decision.kind().name(), decision.decidedBy(), decision.decidedAt(),
                        decision.reason() == null ? null : decision.reason().text(), decision.ledgerTransactionId(),
                        decision.cashMovementId());
        return new PaymentReversalView(request.id(), request.paymentId(), request.studentId(),
                student == null ? null : student.studentCode(), request.amount(), request.reason().text(),
                request.requestedBy(), request.requestedAt(), request.expiresAt(), request.statusAt(decision, now).name(),
                seen);
    }
}
