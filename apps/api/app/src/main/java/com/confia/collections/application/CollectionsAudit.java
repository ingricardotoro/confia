package com.confia.collections.application;

import com.confia.collections.domain.DunningRule;
import com.confia.collections.domain.LateFeeSimulation;
import com.confia.shared.audit.AuditEntry;
import com.confia.shared.audit.AuditJson;
import com.confia.shared.security.AuthenticatedActor;
import java.time.LocalDate;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The entries of the late-fee rules: {@code collections.dunning-rule.registered}, {@code .activated}, {@code .closed} (the rule
 * that the activated one replaces) and {@code .discarded}, with the state before and after on the last three, and {@code
 * collections.dunning-simulation.run}. They are built with {@link AuditJson} and never by concatenation, and carry only the terms of
 * the rule, identifiers of staff accounts, scholarships and one student, statuses and counts: no name, document or contact datum of
 * a student or a guardian. The simulation reads the finances of a minor, which is access to personal data (docs/03-seguridad.md,
 * section 12), so it is audited: who, which student, which rule, which cutoff day, how many lines and the total. The activation names
 * the activator as the approver and the registrant in the after state, so the trail holds the two different people of the dual
 * control.
 */
final class CollectionsAudit {

    static final String DUNNING_RULE = "collections.dunning_rule";
    static final String REGISTERED = "collections.dunning-rule.registered";
    static final String ACTIVATED = "collections.dunning-rule.activated";
    static final String CLOSED = "collections.dunning-rule.closed";
    static final String DISCARDED = "collections.dunning-rule.discarded";
    static final String DUNNING_SIMULATION = "collections.dunning_simulation";
    static final String SIMULATION_RUN = "collections.dunning-simulation.run";

    private static final String ACTOR_KIND_STAFF = "staff";
    private static final String OUTCOME_SUCCESS = "success";

    private CollectionsAudit() {
    }

    /** The identifier of the request for the entry; a blank one gets a fresh identifier. */
    static UUID requestId(String requestId) {
        return requestId.isBlank() ? UUID.randomUUID() : UUID.fromString(requestId);
    }

    static AuditEntry registered(AuthenticatedActor actor, UUID requestId, DunningRule rule) {
        AuditJson.Builder json = AuditJson.object().text("status", rule.status().code())
                .text("feeType", rule.feeType().code()).number("graceDays", rule.graceDays());
        if (rule.fixedFee() != null) {
            json.text("fixedFee", rule.fixedFee().toPlainString());
        }
        if (rule.percentage() != null) {
            json.text("percentage", rule.percentage().toPlainString());
        }
        String after = json.text("cap", rule.cap().toPlainString()).text("currency", rule.currency().name())
                .text("validFrom", rule.validFrom().toString())
                .text("exemptScholarshipIds",
                        rule.exemptScholarshipIds().stream().map(UUID::toString).collect(Collectors.joining(",")))
                .text("registeredBy", rule.registeredBy().toString()).toJson();
        return entry(actor, requestId, REGISTERED, rule.id(), null, after, null);
    }

    static AuditEntry activated(AuthenticatedActor actor, UUID requestId, DunningRule before, DunningRule after,
            UUID closedRuleId) {
        AuditJson.Builder json = AuditJson.object().text("status", after.status().code())
                .text("registeredBy", after.registeredBy().toString())
                .text("activatedBy", after.activatedBy().toString()).text("validFrom", after.validFrom().toString())
                .number("version", after.version());
        if (closedRuleId != null) {
            json.text("closedRuleId", closedRuleId.toString());
        }
        return entry(actor, requestId, ACTIVATED, after.id(), statusJson(before), json.toJson(), after.activatedBy());
    }

    static AuditEntry closed(AuthenticatedActor actor, UUID requestId, DunningRule before, DunningRule after) {
        String afterJson = AuditJson.object().text("status", after.status().code())
                .text("validTo", after.validTo().toString()).number("version", after.version()).toJson();
        return entry(actor, requestId, CLOSED, after.id(), statusJson(before), afterJson, null);
    }

    static AuditEntry discarded(AuthenticatedActor actor, UUID requestId, DunningRule before, DunningRule after) {
        String afterJson = AuditJson.object().text("status", after.status().code())
                .text("discardedBy", after.discardedBy().toString()).number("version", after.version()).toJson();
        return entry(actor, requestId, DISCARDED, after.id(), statusJson(before), afterJson, null);
    }

    /** The run of a simulation for one student: which rule, which cutoff day, how many lines and the total of the fees. */
    static AuditEntry simulationRun(AuthenticatedActor actor, UUID requestId, UUID studentId, UUID ruleId, LocalDate cutoff,
            LateFeeSimulation simulation) {
        String after = AuditJson.object().text("ruleId", ruleId.toString()).text("cutoff", cutoff.toString())
                .number("lineCount", simulation.lines().size()).text("currency", simulation.currency().name())
                .text("totalFee", simulation.totalFee().toPlainString()).toJson();
        return new AuditEntry(actor.institutionId(), actor.accountId(), ACTOR_KIND_STAFF, actor.accountId().toString(), null,
                null, requestId, null, SIMULATION_RUN, DUNNING_SIMULATION, studentId.toString(), OUTCOME_SUCCESS, null, after,
                null, null);
    }

    private static String statusJson(DunningRule rule) {
        return AuditJson.object().text("status", rule.status().code()).number("version", rule.version()).toJson();
    }

    private static AuditEntry entry(AuthenticatedActor actor, UUID requestId, String action, UUID ruleId, String before,
            String after, UUID approver) {
        return new AuditEntry(actor.institutionId(), actor.accountId(), ACTOR_KIND_STAFF, actor.accountId().toString(), null,
                null, requestId, null, action, DUNNING_RULE, ruleId.toString(), OUTCOME_SUCCESS, before, after, null,
                approver);
    }
}
