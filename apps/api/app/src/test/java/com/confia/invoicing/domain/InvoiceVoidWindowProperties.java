package com.confia.invoicing.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.LongRange;

/**
 * For any invoice and any moment, the request is accepted exactly when it falls on the Honduras calendar day of the issuance, and
 * a decision exactly when it is within 72 hours of the request (and, for an approval, on that day too). The reference is
 * computed apart from the code under test: Honduras is UTC-6 with no daylight saving, so its day is the floor of the seconds since
 * the epoch minus six hours over 86400.
 */
class InvoiceVoidWindowProperties {

    private static final UUID INVOICE = UUID.randomUUID();
    private static final UUID ISSUER = UUID.randomUUID();
    private static final UUID REQUESTER = UUID.randomUUID();
    private static final UUID DECIDER = UUID.randomUUID();
    private static final String TEXT = "A text that is long enough to be accepted";

    private static long hondurasDay(Instant instant) {
        return Math.floorDiv(instant.getEpochSecond() - 6 * 3600L, 86_400L);
    }

    private static VoidableInvoice invoiceIssuedAt(Instant issuedAt) {
        return new VoidableInvoice(INVOICE, FiscalDocumentType.INVOICE, FiscalDocumentStatus.ISSUED, ISSUER, issuedAt, false);
    }

    @Property(tries = 600, seed = "20261223")
    void aRequestIsAcceptedExactlyOnTheDayOfTheIssuance(
            @ForAll @LongRange(min = 1_700_000_000L, max = 2_000_000_000L) long issuedSeconds,
            @ForAll @LongRange(min = -100_000L, max = 200_000L) long offsetSeconds) {
        Instant issuedAt = Instant.ofEpochSecond(issuedSeconds);
        Instant requestedAt = issuedAt.plusSeconds(offsetSeconds);
        boolean inTime = offsetSeconds >= 0 && hondurasDay(requestedAt) == hondurasDay(issuedAt);

        boolean accepted;
        try {
            InvoiceVoidRequest.open(UUID.randomUUID(), invoiceIssuedAt(issuedAt), InvoiceVoidReason.OTHER, TEXT, REQUESTER,
                    requestedAt, List.of());
            accepted = true;
        } catch (InvoiceVoidWindowClosedException e) {
            accepted = false;
        }

        assertThat(accepted).isEqualTo(inTime);
    }

    @Property(tries = 600, seed = "20261224")
    void aRejectionIsAcceptedExactlyWithinSeventyTwoHoursOfTheRequest(
            @ForAll @LongRange(min = 1_700_000_000L, max = 2_000_000_000L) long requestedSeconds,
            @ForAll @LongRange(min = 0L, max = 400_000L) long afterSeconds, @ForAll @LongRange(min = 0, max = 999_999) long micros) {
        Instant requestedAt = Instant.ofEpochSecond(requestedSeconds);
        InvoiceVoidRequest request = InvoiceVoidRequest.rehydrate(UUID.randomUUID(), INVOICE, InvoiceVoidReason.OTHER, TEXT,
                REQUESTER, requestedAt, null);
        Instant decidedAt = requestedAt.plusSeconds(afterSeconds).plusNanos(micros * 1_000);
        boolean inTime = Duration.between(requestedAt, decidedAt).compareTo(Duration.ofHours(72)) <= 0;

        boolean accepted;
        try {
            request.reject(UUID.randomUUID(), invoiceIssuedAt(requestedAt), DECIDER, decidedAt);
            accepted = true;
        } catch (InvoiceVoidRequestExpiredException e) {
            accepted = false;
        }

        assertThat(accepted).isEqualTo(inTime);
        assertThat(request.isPending(decidedAt)).isEqualTo(inTime);
    }
}
