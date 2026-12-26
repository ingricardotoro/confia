package com.confia.invoicing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.invoicing.domain.CaiRange;
import com.confia.invoicing.domain.CaiRangeStatus;
import com.confia.invoicing.domain.DocumentCounts;
import com.confia.invoicing.domain.FiscalDocumentType;
import com.confia.invoicing.domain.InvalidCaiRangeValueException;
import com.confia.invoicing.domain.NumberInterval;
import com.confia.invoicing.domain.RangeContinuity;
import com.confia.invoicing.domain.ResourceNotFoundException;
import com.confia.kernel.InstitutionId;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.AuthenticationMethod;
import com.confia.support.JdbcStubTransactions;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The use case of the continuity report over an in-memory port: the transaction is read-only, the parameters are validated before the
 * port is asked, the intervals of missing numbers are bounded, the institution is the one of the actor and the day is the one of
 * Honduras. The queries themselves are proved against a real PostgreSQL by {@code SequenceContinuityIT}.
 */
class ViewSequenceContinuityTest {

    private static final Instant NOW = Instant.parse("2026-12-10T15:00:00Z");
    private static final Instant LATE_NIGHT = Instant.parse("2026-12-11T03:00:00Z");

    private final List<String> transactionCalls = new ArrayList<>();
    private final List<String> readOnlyFlags = new ArrayList<>();
    private final UUID institutionUuid = UUID.randomUUID();
    private final AuthenticatedActor actor = new AuthenticatedActor(UUID.randomUUID(), institutionUuid, UUID.randomUUID(),
            UUID.randomUUID(), Set.of(AuthenticationMethod.PASSWORD), NOW, NOW.plusSeconds(900));
    private final String requestId = UUID.randomUUID().toString();
    private final FakeContinuity port = new FakeContinuity();

    private ViewSequenceContinuity service(Instant instant) {
        return new ViewSequenceContinuity(JdbcStubTransactions.runner(transactionCalls, readOnlyFlags), port,
                Clock.fixed(instant, ZoneOffset.UTC));
    }

    /** A port that records what it was asked and answers a range with the number of missing numbers it was given. */
    private static final class FakeContinuity implements SequenceContinuityRepository {

        InstitutionId institution;
        PageRequest request;
        ContinuityFilter filter;
        int intervalQueries;
        int intervalLimit;
        long missing;
        int intervals;
        final UUID rangeId = UUID.randomUUID();

        RangeContinuity range(LocalDate today) {
            CaiRange range = CaiRange.rehydrate(rangeId, "ABC-123", FiscalDocumentType.INVOICE, "001", "002", 1, 100, 10,
                    LocalDate.of(2026, 1, 1), LocalDate.of(2027, 6, 30), CaiRangeStatus.ACTIVE, UUID.randomUUID(), UUID.randomUUID(),
                    NOW, null, null, null, 1, NOW, NOW);
            long inside = 10 - missing;
            return RangeContinuity.of(range, today, new DocumentCounts(inside, inside, 0, 0, inside));
        }

        @Override
        public Page<RangeContinuity> list(InstitutionId institutionId, PageRequest request, ContinuityFilter filter) {
            this.institution = institutionId;
            this.request = request;
            this.filter = filter;
            return new Page<>(List.of(range(filter.today())), 1, request.page(), request.size());
        }

        @Override
        public Optional<RangeContinuity> find(InstitutionId institutionId, UUID rangeId, LocalDate today) {
            this.institution = institutionId;
            return rangeId.equals(this.rangeId) ? Optional.of(range(today)) : Optional.empty();
        }

        @Override
        public List<NumberInterval> missingIntervals(InstitutionId institutionId, RangeContinuity range, int limit) {
            intervalQueries++;
            intervalLimit = limit;
            List<NumberInterval> found = new ArrayList<>();
            for (int n = 0; n < Math.min(intervals, limit); n++) {
                found.add(new NumberInterval(2L * n + 1, 2L * n + 1));
            }
            return found;
        }

        @Override
        public Page<VoidedNumber> voidedNumbers(InstitutionId institutionId, UUID rangeId, PageRequest request) {
            this.request = request;
            return new Page<>(List.of(), 0, request.page(), request.size());
        }
    }

    @Test
    void theListAsksThePortForTheInstitutionOfTheActorInAReadOnlyTransactionWithTheDefaultsAndTheFilters() {
        Page<RangeContinuityView> page = service(NOW).list(actor, requestId, 0, 50, null, "invoice", "expired");

        assertThat(page.items()).hasSize(1);
        assertThat(port.institution).isEqualTo(new InstitutionId(institutionUuid));
        assertThat(port.request.sortField()).isEqualTo("establishmentCode");
        assertThat(port.request.ascending()).isTrue();
        assertThat(port.request.size()).isEqualTo(50);
        assertThat(port.filter.documentType()).isEqualTo(FiscalDocumentType.INVOICE);
        assertThat(port.filter.status()).isEqualTo(CaiRangeStatus.EXPIRED);
        assertThat(readOnlyFlags).contains("true");
        assertThat(transactionCalls).as("nothing to roll back").doesNotContain("rollback");
    }

