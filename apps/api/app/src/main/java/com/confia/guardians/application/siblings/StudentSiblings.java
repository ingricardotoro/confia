package com.confia.guardians.application.siblings;

import com.confia.kernel.InstitutionId;
import java.util.Set;
import java.util.UUID;

/**
 * Output port, read-only, through which other modules ask {@code guardians} who the siblings of a student are
 * (docs/cortes/payments-credit-transfer.md, rule 1). Two students of one institution are siblings when they share at least one
 * guardian whose link is current ({@code valid_to} null); a student is never its own sibling and a student of another institution is
 * never found. It runs inside the transaction of the caller, opens none and takes no lock: a caller that decides something that
 * depends on the answer asks again under its own locks.
 */
public interface StudentSiblings {

    /** The students that share a guardian with a current link with this one, never this one; empty when there are none. */
    Set<UUID> siblingsOf(InstitutionId institutionId, UUID studentId);

    /** Whether the two students are different and share a guardian with a current link. */
    boolean areSiblings(InstitutionId institutionId, UUID studentId, UUID otherStudentId);

    /**
     * Whether the guardian has a current link ({@code valid_to} null) with the student, both of the institution
     * (docs/cortes/payments-credit-refund.md, rule 3): the one that may receive the refund of the credit of the student.
     */
    boolean hasCurrentLink(InstitutionId institutionId, UUID guardianId, UUID studentId);
}
