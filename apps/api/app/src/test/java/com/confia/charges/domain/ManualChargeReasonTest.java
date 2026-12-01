package com.confia.charges.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ManualChargeReasonTest {

    @Test
    void aReasonOfTwentyToFiveHundredCharactersIsKeptStrippedOfItsBorders() {
        assertThat(ManualChargeReason.of("  " + "x".repeat(20) + "  ").text()).isEqualTo("x".repeat(20));
        assertThat(ManualChargeReason.of("x".repeat(500)).length()).isEqualTo(500);
    }

    @Test
    void aReasonShorterLongerBlankMissingOrWithControlCharactersIsRefused() {
        assertThatThrownBy(() -> ManualChargeReason.of("x".repeat(19))).isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> ManualChargeReason.of("x".repeat(501))).isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> ManualChargeReason.of(" ".repeat(30))).isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> ManualChargeReason.of(null)).isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> ManualChargeReason.of("x".repeat(20) + "\n" + "y"))
                .isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> ManualChargeReason.of("x".repeat(20) + "​"))
                .isInstanceOf(InvalidChargesValueException.class);
    }

    @Test
    void anEmojiCountsOnceLikeTheDatabaseCountsIt() {
        assertThat(ManualChargeReason.of("😀".repeat(20)).length()).isEqualTo(20);
        assertThatThrownBy(() -> ManualChargeReason.of("😀".repeat(19)))
                .isInstanceOf(InvalidChargesValueException.class);
    }

    @Test
    void theReasonNeverPrintsItsText() {
        assertThat(ManualChargeReason.of("Texto que nombra a una persona").toString()).doesNotContain("persona")
                .contains("length=30");
    }
}
