package com.confia.invoicing.domain;

import com.confia.kernel.CurrencyMismatchException;
import com.confia.kernel.Money;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * The ledger entries of a credit note (docs/cortes/invoicing-credit-notes.md, "Libro mayor"), PROVISIONAL like every fiscal value of
 * the note (risk R02): debit the revenue for the base credited, credit the benefits for the discount credited, debit the tax payable
 * for the tax credited and credit the receivable of the student for the total credited. They balance because a line total is its base
 * less its discount plus its tax.
 *
 * <p>The accounts are those of the posting each credited charge made when it accrued ({@link OriginalChargePosting}), never the map
 * in force now. Per charge, what the notes credit never exceeds what that posting recorded: the base against the revenue, the
 * discount against the benefit and the tax against the tax payable, counting what earlier notes of any invoice already credited
 * ({@link PreviouslyCredited}). A note credits ONE student: the one of every posting it names.
 *
 * <p>Charges that posted to the same account share one entry per account and side, so the transaction stays small. The plan only
 * describes what to post: the ledger checks balance, accounts and idempotency again, and the database at commit.
 */
public final class CreditNoteLedgerPlan {

    /** Which side of the transaction an entry is on. */
    public enum Side { DEBIT, CREDIT }

    /** One entry: an account, the student when it is the receivable, a side and an amount above zero. */
    public record Entry(UUID accountId, UUID studentId, Side side, Money amount) {

        public Entry {
            Objects.requireNonNull(accountId, "accountId");
            Objects.requireNonNull(side, "side");
            Objects.requireNonNull(amount, "amount");
        }
    }

    private final UUID studentId;
    private final Money total;
    private final List<Entry> entries;

    private CreditNoteLedgerPlan(UUID studentId, Money total, List<Entry> entries) {
        this.studentId = studentId;
        this.total = total;
        this.entries = List.copyOf(entries);
    }

    /**
     * @param postings the posting of each charge the note credits, by charge
     * @param previous what earlier notes credited of each charge; a charge that is absent was never credited
     * @throws InvalidFiscalDocumentException when a charge of the note has no posting
     * @throws CreditNoteStudentsDifferException when the postings are of more than one student
     * @throws CreditNoteExceedsChargePostingException when a charge would be credited above what its posting recorded
     * @throws CurrencyMismatchException when a posting is not in the currency of the note
     */
    public static CreditNoteLedgerPlan of(CreditNote note, Map<UUID, OriginalChargePosting> postings,
            Map<UUID, PreviouslyCredited> previous) {
        Objects.requireNonNull(note, "note");
        Objects.requireNonNull(postings, "postings");
        Objects.requireNonNull(previous, "previous");
        Money zero = Money.zero(note.currency());
        Map<UUID, Money[]> byCharge = new LinkedHashMap<>();
        for (CreditNoteLine credited : note.lines()) {
            FiscalDocumentLine line = credited.line();
            Money[] sums = byCharge.computeIfAbsent(line.chargeId(), charge -> new Money[] {zero, zero, zero, zero});
            sums[0] = sums[0].add(line.unitPrice().multiply(line.quantity()));
            sums[1] = sums[1].add(line.discountAmount());
            sums[2] = sums[2].add(line.taxAmount());
            sums[3] = sums[3].add(line.lineTotal());
        }
        UUID student = null;
        // Insertion order is fixed by the lines of the note: the same note always plans the same entries in the same order.
        Map<String, Entry> merged = new LinkedHashMap<>();
        for (Map.Entry<UUID, Money[]> charge : byCharge.entrySet()) {
            OriginalChargePosting posting = postings.get(charge.getKey());
            if (posting == null) {
                throw new InvalidFiscalDocumentException();
            }
            if (posting.revenue().currency() != note.currency()) {
                throw new CurrencyMismatchException(note.currency(), posting.revenue().currency());
            }
            if (student != null && !student.equals(posting.studentId())) {
                throw new CreditNoteStudentsDifferException();
            }
            student = posting.studentId();
            PreviouslyCredited earlier = previous.getOrDefault(charge.getKey(), PreviouslyCredited.none(note.currency()));
            Money base = charge.getValue()[0];
            Money discount = charge.getValue()[1];
            Money tax = charge.getValue()[2];
            if (earlier.base().add(base).isGreaterThan(posting.revenue())
                    || earlier.discount().add(discount).isGreaterThan(posting.benefits())
                    || earlier.tax().add(tax).isGreaterThan(posting.tax())) {
                throw new CreditNoteExceedsChargePostingException();
            }
            merge(merged, posting.revenueAccountId(), null, Side.DEBIT, base);
            merge(merged, posting.benefitsAccountId(), null, Side.CREDIT, discount);
            merge(merged, posting.taxAccountId(), null, Side.DEBIT, tax);
            merge(merged, posting.receivableAccountId(), posting.studentId(), Side.CREDIT, charge.getValue()[3]);
        }
        if (student == null) {
            throw new InvalidFiscalDocumentException();
        }
        return new CreditNoteLedgerPlan(student, note.grandTotal(), new ArrayList<>(merged.values()));
    }

    /** Adds an amount above zero to the entry of its account and side; an amount of zero is never an entry. */
    private static void merge(Map<String, Entry> merged, UUID account, UUID student, Side side, Money amount) {
        if (!amount.isPositive()) {
            return;
        }
        String key = account + "|" + side;
        Entry existing = merged.get(key);
        merged.put(key, existing == null ? new Entry(account, student, side, amount)
                : new Entry(account, student, side, existing.amount().add(amount)));
    }

    /** The student whose receivable the note credits, the one of every posting it mirrors. */
    public UUID studentId() {
        return studentId;
    }

    /** The total the note credits: the credit it leaves to the student. */
    public Money total() {
        return total;
    }

    /** The entries to post, debits and credits that balance. */
    public List<Entry> entries() {
        return entries;
    }
}