    @Test
    void theListWithoutFiltersAsksForEveryTypeAndStatusAndReadsTheDayOfHondurasNotOfUtc() {
        service(LATE_NIGHT).list(actor, requestId, 2, 10, "issuanceDeadline,desc", null, null);

        assertThat(port.filter.documentType()).isNull();
        assertThat(port.filter.status()).isNull();
        assertThat(port.filter.today()).as("03:00 UTC is still the 10th in Honduras").isEqualTo(LocalDate.of(2026, 12, 10));
        assertThat(port.request.page()).isEqualTo(2);
        assertThat(port.request.sortField()).isEqualTo("issuanceDeadline");
        assertThat(port.request.ascending()).isFalse();
    }

    @Test
    void theListRefusesWhatTheServerDoesNotAllowBeforeAskingThePort() {
        ViewSequenceContinuity view = service(NOW);

        assertThatThrownBy(() -> view.list(actor, requestId, 0, 201, null, null, null)).isInstanceOf(InvalidCaiRangeValueException.class);
        assertThatThrownBy(() -> view.list(actor, requestId, 0, 0, null, null, null)).isInstanceOf(InvalidCaiRangeValueException.class);
        assertThatThrownBy(() -> view.list(actor, requestId, 0, 10, "cai", null, null)).isInstanceOf(InvalidCaiRangeValueException.class);
        assertThatThrownBy(() -> view.list(actor, requestId, 0, 10, "rangeFrom,sideways", null, null))
                .isInstanceOf(InvalidCaiRangeValueException.class);
        assertThatThrownBy(() -> view.list(actor, requestId, 0, 10, null, "nope", null)).isInstanceOf(InvalidCaiRangeValueException.class);
        assertThatThrownBy(() -> view.list(actor, requestId, 0, 10, null, null, "nope")).isInstanceOf(InvalidCaiRangeValueException.class);
        assertThat(port.institution).as("the port was never asked").isNull();
    }

    @Test
    void aRangeWithNoMissingNumberAsksForNoIntervals() {
        port.missing = 0;

        SequenceContinuityDetail detail = service(NOW).get(actor, requestId, port.rangeId, 0, 50, null);

        assertThat(detail.gapIntervals()).isEmpty();
        assertThat(detail.gapIntervalsTruncated()).isFalse();
        assertThat(port.intervalQueries).isZero();
        assertThat(detail.range().id()).isEqualTo(port.rangeId);
        assertThat(port.request.sortField()).isEqualTo("sequenceNumber");
    }

    @Test
    void theIntervalsAreListedUpToTheBoundAndTheRestIsSaidToBeTruncated() {
        port.missing = 3;
        port.intervals = 3;
        SequenceContinuityDetail few = service(NOW).get(actor, requestId, port.rangeId, 0, 50, null);
        assertThat(few.gapIntervals()).hasSize(3);
        assertThat(few.gapIntervalsTruncated()).isFalse();

        port.intervals = 5000;
        SequenceContinuityDetail many = service(NOW).get(actor, requestId, port.rangeId, 0, 50, null);

        assertThat(port.intervalLimit).as("one more than listed, to know there is more").isEqualTo(ViewSequenceContinuity.MAX_GAP_INTERVALS + 1);
        assertThat(many.gapIntervals()).hasSize(ViewSequenceContinuity.MAX_GAP_INTERVALS);
        assertThat(many.gapIntervalsTruncated()).isTrue();
    }

    @Test
    void exactlyTheBoundIsNotTruncated() {
        port.missing = 3;
        port.intervals = ViewSequenceContinuity.MAX_GAP_INTERVALS;

        SequenceContinuityDetail detail = service(NOW).get(actor, requestId, port.rangeId, 0, 50, null);

        assertThat(detail.gapIntervals()).hasSize(ViewSequenceContinuity.MAX_GAP_INTERVALS);
        assertThat(detail.gapIntervalsTruncated()).isFalse();
    }

    @Test
    void aRangeThatTheInstitutionDoesNotHaveIsAbsent() {
        assertThatThrownBy(() -> service(NOW).get(actor, requestId, UUID.randomUUID(), 0, 50, null))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void theVoidedNumbersRefuseASortOutsideTheAllowList() {
        assertThatThrownBy(() -> service(NOW).get(actor, requestId, port.rangeId, 0, 50, "issuedAt"))
                .isInstanceOf(InvalidCaiRangeValueException.class);
        assertThatThrownBy(() -> service(NOW).get(actor, requestId, port.rangeId, 0, 500, null))
                .isInstanceOf(InvalidCaiRangeValueException.class);
    }
}
