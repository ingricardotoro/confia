package com.confia.charges.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.confia.kernel.DomainException;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The stable codes the cut of the adjustments publishes to its clients: each one is the Problem Details code the contract documents. */
class AdjustmentExceptionsTest {

    @Test
    void everyErrorOfTheAdjustmentsHasItsStablePublishedCode() {
        Map<String, DomainException> errors = Map.of(
                "adjustment-exceeds-balance", new AdjustmentExceedsBalanceException(),
                "charge-not-adjustable", new ChargeNotAdjustableException(),
                "adjustment-already-decided", new AdjustmentAlreadyDecidedException(),
                "charge-has-adjustments", new ChargeHasAdjustmentsException());

        errors.forEach((code, error) -> assertThat(error.code()).isEqualTo(code));
        errors.values().forEach(error -> assertThat(error.getMessage()).isNotBlank());
    }
}
