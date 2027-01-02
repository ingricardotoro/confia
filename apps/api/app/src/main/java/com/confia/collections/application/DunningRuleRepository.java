package com.confia.collections.application;

import com.confia.collections.domain.DunningRule;
import com.confia.kernel.InstitutionId;
import java.util.Optional;
import java.util.UUID;

/**
 * Output port of the late-fee rules of an institution. There is no delete, and no way to write the terms of a rule after it was
 * registered: only the life cycle moves.
 */
public interface DunningRuleRepository {

    Optional<DunningRule> findById(InstitutionId institutionId, UUID id);

    /**
     * The rule, locked until the end of the transaction ({@code SELECT ... FOR UPDATE} on its row), so two requests that activate or
     * discard it take turns. Empty when it does not exist in the institution.
     */
    Optional<DunningRule> lockById(InstitutionId institutionId, UUID id);

    /** The rule in force, or empty when there is none. */
    Optional<DunningRule> findActive(InstitutionId institutionId);

    /**
     * The rule that governs {@code day}: an active or closed rule whose validity holds that day. An active rule that starts later
     * does not govern the days before its start, and the closed rule it replaced still governs them until its last day.
     */
    Optional<DunningRule> findInForce(InstitutionId institutionId, java.time.LocalDate day);

    /**
     * The rule in force, locked until the end of the transaction, so two activations take turns on the one they both have to close.
     * Empty when there is none (and then nothing is locked: the partial unique index is what stops two activations).
     */
    Optional<DunningRule> lockActive(InstitutionId institutionId);

    /** Writes a new pending rule with its exempt scholarships. */
    void insert(InstitutionId institutionId, DunningRule rule);

    /**
     * Writes the life cycle of the rule: status, activation, closing, discard, version.
     *
     * @throws com.confia.collections.domain.DunningRuleActiveExistsException when the rule becomes active and another one already is
     * @throws com.confia.collections.domain.ResourceNotFoundException when the row does not exist in the institution
     */
    void update(InstitutionId institutionId, DunningRule rule);

    Page<DunningRule> list(InstitutionId institutionId, PageRequest request, DunningRuleFilter filter);
}
