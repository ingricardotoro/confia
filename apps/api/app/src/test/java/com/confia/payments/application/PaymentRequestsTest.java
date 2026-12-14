package com.confia.payments.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** The calendar day of an instant is the institution's (America/Tegucigalpa, six hours behind UTC, no daylight saving). */
class PaymentRequestsTest {

    @Test
    void anInstantBeforeSixInTheMorningUtcBelongsToThePreviousInstitutionDay() {
        assertThat(PaymentRequests.dayOf(Instant.parse("2027-03-01T05:59:59.999999Z"))).isEqualTo(LocalDate.of(2027, 2, 28));
    }

    @Test
    void anInstantFromSixInTheMorningUtcBelongsToTheSameInstitutionDay() {
        assertThat(PaymentRequests.dayOf(Instant.parse("2027-03-01T06:00:00Z"))).isEqualTo(LocalDate.of(2027, 3, 1));
    }
}
