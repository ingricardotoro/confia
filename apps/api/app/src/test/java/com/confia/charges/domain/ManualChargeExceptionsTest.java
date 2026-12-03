package com.confia.charges.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.confia.kernel.DomainException;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The stable codes the cut publishes to its clients: each one is the Problem Details code the contract documents. */
class ManualChargeExceptionsTest {

    @Test
    void everyErrorOfTheManualChargesHasItsStablePublishedCode() {
        Map<String, DomainException> errors = Map.of(
                "self-approval-forbidden", new SelfApprovalForbiddenException(),
                "approval-expired", new ApprovalExpiredException(),
                "manual-charge-already-decided", new ManualChargeAlreadyDecidedException(),
                "manual-charge-terms-changed", new ManualChargeTermsChangedException(),
                "manual-charge-tax-unavailable", new ManualChargeTaxUnavailableException(),
                "student-not-enrolled", new StudentNotEnrolledException(),
                "posting-accounts-incomplete", new PostingAccountsIncompleteException());

        errors.forEach((code, error) -> assertThat(error.code()).isEqualTo(code));
        errors.values().forEach(error -> assertThat(error.getMessage()).isNotBlank());
    }
}
