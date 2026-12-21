package com.confia.invoicing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.invoicing.domain.AlertThresholds;
import com.confia.invoicing.domain.CaiRangeActiveExistsException;
import com.confia.invoicing.domain.CaiRangeExpiredException;
import com.confia.invoicing.domain.CaiRangeOverlapException;
import com.confia.invoicing.domain.CaiRangeSelfActivationException;
import com.confia.invoicing.domain.InvalidCaiRangeStateException;
import com.confia.invoicing.domain.InvalidCaiRangeValueException;
import com.confia.invoicing.domain.ResourceNotFoundException;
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
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The use case of the CAI ranges over an in-memory port: what is written, in which transaction, with which audit entry,
 * and what the dual control, the single active range, the overlap and the day of Honduras refuse.
 */
class ManageCaiRangesTest {

    private static final Instant NOW = Instant.parse("2026-12-10T15:00:00Z");

    private final List<String> transactionCalls = new ArrayList<>();
    private final List<AuditEntry> audit = new ArrayList<>();
    private final TransactionRunner runner = JdbcStubTransactions.runner(transactionCalls);
    private final AuditLogWriter auditWriter = audit::add;
    private final UUID institutionUuid = UUID.randomUUID();
    private final InstitutionId institution = new InstitutionId(institutionUuid);
    private final AuthenticatedActor registrant = actor(institutionUuid);
    private final AuthenticatedActor approver = actor(institutionUuid);
    private final String requestId = UUID.randomUUID().toString();
    private final InMemoryCaiRanges ranges = new InMemoryCaiRanges();

    private static AuthenticatedActor actor(UUID institutionId) {
        return new AuthenticatedActor(UUID.randomUUID(), institutionId, UUID.randomUUID(), UUID.randomUUID(),
                Set.of(AuthenticationMethod.PASSWORD), NOW, NOW.plusSeconds(900));
    }

    private ManageCaiRanges service(String instant) {
        return new ManageCaiRanges(runner, ranges, auditWriter,
                Clock.fixed(Instant.parse(instant), ZoneOffset.UTC), AlertThresholds.provisional());
    }

    private final ManageCaiRanges service = service("2026-12-10T15:00:00Z");

    private CaiRangeView register(ManageCaiRanges use, AuthenticatedActor who, String establishment, long from, long to,
            String deadline) {
        return use.register(who, requestId, "A1B2C3-D4E5F6", "invoice", establishment, "001", from, to,
                LocalDate.of(2026, 11, 30), LocalDate.parse(deadline));
    }

    private CaiRangeView register(long from, long to) {
        return register(service, registrant, "001", from, to, "2027-11-30");
    }

    // --- register ---

    @Test
    void registeringStoresAPendingRangeWithItsConsumptionAndWritesOneEntryInTheSameTransaction() {
        CaiRangeView view = register(1, 1000);

        assertThat(view.status()).isEqualTo("pending");
        assertThat(view.currentNumber()).isZero();
        assertThat(view.registeredBy()).isEqualTo(registrant.accountId());
        assertThat(view.version()).isZero();
        assertThat(view.consumption().total()).isEqualTo(1000);
        assertThat(view.consumption().consumed()).isZero();
        assertThat(view.consumption().remaining()).isEqualTo(1000);
        assertThat(view.consumption().percentConsumed()).isEqualTo("0.00");
        assertThat(view.consumption().daysRemaining()).isEqualTo(355);
        assertThat(view.consumption().alertLevel()).isEqualTo("none");
        assertThat(ranges.rows).hasSize(1);
        assertThat(audit).singleElement().satisfies(entry -> {
            assertThat(entry.action()).isEqualTo("invoicing.cai-range.registered");
            assertThat(entry.entityType()).isEqualTo("invoicing.cai_range");
            assertThat(entry.entityId()).isEqualTo(view.id().toString());
            assertThat(entry.institutionId()).isEqualTo(institutionUuid);
            assertThat(entry.actorId()).isEqualTo(registrant.accountId());
            assertThat(entry.beforeValue()).isNull();
            assertThat(entry.afterValue()).isEqualTo("{\"cai\":\"A1B2C3-D4E5F6\",\"documentType\":\"invoice\","
                    + "\"establishmentCode\":\"001\",\"emissionPointCode\":\"001\",\"rangeFrom\":1,\"rangeTo\":1000,"
                    + "\"authorizedOn\":\"2026-11-30\",\"issuanceDeadline\":\"2027-11-30\",\"status\":\"pending\","
                    + "\"registeredBy\":\"" + registrant.accountId() + "\",\"version\":0}");
        });
        assertThat(transactionCalls).contains("commit").doesNotContain("rollback");
    }

