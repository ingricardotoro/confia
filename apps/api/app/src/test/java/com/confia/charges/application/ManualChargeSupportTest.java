package com.confia.charges.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.charges.domain.IdempotencyKeyRequiredException;
import com.confia.charges.domain.InvalidChargesValueException;
import org.junit.jupiter.api.Test;

class ManualChargeSupportTest {

    @Test
    void aKeyIsOneToOneHundredTwentyEightVisibleCharacters() {
        assertThat(ManualChargeSupport.key("k")).isEqualTo("k");
        assertThat(ManualChargeSupport.key("k".repeat(128))).hasSize(128);
        assertThatThrownBy(() -> ManualChargeSupport.key("k".repeat(129))).isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> ManualChargeSupport.key("has space")).isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> ManualChargeSupport.key("tab\there")).isInstanceOf(InvalidChargesValueException.class);
    }

    @Test
    void aMissingOrBlankKeyIsNotAKey() {
        assertThatThrownBy(() -> ManualChargeSupport.key(null)).isInstanceOf(IdempotencyKeyRequiredException.class);
        assertThatThrownBy(() -> ManualChargeSupport.key("")).isInstanceOf(IdempotencyKeyRequiredException.class);
        assertThatThrownBy(() -> ManualChargeSupport.key("   ")).isInstanceOf(IdempotencyKeyRequiredException.class);
    }

    @Test
    void theHashIsSixtyFourLowercaseHexCharactersOfTheOrderedParts() {
        String hash = ManualChargeSupport.hashOf("a", "b");

        assertThat(hash).matches("^[0-9a-f]{64}$");
        assertThat(ManualChargeSupport.hashOf("a", "b")).isEqualTo(hash);
        assertThat(ManualChargeSupport.hashOf("b", "a")).isNotEqualTo(hash);
        assertThat(ManualChargeSupport.sha256Hex("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void theFilterAndTheSortAreClosedSets() {
        assertThat(ManualChargeFilter.none().statusOrNull()).isNull();
        assertThat(new ManualChargeFilter("EXPIRED", null).statusOrNull().name()).isEqualTo("EXPIRED");
        assertThatThrownBy(() -> new ManualChargeFilter("expired", null)).isInstanceOf(InvalidChargesValueException.class);
        assertThat(ManualChargeFilter.SORT_FIELDS).containsExactlyInAnyOrder("requestedAt", "dueOn", "total");
    }
}
