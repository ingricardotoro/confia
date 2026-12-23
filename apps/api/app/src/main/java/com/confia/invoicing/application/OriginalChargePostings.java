package com.confia.invoicing.application;

import com.confia.invoicing.domain.OriginalChargePosting;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.ledger.application.api.LedgerAccountDirectory;
import com.confia.ledger.application.api.LedgerAccountDirectory.LedgerAccountRef;
import com.confia.ledger.application.api.LedgerIntegrityApi;
import com.confia.ledger.application.api.LedgerIntegrityApi.PostedEntry;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Reads what the ledger transaction of each charge recorded when it accrued and turns it into the plain facts a credit note mirrors
 * ({@link OriginalChargePosting}). A charge posts one shape (docs/cortes/charges-accrual.md): it debits the receivable of the student
 * (the one entry that names a student), credits the revenue for the gross base, debits the benefits account for the discount and
 * credits the tax payable for the tax. The entries carry no label, so the account says what each one is: a credit to an {@code
 * INCOME} account is the revenue, a credit to a {@code LIABILITY} account is the tax payable, a debit to an account of no student is
 * the benefit. Anything else is a posting this rule does not know and is refused as a broken record, never guessed at.
 *
 * <p>It reads and decides nothing: the arithmetic and the caps are those of {@code CreditNoteLedgerPlan}.
 */
final class OriginalChargePostings {

    static final String SOURCE_MODULE = "charges";
    static final String KIND = "CHARGE";

    private OriginalChargePostings() {
    }

    /** The posting of each charge that has one with a receivable entry; a charge with none is absent. */
    static Map<UUID, OriginalChargePosting> of(InstitutionId institution, Collection<UUID> chargeIds,
            LedgerIntegrityApi ledger, LedgerAccountDirectory accounts) {
        List<PostedEntry> entries = ledger.entriesOfSources(institution, SOURCE_MODULE, KIND, chargeIds);
        Set<UUID> accountIds = new LinkedHashSet<>();
        entries.forEach(entry -> accountIds.add(entry.accountId()));
        Map<UUID, LedgerAccountRef> types = accountIds.isEmpty() ? Map.of() : accounts.find(institution, accountIds);
        Map<UUID, List<PostedEntry>> byCharge = new LinkedHashMap<>();
        for (PostedEntry entry : entries) {
            byCharge.computeIfAbsent(entry.sourceRefId(), charge -> new java.util.ArrayList<>()).add(entry);
        }
        Map<UUID, OriginalChargePosting> postings = new HashMap<>();
        byCharge.forEach((charge, posted) -> postingOf(charge, posted, types).ifPresent(p -> postings.put(charge, p)));
        return postings;
    }

    private static java.util.Optional<OriginalChargePosting> postingOf(UUID charge, List<PostedEntry> posted,
            Map<UUID, LedgerAccountRef> types) {
        UUID student = null;
        UUID receivable = null;
        UUID revenueAccount = null;
        UUID benefitsAccount = null;
        UUID taxAccount = null;
        Money revenue = null;
        Money benefits = null;
        Money tax = null;
        for (PostedEntry entry : posted) {
            if (entry.studentId() != null) {
                if (!entry.debit()) {
                    throw broken();
                }
                student = entry.studentId();
                receivable = entry.accountId();
                continue;
            }
            LedgerAccountRef account = types.get(entry.accountId());
            if (account == null) {
                throw broken();
            }
            if (entry.debit()) {
                benefitsAccount = entry.accountId();
                benefits = add(benefits, entry.amount());
            } else if ("INCOME".equals(account.type())) {
                revenueAccount = entry.accountId();
                revenue = add(revenue, entry.amount());
            } else if ("LIABILITY".equals(account.type())) {
                taxAccount = entry.accountId();
                tax = add(tax, entry.amount());
            } else {
                throw broken();
            }
        }
        if (student == null || revenue == null) {
            // No receivable entry means the charge was worth nothing: there is nothing to credit. No revenue is a broken record.
            if (student == null && revenue != null) {
                return java.util.Optional.empty();
            }
            throw broken();
        }
        Money zero = Money.zero(revenue.currency());
        return java.util.Optional.of(new OriginalChargePosting(charge, student, receivable, revenueAccount, revenue,
                benefitsAccount, benefits == null ? zero : benefits, taxAccount, tax == null ? zero : tax));
    }

    private static Money add(Money sum, Money amount) {
        return sum == null ? amount : sum.add(amount);
    }

    private static IllegalStateException broken() {
        return new IllegalStateException("the ledger posting of a charge has a shape a credit note cannot mirror");
    }
}
