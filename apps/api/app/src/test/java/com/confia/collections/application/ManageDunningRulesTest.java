package com.confia.collections.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.collections.application.ManageDunningRules.MoneyText;
import com.confia.collections.domain.DunningRuleSelfActivationException;
import com.confia.collections.domain.DunningRuleStartNotAfterActiveException;
import com.confia.collections.domain.DunningRuleStartPassedException;
import com.confia.collections.domain.InvalidDunningRuleStateException;
import com.confia.collections.domain.InvalidDunningRuleValueException;
import com.confia.collections.domain.ResourceNotFoundException;
import com.confia.kernel.InstitutionId;
import com.confia.shared.audit.AuditEntry;
import com.confia.shared.audit.AuditLogWriter;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.AuthenticationMethod;
import com.confia.shared.security.TransactionRunner;
import com.confia.support.JdbcStubTransactions;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The use cases of the late-fee rules over an in-memory port: what is written, in which transaction, with which audit entry, and
 * what the dual control, the single active rule, the closing of the previous one and the day of Honduras refuse.
 */
class ManageDunningRulesTest {

    private static final Instant NOW = Instant.parse("2027-01-04T15:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2027, 1, 4);

    private final List<String> transactionCalls = new ArrayList<>();
    private final List<AuditEntry> audit = new ArrayList<>();
    private final TransactionRunner runner = JdbcStubTransactions.runner(transactionCalls);
    private final AuditLogWriter auditWriter = audit::add;
    private final UUID institutionUuid = UUID.randomUUID();
    private final InstitutionId institution = new InstitutionId(institutionUuid);
    private final AuthenticatedActor registrant = actor(institutionUuid);
    private final AuthenticatedActor approver = actor(institutionUuid);
    private final String requestId = UUID.randomUUID().toString();
    private final InMemoryDunningRules rules = new InMemoryDunningRules();
    private final Map<UUID, String> knownScholarships = new HashMap<>();
    private final ScholarshipExemptionReader scholarships = new ScholarshipExemptionReader() {
        @Override
        public Map<UUID, String> codesOf(InstitutionId id, Collection<UUID> ids) {
            Map<UUID, String> found = new HashMap<>();
            ids.forEach(one -> {
                if (knownScholarships.containsKey(one)) {
                    found.put(one, knownScholarships.get(one));
                }
            });
            return found;
        }

        @Override
        public Map<UUID, String> heldBy(InstitutionId id, UUID student, LocalDate on, Collection<UUID> ids) {
            return Map.of();
        }
    };

    private static AuthenticatedActor actor(UUID institutionId) {
        return new AuthenticatedActor(UUID.randomUUID(), institutionId, UUID.randomUUID(), UUID.randomUUID(),
                Set.of(AuthenticationMethod.PASSWORD), NOW, NOW.plusSeconds(900));
    }

    private ManageDunningRules service(String instant) {
        return new ManageDunningRules(runner, rules, scholarships, auditWriter,
                Clock.fixed(Instant.parse(instant), ZoneOffset.UTC));
    }

    private final ManageDunningRules service = service("2027-01-04T15:00:00Z");

    private DunningRuleView register(ManageDunningRules use, AuthenticatedActor who, LocalDate from) {
        return use.register(who, requestId, 5, "fixed", new MoneyText("50.00", "HNL"), null, new MoneyText("200.00", "HNL"),
                List.of(), from);
    }

    private DunningRuleView register(LocalDate from) {
        return register(service, registrant, from);
    }

    // --- register ---

    @Test
    void registeringStoresAPendingRuleAndWritesOneEntryInTheSameTransaction() {
        UUID scholarship = UUID.randomUUID();
        knownScholarships.put(scholarship, "BECA-A");

        DunningRuleView view = service.register(registrant, requestId, 3, "percentage", null, "2.5",
                new MoneyText("300", "HNL"), List.of(scholarship), TODAY.plusDays(1));

        assertThat(view.status()).isEqualTo("pending");
        assertThat(view.percentage()).isEqualTo("2.5000");
        assertThat(view.fixedFee()).isNull();
        assertThat(view.registeredBy()).isEqualTo(registrant.accountId());
        assertThat(view.exemptScholarships()).extracting(DunningRuleView.ExemptScholarshipView::code).containsExactly("BECA-A");
        assertThat(rules.rows).hasSize(1);
        assertThat(audit).hasSize(1);
        assertThat(audit.get(0).action()).isEqualTo("collections.dunning-rule.registered");
        assertThat(audit.get(0).entityType()).isEqualTo("collections.dunning_rule");
        assertThat(audit.get(0).entityId()).isEqualTo(view.id().toString());
        assertThat(audit.get(0).actorId()).isEqualTo(registrant.accountId());
        assertThat(audit.get(0).afterValue()).contains("\"status\":\"pending\"").contains("\"percentage\":\"2.5000\"")
                .contains("\"exemptScholarshipIds\":\"" + scholarship + "\"");
        assertThat(transactionCalls).contains("commit").doesNotContain("rollback");
    }

    @Test
    void aFixedFeeInAnotherCurrencyThanTheCapIsRefusedAndNothingIsWritten() {
        assertThatThrownBy(() -> service.register(registrant, requestId, 3, "fixed", new MoneyText("50", "USD"), null,
                new MoneyText("300", "HNL"), List.of(), TODAY)).isInstanceOf(InvalidDunningRuleValueException.class);
        assertThat(rules.rows).isEmpty();
        assertThat(audit).isEmpty();
    }

    @Test
    void anUnknownScholarshipIsRefusedAndTheTransactionRollsBack() {
        assertThatThrownBy(() -> service.register(registrant, requestId, 3, "fixed", new MoneyText("50", "HNL"), null,
                new MoneyText("300", "HNL"), List.of(UUID.randomUUID()), TODAY)).isInstanceOf(InvalidDunningRuleValueException.class);
        assertThat(rules.rows).isEmpty();
        assertThat(audit).isEmpty();
        assertThat(transactionCalls).contains("rollback").doesNotContain("commit");
    }

    @Test
    void aStartBeforeTodayInHondurasIsRefusedAtThreeInTheMorningUtcWhenItIsStillTheNightBefore() {
        // 2027-01-04T03:00Z is the evening of 2027-01-03 in Honduras (UTC-6).
        ManageDunningRules early = service("2027-01-04T03:00:00Z");

        assertThat(register(early, registrant, LocalDate.of(2027, 1, 3)).status()).isEqualTo("pending");
        assertThatThrownBy(() -> register(early, registrant, LocalDate.of(2027, 1, 2)))
                .isInstanceOf(InvalidDunningRuleValueException.class);
    }

    // --- activate ---

    @Test
    void anotherPersonActivatesAndTheAuditNamesTheApproverAndBothPeople() {
        DunningRuleView pending = register(TODAY);
        audit.clear();

        DunningRuleView active = service.activate(approver, requestId, pending.id());

        assertThat(active.status()).isEqualTo("active");
        assertThat(active.activatedBy()).isEqualTo(approver.accountId());
        assertThat(active.version()).isEqualTo(1);
        assertThat(audit).extracting(AuditEntry::action).containsExactly("collections.dunning-rule.activated");
        assertThat(audit.get(0).approverId()).isEqualTo(approver.accountId());
        assertThat(audit.get(0).beforeValue()).contains("\"status\":\"pending\"");
        assertThat(audit.get(0).afterValue()).contains("\"status\":\"active\"")
                .contains("\"registeredBy\":\"" + registrant.accountId() + "\"")
                .contains("\"activatedBy\":\"" + approver.accountId() + "\"").doesNotContain("closedRuleId");
        assertThat(rules.forUpdateLocks).as("the rule in force and the pending one are locked").isEqualTo(2);
    }

    @Test
    void theRegistrantCannotActivateAndNothingChanges() {
        DunningRuleView pending = register(TODAY);
        audit.clear();
        transactionCalls.clear();

        assertThatThrownBy(() -> service.activate(registrant, requestId, pending.id()))
                .isInstanceOf(DunningRuleSelfActivationException.class);

        assertThat(rules.findById(institution, pending.id()).orElseThrow().status().code()).isEqualTo("pending");
        assertThat(audit).isEmpty();
        assertThat(transactionCalls).contains("rollback").doesNotContain("commit");
    }

    @Test
    void activatingANewRuleClosesTheOneInForceTheDayBeforeAndAuditsBothInOrder() {
        DunningRuleView first = service.activate(approver, requestId, register(TODAY).id());
        DunningRuleView second = register(TODAY.plusDays(10));
        audit.clear();
        rules.writes.clear();

        DunningRuleView activated = service.activate(approver, requestId, second.id());

        assertThat(activated.status()).isEqualTo("active");
        DunningRuleView closed = service.get(approver, requestId, first.id());
        assertThat(closed.status()).isEqualTo("closed");
        assertThat(closed.validTo()).isEqualTo(TODAY.plusDays(9));
        assertThat(rules.writes).as("the rule in force is closed first, so the unique index never sees two")
                .containsExactly("update " + first.id() + " closed", "update " + second.id() + " active");
        assertThat(audit).extracting(AuditEntry::action).containsExactly("collections.dunning-rule.closed",
                "collections.dunning-rule.activated");
        assertThat(audit.get(1).afterValue()).contains("\"closedRuleId\":\"" + first.id() + "\"");
        assertThat(audit.get(0).afterValue()).contains("\"validTo\":\"" + TODAY.plusDays(9) + "\"");
    }

    @Test
    void aRuleThatDoesNotStartAfterTheOneInForceIsRefusedAndTheOneInForceStaysActive() {
        DunningRuleView first = service.activate(approver, requestId, register(TODAY).id());
        DunningRuleView same = register(TODAY);
        audit.clear();

        assertThatThrownBy(() -> service.activate(approver, requestId, same.id()))
                .isInstanceOf(DunningRuleStartNotAfterActiveException.class);

        assertThat(service.get(approver, requestId, first.id()).status()).isEqualTo("active");
        assertThat(service.get(approver, requestId, same.id()).status()).isEqualTo("pending");
        assertThat(audit).isEmpty();
    }

    @Test
    void aRuleThatStartsBeforeTodayCannotBeActivated() {
        DunningRuleView pending = register(TODAY.plusDays(2));
        ManageDunningRules later = service("2027-01-08T15:00:00Z");

        assertThatThrownBy(() -> later.activate(approver, requestId, pending.id()))
                .isInstanceOf(DunningRuleStartPassedException.class);
    }

    @Test
    void anUnknownRuleOrOneOfAnotherInstitutionIsNotFound() {
        DunningRuleView pending = register(TODAY);
        AuthenticatedActor stranger = actor(UUID.randomUUID());

        assertThatThrownBy(() -> service.activate(approver, requestId, UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.activate(stranger, requestId, pending.id()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.get(stranger, requestId, pending.id())).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.discard(stranger, requestId, pending.id())).isInstanceOf(ResourceNotFoundException.class);
    }

    // --- discard ---

    @Test
    void discardingAPendingRuleWritesOneEntryAndANonPendingRuleCannotBeDiscarded() {
        DunningRuleView pending = register(TODAY);
        audit.clear();

        DunningRuleView discarded = service.discard(registrant, requestId, pending.id());

        assertThat(discarded.status()).isEqualTo("discarded");
        assertThat(discarded.discardedBy()).isEqualTo(registrant.accountId());
        assertThat(audit).extracting(AuditEntry::action).containsExactly("collections.dunning-rule.discarded");
        assertThatThrownBy(() -> service.discard(registrant, requestId, pending.id()))
                .isInstanceOf(InvalidDunningRuleStateException.class);
        assertThatThrownBy(() -> service.activate(approver, requestId, pending.id()))
                .isInstanceOf(InvalidDunningRuleStateException.class);
        DunningRuleView active = service.activate(approver, requestId, register(TODAY).id());
        assertThatThrownBy(() -> service.discard(registrant, requestId, active.id()))
                .isInstanceOf(InvalidDunningRuleStateException.class);
    }

    // --- list and get ---

    @Test
    void theListIsPagedFilteredByStatusAndScopedToTheInstitution() {
        register(TODAY);
        register(TODAY.plusDays(1));
        DunningRuleView third = register(TODAY.plusDays(2));
        service.discard(registrant, requestId, third.id());
        register(service, actor(UUID.randomUUID()), TODAY);

        Page<DunningRuleView> all = service.list(approver, requestId, 0, 50, null, null);
        Page<DunningRuleView> discarded = service.list(approver, requestId, 0, 50, null, "discarded");
        Page<DunningRuleView> firstPage = service.list(approver, requestId, 0, 2, "validFrom,asc", null);

        assertThat(all.total()).isEqualTo(3);
        assertThat(all.items()).extracting(DunningRuleView::validFrom)
                .containsExactly(TODAY.plusDays(2), TODAY.plusDays(1), TODAY);
        assertThat(discarded.items()).extracting(DunningRuleView::id).containsExactly(third.id());
        assertThat(firstPage.items()).hasSize(2).extracting(DunningRuleView::validFrom).containsExactly(TODAY, TODAY.plusDays(1));
        assertThat(firstPage.total()).isEqualTo(3);
    }

    @Test
    void aSortFieldOutsideTheListOrAnUnknownStatusOrAHugeSizeIsRefused() {
        assertThatThrownBy(() -> service.list(approver, requestId, 0, 50, "registeredBy", null))
                .isInstanceOf(InvalidDunningRuleValueException.class);
        assertThatThrownBy(() -> service.list(approver, requestId, 0, 50, null, "deleted"))
                .isInstanceOf(InvalidDunningRuleValueException.class);
        assertThatThrownBy(() -> service.list(approver, requestId, 0, 201, null, null))
                .isInstanceOf(InvalidDunningRuleValueException.class);
        assertThatThrownBy(() -> service.list(approver, requestId, -1, 50, null, null))
                .isInstanceOf(InvalidDunningRuleValueException.class);
    }
}