    @Test
    void anInvalidRangeIsRefusedAndLeavesNoRowNorEntryAndRollsBack() {
        assertThatThrownBy(() -> register(10, 9)).isInstanceOf(InvalidCaiRangeValueException.class);
        assertThatThrownBy(() -> register(service, registrant, "001", 1, 10, "2026-11-30"))
                .isInstanceOf(InvalidCaiRangeValueException.class);

        assertThat(ranges.rows).isEmpty();
        assertThat(audit).isEmpty();
        assertThat(transactionCalls).contains("rollback").doesNotContain("commit");
    }

    @Test
    void aTotalOrPartialOverlapOfTheSameCombinationIsRefusedWhateverTheStatusAndAnotherCombinationMayReuseTheNumbers() {
        CaiRangeView first = register(100, 200);
        service.suspend(approver, requestId, first.id(), "Motivo");
        audit.clear();

        for (long[] bounds : new long[][] {{100, 200}, {150, 160}, {50, 100}, {200, 300}, {1, 1000}}) {
            assertThatThrownBy(() -> register(bounds[0], bounds[1])).as("%d..%d", bounds[0], bounds[1])
                    .isInstanceOf(CaiRangeOverlapException.class);
        }
        assertThat(audit).as("a refused registration leaves no entry").isEmpty();
        register(50, 99);
        register(201, 300);
        register(service, registrant, "002", 100, 200, "2027-11-30");
        assertThat(ranges.rows).hasSize(4);
    }

    @Test
    void aRangeOfASingleNumberAdjacentToAnotherDoesNotOverlap() {
        register(10, 19);
        register(20, 20);
        register(21, 30);

        assertThat(ranges.rows).hasSize(3);
    }

    // --- activate ---

    @Test
    void anotherPersonActivatesAndTheEntryNamesBothPeopleAndTheLockWasTaken() {
        CaiRangeView pending = register(1, 1000);
        audit.clear();

        CaiRangeView active = service.activate(approver, requestId, pending.id());

        assertThat(active.status()).isEqualTo("active");
        assertThat(active.activatedBy()).isEqualTo(approver.accountId());
        assertThat(active.activatedAt()).isEqualTo(NOW);
        assertThat(active.registeredBy()).isEqualTo(registrant.accountId());
        assertThat(active.version()).isEqualTo(1);
        assertThat(ranges.forUpdateLocks).isEqualTo(1);
        assertThat(audit).singleElement().satisfies(entry -> {
            assertThat(entry.action()).isEqualTo("invoicing.cai-range.activated");
            assertThat(entry.entityId()).isEqualTo(pending.id().toString());
            assertThat(entry.actorId()).isEqualTo(approver.accountId());
            assertThat(entry.approverId()).isEqualTo(approver.accountId());
            assertThat(entry.beforeValue()).isEqualTo("{\"status\":\"pending\",\"version\":0}");
            assertThat(entry.afterValue()).isEqualTo("{\"status\":\"active\",\"registeredBy\":\""
                    + registrant.accountId() + "\",\"activatedBy\":\"" + approver.accountId() + "\",\"version\":1}");
        });
    }

    @Test
    void theRegistrantIsRefusedWithTheDualControlErrorAndNothingChanges() {
        CaiRangeView pending = register(1, 1000);
        audit.clear();
        transactionCalls.clear();

        assertThatThrownBy(() -> service.activate(registrant, requestId, pending.id()))
                .isInstanceOf(CaiRangeSelfActivationException.class);

        assertThat(audit).isEmpty();
        assertThat(transactionCalls).contains("rollback").doesNotContain("commit");
        assertThat(service.get(registrant, requestId, pending.id()).status()).isEqualTo("pending");
    }

