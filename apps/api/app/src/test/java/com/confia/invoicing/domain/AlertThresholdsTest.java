package com.confia.invoicing.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class AlertThresholdsTest {

    @Test
    void theProvisionalDefaultsAreTheOnesOfTheComplianceDocument() {
        AlertThresholds provisional = AlertThresholds.provisional();

        assertThat(provisional.informativePercent()).isEqualTo(70);
        assertThat(provisional.warningPercent()).isEqualTo(85);
        assertThat(provisional.criticalPercent()).isEqualTo(95);
        assertThat(provisional.informativeDays()).isEqualTo(60);
        assertThat(provisional.warningDays()).isEqualTo(30);
        assertThat(provisional.criticalDays()).isEqualTo(15);
    }

    @Test
    void thePercentagesMustRiseStrictlyWithinOneToOneHundredAndTheDaysMustFallStrictlyFromZeroUp() {
        assertThatThrownBy(() -> new AlertThresholds(0, 85, 95, 60, 30, 15))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AlertThresholds(70, 70, 95, 60, 30, 15))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AlertThresholds(70, 85, 101, 60, 30, 15))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AlertThresholds(70, 95, 95, 60, 30, 15))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AlertThresholds(70, 85, 95, 60, 30, 30))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AlertThresholds(70, 85, 95, 30, 30, 15))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AlertThresholds(70, 85, 95, 60, 30, -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new AlertThresholds(1, 2, 100, 3, 2, 0).criticalDays()).isZero();
    }
}
