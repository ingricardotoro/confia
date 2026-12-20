package com.confia.invoicing.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Registering, activating and suspending a CAI range (docs/cortes/invoicing-cai-ranges.md). */
class CaiRangeTest {

    private static final Instant T0 = Instant.parse("2026-12-01T15:00:00Z");
    private static final Instant T1 = Instant.parse("2026-12-02T15:00:00Z");
    private static final LocalDate AUTHORIZED = LocalDate.of(2026, 11, 30);
    private static final LocalDate DEADLINE = LocalDate.of(2027, 11, 30);
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 2);
    private static final UUID REGISTRANT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID APPROVER = UUID.fromString("00000000-0000-0000-0000-0000000000b2");

    private static CaiRange range(long from, long to, LocalDate authorizedOn, LocalDate deadline) {
        return CaiRange.register(UUID.randomUUID(), "A1B2C3-D4E5F6", "invoice", "001", "002", from, to, authorizedOn,
                deadline, REGISTRANT, T0);
    }

    private static CaiRange range() {
        return range(1, 1000, AUTHORIZED, DEADLINE);
    }

    // --- Registering ---

    @Test
    void aRegisteredRangeIsPendingAtVersionZeroAndItsCurrentNumberIsOneBeforeTheFirst() {
        CaiRange registered = range(500, 1500, AUTHORIZED, DEADLINE);

        assertThat(registered.status()).isEqualTo(CaiRangeStatus.PENDING);
        assertThat(registered.currentNumber()).isEqualTo(499);
        assertThat(registered.rangeFrom()).isEqualTo(500);
        assertThat(registered.rangeTo()).isEqualTo(1500);
        assertThat(registered.cai()).isEqualTo("A1B2C3-D4E5F6");
        assertThat(registered.documentType()).isEqualTo(FiscalDocumentType.INVOICE);
        assertThat(registered.establishmentCode()).isEqualTo("001");
        assertThat(registered.emissionPointCode()).isEqualTo("002");
        assertThat(registered.registeredBy()).isEqualTo(REGISTRANT);
        assertThat(registered.activatedBy()).isNull();
        assertThat(registered.activatedAt()).isNull();
        assertThat(registered.suspendedBy()).isNull();
        assertThat(registered.suspensionReason()).isNull();
        assertThat(registered.version()).isZero();
        assertThat(registered.createdAt()).isEqualTo(T0);
        assertThat(registered.updatedAt()).isEqualTo(T0);
    }

    @Test
    void aRangeOfASingleNumberIsValid() {
        CaiRange single = range(7, 7, AUTHORIZED, DEADLINE);

        assertThat(single.rangeFrom()).isEqualTo(7);
        assertThat(single.rangeTo()).isEqualTo(7);
        assertThat(single.currentNumber()).isEqualTo(6);
    }

    @Test
    void aRangeThatEndsBeforeItStartsOrStartsAtZeroOrBelowIsRefused() {
        for (long[] bounds : new long[][] {{10, 9}, {0, 5}, {-3, 5}, {5, -1}}) {
            assertThatThrownBy(() -> range(bounds[0], bounds[1], AUTHORIZED, DEADLINE))
                    .as("%d..%d", bounds[0], bounds[1]).isInstanceOf(InvalidCaiRangeValueException.class);
        }
    }

    @Test
    void theUpperBoundIsTheLargestIntegerABrowserReadsExactly() {
        long limit = 9_007_199_254_740_991L;

        assertThat(range(1, limit, AUTHORIZED, DEADLINE).rangeTo()).isEqualTo(limit);
        assertThatThrownBy(() -> range(1, limit + 1, AUTHORIZED, DEADLINE))
                .isInstanceOf(InvalidCaiRangeValueException.class);
    }

    @Test
    void theDeadlineMustBeStrictlyAfterTheAuthorization() {
        assertThatThrownBy(() -> range(1, 10, AUTHORIZED, AUTHORIZED))
                .isInstanceOf(InvalidCaiRangeValueException.class);
        assertThatThrownBy(() -> range(1, 10, AUTHORIZED, AUTHORIZED.minusDays(1)))
                .isInstanceOf(InvalidCaiRangeValueException.class);
        assertThat(range(1, 10, AUTHORIZED, AUTHORIZED.plusDays(1)).issuanceDeadline())
                .isEqualTo(AUTHORIZED.plusDays(1));
    }

    @Test
    void datesOutsideTheWindowOfTheCenturyAreRefused() {
        assertThatThrownBy(() -> range(1, 10, LocalDate.of(1999, 12, 31), LocalDate.of(2001, 1, 1)))
                .isInstanceOf(InvalidCaiRangeValueException.class);
        assertThatThrownBy(() -> range(1, 10, LocalDate.of(2026, 1, 1), LocalDate.of(2101, 1, 1)))
                .isInstanceOf(InvalidCaiRangeValueException.class);
        assertThat(range(1, 10, LocalDate.of(2000, 1, 1), LocalDate.of(2100, 12, 31)).authorizedOn())
                .isEqualTo(LocalDate.of(2000, 1, 1));
    }

    @Test
    void theCaiTheCodesAndTheTypeAreWhitelistedAndNothingIsStrippedOrGuessed() {
        UUID id = UUID.randomUUID();
        for (String cai : new String[] {null, "", " ", "A".repeat(51), "A B", "A_B", "=CMD", "Ä1", "A\n", "A​B"}) {
            assertThatThrownBy(() -> CaiRange.register(id, cai, "invoice", "001", "001", 1, 2, AUTHORIZED, DEADLINE,
                    REGISTRANT, T0)).as("cai %s", cai).isInstanceOf(InvalidCaiRangeValueException.class);
        }
        for (String code : new String[] {null, "", " ", "0".repeat(11), "0 1", "0-1", "=1", "Ñ"}) {
            assertThatThrownBy(() -> CaiRange.register(id, "ABC", "invoice", code, "001", 1, 2, AUTHORIZED, DEADLINE,
                    REGISTRANT, T0)).as("establishment %s", code).isInstanceOf(InvalidCaiRangeValueException.class);
            assertThatThrownBy(() -> CaiRange.register(id, "ABC", "invoice", "001", code, 1, 2, AUTHORIZED, DEADLINE,
                    REGISTRANT, T0)).as("emission point %s", code).isInstanceOf(InvalidCaiRangeValueException.class);
        }
        for (String type : new String[] {null, "", "INVOICE", "Invoice", "factura", "invoice "}) {
            assertThatThrownBy(() -> CaiRange.register(id, "ABC", type, "001", "001", 1, 2, AUTHORIZED, DEADLINE,
                    REGISTRANT, T0)).as("type %s", type).isInstanceOf(InvalidCaiRangeValueException.class);
        }
        assertThat(CaiRange.register(id, "A".repeat(50), "credit_note", "0".repeat(10), "Z".repeat(10), 1, 2, AUTHORIZED,
                DEADLINE, REGISTRANT, T0).documentType()).isEqualTo(FiscalDocumentType.CREDIT_NOTE);
    }

    @Test
    void everyDocumentTypeOfTheModelIsAccepted() {
        for (String type : new String[] {"invoice", "credit_note", "debit_note", "receipt"}) {
            assertThat(FiscalDocumentType.parse(type).code()).isEqualTo(type);
        }
    }

    // --- Activating ---

    @Test
    void aRowReadBackFromTheDatabaseMeetsTheSameChecksAsANewRange() {
        assertThat(rehydrated(FiscalDocumentType.INVOICE, 0, AUTHORIZED, DEADLINE, 0).currentNumber()).isZero();
        assertThatThrownBy(() -> rehydrated(null, 0, AUTHORIZED, DEADLINE, 0))
                .isInstanceOf(InvalidCaiRangeValueException.class);
        assertThatThrownBy(() -> rehydrated(FiscalDocumentType.INVOICE, -1, AUTHORIZED, DEADLINE, 0))
                .as("before the number one before the first").isInstanceOf(InvalidCaiRangeValueException.class);
        assertThatThrownBy(() -> rehydrated(FiscalDocumentType.INVOICE, 1001, AUTHORIZED, DEADLINE, 0))
                .as("past the last number").isInstanceOf(InvalidCaiRangeValueException.class);
        assertThatThrownBy(() -> rehydrated(FiscalDocumentType.INVOICE, 0, null, DEADLINE, 0))
                .isInstanceOf(InvalidCaiRangeValueException.class);
        assertThatThrownBy(() -> rehydrated(FiscalDocumentType.INVOICE, 0, AUTHORIZED, null, 0))
                .isInstanceOf(InvalidCaiRangeValueException.class);
        assertThatThrownBy(() -> rehydrated(FiscalDocumentType.INVOICE, 0, AUTHORIZED, DEADLINE, -1))
                .isInstanceOf(InvalidCaiRangeValueException.class);
    }

    private static CaiRange rehydrated(FiscalDocumentType type, long currentNumber, LocalDate authorizedOn,
            LocalDate deadline, long version) {
        return CaiRange.rehydrate(UUID.randomUUID(), "A1B2C3-D4E5F6", type, "001", "002", 1, 1000, currentNumber,
                authorizedOn, deadline, CaiRangeStatus.PENDING, REGISTRANT, null, null, null, null, null, version, T0, T0);
    }

    @Test
    void anotherPersonActivatesAPendingRangeAndTheVersionAdvances() {
        CaiRange pending = range();

        CaiRange active = pending.activate(APPROVER, TODAY, T1);

        assertThat(active.status()).isEqualTo(CaiRangeStatus.ACTIVE);
        assertThat(active.activatedBy()).isEqualTo(APPROVER);
        assertThat(active.activatedAt()).isEqualTo(T1);
        assertThat(active.updatedAt()).isEqualTo(T1);
        assertThat(active.version()).isEqualTo(1);
        assertThat(active.id()).isEqualTo(pending.id());
        assertThat(active.registeredBy()).isEqualTo(REGISTRANT);
        assertThat(active.currentNumber()).isEqualTo(pending.currentNumber());
        assertThat(active.createdAt()).isEqualTo(T0);
        assertThat(pending.status()).as("the original is untouched").isEqualTo(CaiRangeStatus.PENDING);
    }

    @Test
    void theRegistrantCannotActivateTheirOwnRange() {
        assertThatThrownBy(() -> range().activate(REGISTRANT, TODAY, T1))
                .isInstanceOf(CaiRangeSelfActivationException.class)
                .extracting(e -> ((CaiRangeSelfActivationException) e).code()).isEqualTo("self-approval-forbidden");
    }

    @Test
    void aRangeThatIsNotPendingCannotBeActivated() {
        CaiRange active = range().activate(APPROVER, TODAY, T1);
        CaiRange suspended = range().suspend(APPROVER, "Motivo", T1);

        assertThatThrownBy(() -> active.activate(APPROVER, TODAY, T1))
                .isInstanceOf(InvalidCaiRangeStateException.class);
        assertThatThrownBy(() -> suspended.activate(APPROVER, TODAY, T1))
                .isInstanceOf(InvalidCaiRangeStateException.class);
    }

    @Test
    void theLastDayOfTheDeadlineStillActivatesAndTheNextDayDoesNot() {
        CaiRange pending = range();

        assertThat(pending.activate(APPROVER, DEADLINE, T1).status()).isEqualTo(CaiRangeStatus.ACTIVE);
        assertThatThrownBy(() -> pending.activate(APPROVER, DEADLINE.plusDays(1), T1))
                .isInstanceOf(CaiRangeExpiredException.class);
    }

    // --- Suspending ---

    @Test
    void aPendingOrAnActiveRangeIsSuspendedWithWhoWhenAndWhy() {
        CaiRange fromPending = range().suspend(APPROVER, "  Error de digitación  ", T1);
        CaiRange fromActive = range().activate(APPROVER, TODAY, T1).suspend(REGISTRANT, "Autorización revocada", T1);

        assertThat(fromPending.status()).isEqualTo(CaiRangeStatus.SUSPENDED);
        assertThat(fromPending.suspendedBy()).isEqualTo(APPROVER);
        assertThat(fromPending.suspendedAt()).isEqualTo(T1);
        assertThat(fromPending.suspensionReason()).isEqualTo("Error de digitación");
        assertThat(fromPending.version()).isEqualTo(1);
        assertThat(fromActive.status()).isEqualTo(CaiRangeStatus.SUSPENDED);
        assertThat(fromActive.activatedBy()).as("the activation stays in the record").isEqualTo(APPROVER);
        assertThat(fromActive.suspendedBy()).isEqualTo(REGISTRANT);
        assertThat(fromActive.version()).isEqualTo(2);
    }

    @Test
    void aClockThatStepsBackNeverMovesTheLastChangeBackSoTheChangeIsNotRefused() {
        Instant earlier = T0.minusSeconds(60);

        CaiRange active = range().activate(APPROVER, TODAY, earlier);
        CaiRange suspended = active.suspend(REGISTRANT, "Autorización revocada", earlier.minusSeconds(60));

        assertThat(active.updatedAt()).as("never before the registration").isEqualTo(T0);
        assertThat(active.activatedAt()).as("the activation keeps its own instant").isEqualTo(earlier);
        assertThat(active.version()).isEqualTo(1);
        assertThat(suspended.updatedAt()).isEqualTo(T0);
        assertThat(suspended.suspendedAt()).isEqualTo(earlier.minusSeconds(60));
        assertThat(suspended.version()).isEqualTo(2);
    }

    @Test
    void aSuspensionNeedsANonBlankBoundedReasonWithoutControlCharacters() {
        CaiRange pending = range();

        for (String reason : new String[] {null, "", "   ", "a\nb", "a‮b", "x".repeat(501)}) {
            assertThatThrownBy(() -> pending.suspend(APPROVER, reason, T1)).as("reason %s", reason)
                    .isInstanceOf(InvalidCaiRangeValueException.class);
        }
        assertThat(pending.suspend(APPROVER, "x".repeat(500), T1).suspensionReason()).hasSize(500);
    }

    @Test
    void aSuspendedRangeCannotBeSuspendedAgainNorLeaveTheSuspension() {
        CaiRange suspended = range().suspend(APPROVER, "Motivo", T1);

        assertThatThrownBy(() -> suspended.suspend(APPROVER, "Otra vez", T1))
                .isInstanceOf(InvalidCaiRangeStateException.class);
    }

    // --- The error codes the edge publishes ---

    @Test
    void theErrorsCarryTheCodesThatTheEdgePublishes() {
        assertThat(new CaiRangeOverlapException().code()).isEqualTo("cai-range-overlap");
        assertThat(new CaiRangeActiveExistsException().code()).isEqualTo("cai-range-active-exists");
        assertThat(new CaiRangeExpiredException().code()).isEqualTo("cai-range-expired");
        assertThat(new InvalidCaiRangeStateException().code()).isEqualTo("invalid-cai-range-state");
        assertThat(new InvalidCaiRangeValueException().code()).isEqualTo("validation-failed");
        assertThat(new ResourceNotFoundException().code()).isEqualTo("resource-not-found");
    }
}
