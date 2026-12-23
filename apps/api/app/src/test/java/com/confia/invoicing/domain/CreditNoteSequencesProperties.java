package com.confia.invoicing.domain;

import static com.confia.invoicing.domain.CreditNoteFixtures.hnl;
import static com.confia.invoicing.domain.CreditNoteFixtures.invoice;
import static com.confia.invoicing.domain.CreditNoteFixtures.lineA;
import static com.confia.invoicing.domain.CreditNoteFixtures.lineB;
import static com.confia.invoicing.domain.CreditNoteFixtures.lineC;
import static com.confia.invoicing.domain.CreditNoteFixtures.lineD;
import static com.confia.invoicing.domain.CreditNoteFixtures.note;
import static org.assertj.core.api.Assertions.assertThat;

import com.confia.kernel.Money;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;

/**
 * Random sequences of partial credit notes over lines with tax, discount, no tax and a tax that never divides, with a fixed seed.
 * What the database refuses at commit (V53: what the notes credit of a line, of its tax, of its discount and of its base never
 * exceeds the line, and a line has a base above zero) is never produced, a request within what is left is never refused, and the
 * note that credits what is left of every line always closes the invoice with the lines adding up exactly (INV-29, INV-30).
 * The fiscal values are PROVISIONAL (risk R02).
 */
class CreditNoteSequencesProperties {

    @Property(tries = 400, seed = "20261222")
    void noSequenceOfPartialNotesBreaksALineAndTheLastNoteClosesTheInvoiceExactly(
            @ForAll @Size(min = 1, max = 25) List<@IntRange(min = 0, max = 100_000) Integer> draws,
            @ForAll @Size(min = 1, max = 25) List<@IntRange(min = 0, max = 3) Integer> lineChoices,
            @ForAll @IntRange(min = 0, max = 15) int extraMask) {
        List<CreditableLine> state = new ArrayList<>(List.of(lineA(), lineB(), lineC(), lineD()));
        for (int step = 0; step < Math.min(draws.size(), lineChoices.size()); step++) {
            // One to four lines per note: the chosen one and the ones the mask adds.
            List<CreditRequestLine> asked = new ArrayList<>();
            for (int index = 0; index < 4; index++) {
                boolean chosen = index == lineChoices.get(step) || ((extraMask >> index) & 1) == 1 && step % 2 == 0;
                CreditableLine line = state.get(index);
                long left = cents(line.remainingTotal());
                if (chosen && left > 0) {
                    long cents = 1 + (draws.get(step) * 7919L + index * 104_729L) % left;
                    asked.add(new CreditRequestLine(line.lineId(), cents(cents)));
                }
            }
            if (asked.isEmpty()) {
                continue;
            }
            List<CreditableLine> snapshot = state;
            CreditNote note;
            try {
                note = note(invoice(state.toArray(new CreditableLine[0])), asked.toArray(new CreditRequestLine[0]));
            } catch (CreditNoteExceedsUncreditedException refused) {
                // Only a line with almost no base left (a cent) cannot take a partial note; it can still be closed.
                assertThat(asked.stream().anyMatch(request -> snapshot.stream().anyMatch(line -> line.lineId().equals(request.lineId())
                        && line.remainingBase().isLessThan(hnl("0.02"))))).isTrue();
                continue;
            }
            assertSound(note, state);
            state = after(state, note);
        }
        // The note of everything that is left.
        List<CreditRequestLine> rest = new ArrayList<>();
        for (CreditableLine line : state) {
            if (line.remainingTotal().isPositive()) {
                rest.add(new CreditRequestLine(line.lineId(), line.remainingTotal()));
            }
        }
        if (!rest.isEmpty()) {
            CreditNote closing = note(invoice(state.toArray(new CreditableLine[0])), rest.toArray(new CreditRequestLine[0]));
            assertSound(closing, state);
            assertThat(closing.completesInvoice()).isTrue();
            state = after(state, closing);
        }
        for (CreditableLine line : state) {
            assertThat(line.creditedTotal()).isEqualTo(line.line().lineTotal());
            assertThat(line.creditedTax()).isEqualTo(line.line().taxAmount());
            assertThat(line.creditedDiscount()).isEqualTo(line.line().discountAmount());
        }
    }

    private static void assertSound(CreditNote note, List<CreditableLine> before) {
        Money total = Money.zero(note.currency());
        Money tax = Money.zero(note.currency());
        Money discount = Money.zero(note.currency());
        Money base = Money.zero(note.currency());
        for (CreditNoteLine credited : note.lines()) {
            CreditableLine line = before.stream().filter(l -> l.lineId().equals(credited.originalLineId())).findFirst().orElseThrow();
            FiscalDocumentLine content = credited.line();
            Money lineBase = content.unitPrice().multiply(content.quantity());
            Money remainingBase = line.remainingTotal().subtract(line.remainingTax()).add(line.remainingDiscount());
            assertThat(content.lineTotal().isGreaterThan(line.remainingTotal())).isFalse();
            assertThat(content.taxAmount().isGreaterThan(line.remainingTax())).isFalse();
            assertThat(content.discountAmount().isGreaterThan(line.remainingDiscount())).isFalse();
            assertThat(lineBase.isGreaterThan(remainingBase)).isFalse();
            assertThat(lineBase.isPositive()).isTrue();
            assertThat(content.taxAmount().isNegative() || content.discountAmount().isNegative()).isFalse();
            total = total.add(content.lineTotal());
            tax = tax.add(content.taxAmount());
            discount = discount.add(content.discountAmount());
            base = base.add(lineBase);
        }
        assertThat(note.grandTotal()).isEqualTo(total);
        assertThat(note.taxTotal()).isEqualTo(tax);
        assertThat(note.discountTotal()).isEqualTo(discount);
        assertThat(note.subtotal()).isEqualTo(base);
    }

    private static List<CreditableLine> after(List<CreditableLine> state, CreditNote note) {
        List<CreditableLine> next = new ArrayList<>();
        for (CreditableLine line : state) {
            CreditableLine updated = line;
            for (CreditNoteLine credited : note.lines()) {
                if (credited.originalLineId().equals(line.lineId())) {
                    updated = line.after(credited);
                }
            }
            next.add(updated);
        }
        return next;
    }

    private static long cents(Money amount) {
        return amount.amount().movePointRight(2).longValueExact();
    }

    private static Money cents(long cents) {
        return hnl(BigDecimal.valueOf(cents, 2).toPlainString());
    }
}
