package com.confia.payments.application;

import com.confia.charges.application.api.PayableCharges;
import com.confia.charges.application.api.PayableCharges.ChargeLabel;
import com.confia.kernel.InstitutionId;
import com.confia.payments.application.CreditTransferRepository.TransferFile;
import com.confia.payments.application.CreditViews.LineView;
import com.confia.payments.domain.CreditTransferDecision;
import com.confia.payments.domain.CreditTransferLine;
import com.confia.payments.domain.CreditTransferRequest;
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
 * Turns the requests to transfer credit into what the web layer shows: the status derived at {@code now}, the codes of the two
 * students and, for an approval, the pairs it paid with the concept, period and due date of each charge, each read in one query for the
 * whole page. It reads only.
 */
final class CreditTransferViews {

    private final StudentDirectory students;
    private final PayableCharges charges;
    private final CreditTransferRepository transfers;

    CreditTransferViews(StudentDirectory students, PayableCharges charges, CreditTransferRepository transfers) {
        this.students = Objects.requireNonNull(students, "students");
        this.charges = Objects.requireNonNull(charges, "charges");
        this.transfers = Objects.requireNonNull(transfers, "transfers");
    }

    CreditTransferView of(InstitutionId institution, CreditTransferRequest request, CreditTransferDecision decision, Instant now) {
        return views(institution, List.of(new TransferFile(request, decision)), now).get(0);
    }

    List<CreditTransferView> views(InstitutionId institution, List<TransferFile> files, Instant now) {
        Set<UUID> studentIds = new HashSet<>();
        files.forEach(file -> {
            studentIds.add(file.request().fromStudentId());
            studentIds.add(file.request().toStudentId());
        });
        Map<UUID, StudentRef> refs = studentIds.isEmpty() ? Map.of() : students.findAll(institution, studentIds);
        List<UUID> approvals = files.stream().map(TransferFile::decision)
                .filter(decision -> decision != null && decision.ledgerTransactionId() != null).map(CreditTransferDecision::id)
                .toList();
        Map<UUID, List<CreditTransferLine>> lines = approvals.isEmpty() ? Map.of() : transfers.linesOf(institution, approvals);
        Set<UUID> chargeIds = new HashSet<>();
        lines.values().forEach(list -> list.forEach(line -> chargeIds.add(line.chargeId())));
        Map<UUID, ChargeLabel> labels = chargeIds.isEmpty() ? Map.of() : charges.chargeLabels(institution, chargeIds);
        return files.stream().map(file -> view(file, refs, lines, labels, now)).toList();
    }

    private static CreditTransferView view(TransferFile file, Map<UUID, StudentRef> refs,
            Map<UUID, List<CreditTransferLine>> lines, Map<UUID, ChargeLabel> labels, Instant now) {
        CreditTransferRequest request = file.request();
        CreditTransferDecision decision = file.decision();
        CreditTransferView.Decision seen = decision == null ? null
                : new CreditTransferView.Decision(decision.kind().name(), decision.decidedBy(), decision.decidedAt(),
                        decision.reason() == null ? null : decision.reason().text(), decision.ledgerTransactionId());
        List<LineView> pairs = decision == null ? List.<LineView>of()
                : lines.getOrDefault(decision.id(), List.of()).stream()
                        .map(line -> new LineView(line.paymentId(), line.chargeId(), line.amount(), labels.get(line.chargeId())))
                        .toList();
        StudentRef from = refs.get(request.fromStudentId());
        StudentRef to = refs.get(request.toStudentId());
        return new CreditTransferView(request.id(), request.fromStudentId(), from == null ? null : from.studentCode(),
                request.toStudentId(), to == null ? null : to.studentCode(), request.amount(), request.reason().text(),
                request.requestedBy(), request.requestedAt(), request.expiresAt(), request.statusAt(decision, now).name(), seen,
                pairs);
    }
}