    @Test
    void aSecondActiveRangeOfTheSameCombinationIsRefusedAndAnotherCombinationMayBeActive() {
        CaiRangeView first = register(1, 100);
        CaiRangeView second = register(101, 200);
        CaiRangeView otherPoint = register(service, registrant, "002", 1, 100, "2027-11-30");
        service.activate(approver, requestId, first.id());
        audit.clear();

        assertThatThrownBy(() -> service.activate(approver, requestId, second.id()))
                .isInstanceOf(CaiRangeActiveExistsException.class);
        assertThat(service.activate(approver, requestId, otherPoint.id()).status()).isEqualTo("active");

        assertThat(service.get(approver, requestId, second.id()).status()).isEqualTo("pending");
        assertThat(audit).extracting(AuditEntry::action).containsExactly("invoicing.cai-range.activated");
    }

    @Test
    void aSuspendedFirstRangeFreesTheCombinationForTheNext() {
        CaiRangeView first = register(1, 100);
        CaiRangeView second = register(101, 200);
        service.activate(approver, requestId, first.id());
        service.suspend(approver, requestId, first.id(), "Motivo");

        assertThat(service.activate(approver, requestId, second.id()).status()).isEqualTo("active");
    }

    @Test
    void anAlreadyActiveOrSuspendedRangeCannotBeActivatedAgain() {
        CaiRangeView active = register(1, 100);
        CaiRangeView suspended = register(101, 200);
        service.activate(approver, requestId, active.id());
        service.suspend(approver, requestId, suspended.id(), "Motivo");
        audit.clear();

        assertThatThrownBy(() -> service.activate(approver, requestId, active.id()))
                .isInstanceOf(InvalidCaiRangeStateException.class);
        assertThatThrownBy(() -> service.activate(approver, requestId, suspended.id()))
                .isInstanceOf(InvalidCaiRangeStateException.class);
        assertThat(audit).isEmpty();
    }

    @Test
    void anOverdueRangeCannotBeActivatedButOnTheDeadlineDayItCanAndTheDayIsTheDayOfHonduras() {
        CaiRangeView pending = register(service, registrant, "001", 1, 10, "2026-12-18");
        CaiRangeView other = register(service, registrant, "001", 11, 20, "2026-12-18");

        // 2026-12-19T03:00Z is 21:00 of the 18th in Honduras: the deadline day, still valid.
        assertThat(service("2026-12-19T03:00:00Z").activate(approver, requestId, pending.id()).status())
                .isEqualTo("active");
        // 2026-12-19T06:00Z is midnight of the 19th in Honduras: overdue.
        assertThatThrownBy(() -> service("2026-12-19T06:00:00Z").activate(approver, requestId, other.id()))
                .isInstanceOf(CaiRangeExpiredException.class);
        assertThat(service.get(approver, requestId, other.id()).status()).as("read on the 10th").isEqualTo("pending");
        assertThat(service("2026-12-19T06:00:00Z").get(approver, requestId, other.id()).status())
                .as("an overdue pending range shows expired").isEqualTo("expired");
    }

