package com.confia.invoicing.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.invoicing.domain.CaiRange;
import com.confia.invoicing.domain.DocumentIssuer;
import com.confia.invoicing.domain.DocumentReceiver;
import com.confia.invoicing.domain.FiscalDocument;
import com.confia.invoicing.domain.InvoiceSourceLine;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.Money;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The SHA-256 of the canonical content of a fiscal document (INV-25): known vectors, determinism and sensitivity. */
class Sha256ContentHasherTest {

    private static final Instant T0 = Instant.parse("2026-12-01T15:00:00Z");
    private static final Instant ISSUED_AT = Instant.parse("2026-12-02T15:00:00Z");
    private static final UUID PAYMENT = UUID.fromString("00000000-0000-0000-0000-00000000b001");
    private static final UUID CHARGE = UUID.fromString("00000000-0000-0000-0000-00000000c001");
    private final Sha256ContentHasher hasher = new Sha256ContentHasher();

    private static FiscalDocument invoice(String receiver, String applied, UUID payment) {
        UUID registrant = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
        CaiRange range = CaiRange.register(UUID.fromString("00000000-0000-0000-0000-00000000a001"), "A1B2C3-D4E5F6",
                "invoice", "001", "002", 1, 1000, LocalDate.of(2026, 11, 30), LocalDate.of(2027, 11, 30), registrant, T0)
                .activate(UUID.fromString("00000000-0000-0000-0000-0000000000b2"), LocalDate.of(2026, 12, 2), T0);
        Money amount = Money.of(applied, CurrencyCode.HNL);
        Money zero = Money.zero(CurrencyCode.HNL);
        return FiscalDocument.issue(UUID.fromString("00000000-0000-0000-0000-00000000d001"),
                range.allocate(LocalDate.of(2026, 12, 2), ISSUED_AT),
                new DocumentIssuer("Colegio Ejemplo", "08011999123456", "Col. Centro"),
                new DocumentReceiver(receiver, null), payment,
                List.of(new InvoiceSourceLine(CHARGE, "Tuition", amount, amount, zero, zero, null)),
                UUID.fromString("00000000-0000-0000-0000-00000000e001"), ISSUED_AT);
    }

    @Test
    void matchesTheKnownSha256VectorsAsLowercaseHex() {
        assertThat(hasher.sha256Hex("")).isEqualTo("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855");
        assertThat(hasher.sha256Hex("abc")).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(hasher.sha256Hex("ñ")).matches("[0-9a-f]{64}");
    }

    @Test
    void theSameDocumentAlwaysGivesTheSameHash() {
        String first = hasher.sha256Hex(invoice("Maria Perez", "100.00", PAYMENT).canonicalContent());
        String second = hasher.sha256Hex(invoice("Maria Perez", "100.00", PAYMENT).canonicalContent());

        assertThat(first).isEqualTo(second).matches("[0-9a-f]{64}");
    }

    @Test
    void anyChangeOfTheContentChangesTheHash() {
        String base = hasher.sha256Hex(invoice("Maria Perez", "100.00", PAYMENT).canonicalContent());

        assertThat(hasher.sha256Hex(invoice("Maria Perea", "100.00", PAYMENT).canonicalContent())).isNotEqualTo(base);
        assertThat(hasher.sha256Hex(invoice("Maria Perez", "100.01", PAYMENT).canonicalContent())).isNotEqualTo(base);
        assertThat(hasher.sha256Hex(invoice("Maria Perez", "100.00", UUID.randomUUID()).canonicalContent()))
                .isNotEqualTo(base);
    }

    @Test
    void aMissingContentIsAProgrammingError() {
        assertThatThrownBy(() -> hasher.sha256Hex(null)).isInstanceOf(NullPointerException.class);
    }
}
