package com.confia.payments.web;

import com.confia.payments.application.CreditViews.CurrencyCredit;
import com.confia.payments.application.CreditViews.StudentCredit;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;
import java.util.UUID;

/**
 * The credit balance of a student that can be applied, as the API answers it: one entry for each currency in which the student has
 * some, none when it has none. Every amount is rounded by the server to the minor unit of its currency.
 */
@Schema(name = "StudentCredit")
public record CreditResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID studentId,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "Only the currencies in which the student has credit") List<Currency> credits) {

    static CreditResponse of(StudentCredit credit) {
        return new CreditResponse(credit.studentId(), credit.credits().stream().map(Currency::of).toList());
    }

    /** The credit of one currency. */
    @Schema(name = "CurrencyCredit")
    public record Currency(
            @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"HNL", "USD"}) String currency,
            @Schema(requiredMode = RequiredMode.REQUIRED,
                    description = "What the confirmed payments of the student left after their allocations") PaymentMoney available,
            @Schema(requiredMode = RequiredMode.REQUIRED,
                    description = "How much of it the open charges can receive now; zero when there is no open charge") PaymentMoney applicable,
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "What would stay as credit after applying") PaymentMoney remaining,
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "Which payment would pay which charge, oldest first")
            List<CreditLineResponse> preview) {

        static Currency of(CurrencyCredit credit) {
            return new Currency(credit.currency().name(), PaymentMoney.of(credit.available()),
                    PaymentMoney.of(credit.applicable()), PaymentMoney.of(credit.remaining()),
                    credit.preview().stream().map(CreditLineResponse::of).toList());
        }
    }
}