    @Test
    void anUnknownRangeOrOneOfAnotherInstitutionIsNotFoundAndTakesNoDecision() {
        CaiRangeView mine = register(1, 100);
        AuthenticatedActor stranger = actor(UUID.randomUUID());
        audit.clear();

        assertThatThrownBy(() -> service.activate(stranger, requestId, mine.id()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.suspend(stranger, requestId, mine.id(), "Motivo"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.get(stranger, requestId, mine.id()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.activate(approver, requestId, UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(service.list(stranger, requestId, 0, 50, null, null).items()).isEmpty();
        assertThat(audit).isEmpty();
    }

    // --- suspend ---

    @Test
    void suspendingRecordsWhoWhenAndWhyInTheRowAndTheEntry() {
        CaiRangeView active = register(1, 100);
        service.activate(approver, requestId, active.id());
        audit.clear();

        CaiRangeView suspended = service.suspend(registrant, requestId, active.id(), "  CAI revocado por el SAR ");

        assertThat(suspended.status()).isEqualTo("suspended");
        assertThat(suspended.suspendedBy()).isEqualTo(registrant.accountId());
        assertThat(suspended.suspendedAt()).isEqualTo(NOW);
        assertThat(suspended.suspensionReason()).isEqualTo("CAI revocado por el SAR");
        assertThat(suspended.version()).isEqualTo(2);
        assertThat(audit).singleElement().satisfies(entry -> {
            assertThat(entry.action()).isEqualTo("invoicing.cai-range.suspended");
            assertThat(entry.actorId()).isEqualTo(registrant.accountId());
            assertThat(entry.reason()).isEqualTo("CAI revocado por el SAR");
            assertThat(entry.beforeValue()).isEqualTo("{\"status\":\"active\",\"version\":1}");
            assertThat(entry.afterValue()).isEqualTo("{\"status\":\"suspended\",\"suspendedBy\":\""
                    + registrant.accountId() + "\",\"version\":2}");
        });
    }

    @Test
    void aBlankReasonOrASecondSuspensionIsRefusedAndWritesNoEntry() {
        CaiRangeView pending = register(1, 100);
        audit.clear();

        assertThatThrownBy(() -> service.suspend(approver, requestId, pending.id(), "  "))
                .isInstanceOf(InvalidCaiRangeValueException.class);
        service.suspend(approver, requestId, pending.id(), "Motivo");
        audit.clear();
        assertThatThrownBy(() -> service.suspend(approver, requestId, pending.id(), "Otra vez"))
                .isInstanceOf(InvalidCaiRangeStateException.class);

        assertThat(audit).isEmpty();
    }

    // --- list and get ---

    @Test
    void theListFiltersByTheDisplayedStatusPagesAndNeverExceedsTheMaximumSize() {
        CaiRangeView pending = register(service, registrant, "001", 1, 10, "2027-12-30");
        CaiRangeView active = register(11, 20);
        CaiRangeView overdue = register(service, registrant, "001", 21, 30, "2026-12-01");
        service.activate(approver, requestId, active.id());

        assertThat(ids(service.list(approver, requestId, 0, 50, null, null))).containsExactly(overdue.id(),
                active.id(), pending.id());
        assertThat(ids(service.list(approver, requestId, 0, 50, null, "pending"))).containsExactly(pending.id());
        assertThat(ids(service.list(approver, requestId, 0, 50, null, "active"))).containsExactly(active.id());
        assertThat(ids(service.list(approver, requestId, 0, 50, null, "expired"))).containsExactly(overdue.id());
        assertThat(service.list(approver, requestId, 1, 2, null, null).items()).hasSize(1);
        assertThat(service.list(approver, requestId, 0, 2, null, null).total()).isEqualTo(3);
        assertThatThrownBy(() -> service.list(approver, requestId, 0, 201, null, null))
                .isInstanceOf(InvalidCaiRangeValueException.class);
        assertThatThrownBy(() -> service.list(approver, requestId, 0, 10, "cai", null))
                .isInstanceOf(InvalidCaiRangeValueException.class);
        assertThatThrownBy(() -> service.list(approver, requestId, 0, 10, null, "bogus"))
                .isInstanceOf(InvalidCaiRangeValueException.class);
    }

    @Test
    void theConsumptionAndTheLevelAreComputedOnEveryReadWithTheDayOfHonduras() {
        CaiRangeView range = register(service, registrant, "001", 1, 100, "2026-12-30");

        // On the 10th (NOW) there are 20 days left: warning by the deadline. Nothing consumed.
        assertThat(service.get(approver, requestId, range.id()).consumption().daysRemaining()).isEqualTo(20);
        assertThat(service.get(approver, requestId, range.id()).consumption().deadlineLevel()).isEqualTo("warning");
        // Read at 03:00 UTC of the 31st: still the 30th in Honduras, the deadline day: zero days left, critical, not expired.
        CaiRangeView onTheDay = service("2026-12-31T03:00:00Z").get(approver, requestId, range.id());
        assertThat(onTheDay.status()).isEqualTo("pending");
        assertThat(onTheDay.consumption().daysRemaining()).isZero();
        assertThat(onTheDay.consumption().alertLevel()).isEqualTo("critical");
    }

    private static List<UUID> ids(Page<CaiRangeView> page) {
        return page.items().stream().map(CaiRangeView::id).toList();
    }
}
