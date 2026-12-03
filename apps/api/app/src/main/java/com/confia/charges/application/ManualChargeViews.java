package com.confia.charges.application;

import com.confia.catalog.application.directory.PaymentConceptDirectory;
import com.confia.catalog.application.directory.PaymentConceptLabel;
import com.confia.charges.application.ManualChargeRepository.ManualChargeFile;
import com.confia.charges.domain.ManualChargeDecision;
import com.confia.charges.domain.ManualChargeRequest;
import com.confia.kernel.InstitutionId;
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
 * Turns the requests of the institution into what the web layer shows: the status derived at {@code now} and the code of the student
 * and the code and name of the concept, read in one query each for the whole page. It reads nothing else and writes nothing.
 */
final class ManualChargeViews {

    private final StudentDirectory students;
    private final PaymentConceptDirectory concepts;

    ManualChargeViews(StudentDirectory students, PaymentConceptDirectory concepts) {
        this.students = Objects.requireNonNull(students, "students");
        this.concepts = Objects.requireNonNull(concepts, "concepts");
    }

    ManualChargeView of(InstitutionId institution, ManualChargeRequest request, ManualChargeDecision decision, Instant now) {
        return views(institution, List.of(new ManualChargeFile(request, decision)), now).get(0);
    }

    List<ManualChargeView> views(InstitutionId institution, List<ManualChargeFile> files, Instant now) {
        Set<UUID> studentIds = new HashSet<>();
        Set<UUID> conceptIds = new HashSet<>();
        files.forEach(file -> {
            studentIds.add(file.request().studentId());
            conceptIds.add(file.request().paymentConceptId());
        });
        Map<UUID, StudentRef> studentRefs = students.findAll(institution, studentIds);
        Map<UUID, PaymentConceptLabel> labels = concepts.labels(institution, conceptIds);
        return files.stream().map(file -> view(file, studentRefs.get(file.request().studentId()),
                labels.get(file.request().paymentConceptId()), now)).toList();
    }

    private static ManualChargeView view(ManualChargeFile file, StudentRef student, PaymentConceptLabel label, Instant now) {
        ManualChargeRequest request = file.request();
        ManualChargeDecision decision = file.decision();
        ManualChargeView.Decision seen = decision == null ? null
                : new ManualChargeView.Decision(decision.kind().name(), decision.decidedBy(), decision.decidedAt(),
                        decision.reason() == null ? null : decision.reason().text(), decision.chargeId());
        return new ManualChargeView(request.id(), request.studentId(), student == null ? null : student.studentCode(),
                request.paymentConceptId(), label == null ? null : label.code(), label == null ? null : label.name(),
                request.conceptCategory(), request.period().label(), request.period().start(), request.period().end(),
                request.period().dueOn(), request.amounts().base(), request.amounts().tax(), request.amounts().total(),
                request.tax().taxable() ? request.tax().percent().toPlainString() : null, request.reason().text(),
                request.requestedBy(), request.requestedAt(), request.expiresAt(), request.statusAt(decision, now).name(), seen);
    }
}
