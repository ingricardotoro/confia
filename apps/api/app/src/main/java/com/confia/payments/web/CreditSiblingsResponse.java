package com.confia.payments.web;

import com.confia.payments.application.ViewCreditSiblings.SiblingView;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;
import java.util.UUID;

/**
 * The siblings of a student, the students that share a guardian with a current link, with what each one owes per currency. Only the
 * currencies in which a sibling owes something are listed; every amount is rounded by the server to the minor unit. The names are those
 * of the registry and never reach a log through {@code toString}.
 */
@Schema(name = "CreditSiblings")
public record CreditSiblingsResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID studentId,
        @Schema(requiredMode = RequiredMode.REQUIRED) List<Sibling> siblings) {

    static CreditSiblingsResponse of(UUID studentId, List<SiblingView> siblings) {
        return new CreditSiblingsResponse(studentId, siblings.stream().map(Sibling::of).toList());
    }

    @Override
    public String toString() {
        return "CreditSiblingsResponse[studentId=" + studentId + "]";
    }

    /** One sibling and what it owes. */
    @Schema(name = "CreditSibling")
    public record Sibling(
            @Schema(requiredMode = RequiredMode.REQUIRED) UUID studentId,
            @Schema(requiredMode = RequiredMode.REQUIRED) String studentCode,
            @Schema(requiredMode = RequiredMode.REQUIRED) String firstName,
            @Schema(requiredMode = RequiredMode.REQUIRED) String lastName,
            @Schema(requiredMode = RequiredMode.REQUIRED, description = "Only the currencies in which the sibling owes something")
            List<Debt> debts) {

        static Sibling of(SiblingView view) {
            return new Sibling(view.studentId(), view.studentCode(), view.firstName(), view.lastName(),
                    view.debts().stream().map(debt -> new Debt(debt.currency().name(), PaymentMoney.of(debt.owed()))).toList());
        }

        @Override
        public String toString() {
            return "Sibling[studentId=" + studentId + "]";
        }
    }

    /** What a sibling owes in one currency: what is pending on its open charges. */
    @Schema(name = "CreditSiblingDebt")
    public record Debt(
            @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"HNL", "USD"}) String currency,
            @Schema(requiredMode = RequiredMode.REQUIRED) PaymentMoney owed) {
    }
}
