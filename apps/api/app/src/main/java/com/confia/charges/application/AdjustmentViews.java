package com.confia.charges.application;

import com.confia.catalog.application.directory.PaymentConceptDirectory;
import com.confia.catalog.application.directory.PaymentConceptLabel;
import com.confia.charges.application.AdjustmentRepository.AdjustmentFile;
import com.confia.charges.domain.AdjustmentDecision;
import com.confia.charges.domain.AdjustmentRequest;
import com.confia.kernel.InstitutionId;
import com.confia.students.application.directory.StudentDirectory;
import com.confia.students.application.directory.StudentRef;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Turns the requests of the institution into what the web layer shows: the status derived at {@code now}, the code of the student
 * and the concept and period of the charge, read in one query each for the whole page. It reads nothing else and writes nothing.
 */
final class AdjustmentViews {

    private final StudentDirectory students;
    private final PaymentConceptDirectory concepts;
    private final ChargeRepository charges;

    AdjustmentViews(StudentDirectory students, PaymentConceptDirectory concepts, ChargeRepository charges) {
        this.students = Objects.requireNonNull(students, "students");
        this.concepts = Objects.requireNonNull(concepts, "concepts");
        this.charges = Objects.requireNonNull(charges, "charges");
    }

    AdjustmentView of(InstitutionId institution, AdjustmentRequest request, AdjustmentDecision decision, Instant now) {
        return views(institution, List.of(new AdjustmentFile(request, decision)), now).get(0);
    }

    List<AdjustmentView> views(InstitutionId institution, List<AdjustmentFile> files, Instant now) {
        Set<UUID> studentIds = new HashSet<>();
        Set<UUID> chargeIds = new HashSet<>();
        files.forEach(file -> {
            studentIds.add(file.request().studentId());
            chargeIds.add(file.request().chargeId());
        });
        Map<UUID, StudentRef> studentRefs = students.findAll(institution, studentIds);
        Map<UUID, ChargeRepository.ChargeLabelRow> chargeRows = new HashMap<>();
        charges.findLabels(institution, chargeIds).forEach(row -> chargeRows.put(row.id(), row));
        Set<UUID> conceptIds = new HashSet<>();
        chargeRows.values().forEach(row -> conceptIds.add(row.paymentConceptId()));
        Map<UUID, PaymentConceptLabel> labels = concepts.labels(institution, conceptIds);
        return files.stream().map(file -> {
            ChargeRepository.ChargeLabelRow charge = chargeRows.get(file.request().chargeId());
            PaymentConceptLabel label = charge == null ? null : labels.get(charge.paymentConceptId());
            return view(file, studentRefs.get(file.request().studentId()), charge, label, now);
        }).toList();
    }

    private static AdjustmentView view(AdjustmentFile file, StudentRef student, ChargeRepository.ChargeLabelRow charge,
            PaymentConceptLabel label, Instant now) {
        AdjustmentRequest request = file.request();
        AdjustmentDecision decision = file.decision();
        AdjustmentView.Decision seen = decision == null ? null
                : new AdjustmentView.Decision(decision.kind().name(), decision.decidedBy(), decision.decidedAt(),
                        decision.reason() == null ? null : decision.reason().text(), decision.ledgerTransactionId());
        return new AdjustmentView(request.id(), request.chargeId(), request.studentId(),
                student == null ? null : student.studentCode(), label == null ? null : label.code(),
                label == null ? null : label.name(), charge == null ? null : charge.periodLabel(), request.amount(),
                request.reason().text(), request.requestedBy(), request.requestedAt(), request.expiresAt(),
                request.statusAt(decision, now).name(), seen);
    }
}
