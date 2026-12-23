package com.confia.invoicing;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Raw SQL that the schema tests of the fiscal documents share, written as the owner of the schema (bound by every trigger and by
 * the row-level security of the institution the connection fixed): a range of a type, an invoice of 100.00 + 15.00 of tax with its
 * one line, and a credit note of it with the lines that credit it. The CAI, the codes, the RTN and the hash are inputs of the
 * cases, not real fiscal values.
 */
public final class FiscalDocumentSql {

    public static final UUID REGISTRANT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    public static final UUID APPROVER = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
    public static final UUID INVOICE_ISSUER = UUID.fromString("00000000-0000-0000-0000-00000000e001");
    public static final UUID CREDIT_NOTE_ISSUER = UUID.fromString("00000000-0000-0000-0000-00000000e002");
    public static final LocalDate DEADLINE = LocalDate.of(2099, 12, 31);
    private static final AtomicInteger COMBINATIONS = new AtomicInteger();

    /** A range of one type; the establishment is its own, so no two ranges of a test share a combination. */
    public record Range(UUID id, String type, String establishment, String point, long from, long to) {
    }

    /** An invoice and its one line, as the credit notes that follow refer to them. */
    public record Invoice(UUID id, UUID lineId, UUID chargeId, UUID payment) {
    }

    private FiscalDocumentSql() {
    }

    public static void update(Connection c, String sql, Object... parameters) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                s.setObject(i + 1, parameters[i]);
            }
            s.execute();
        }
    }

    public static void insert(Connection c, String table, Map<String, Object> columns) throws SQLException {
        String names = String.join(", ", columns.keySet());
        String marks = String.join(", ", columns.keySet().stream().map(k -> "?").toList());
        update(c, "insert into " + table + " (" + names + ") values (" + marks + ")", columns.values().toArray());
    }

    /** An active range of the type, unused, activated by the approver, with an establishment of its own. */
    public static Range activeRange(Connection c, UUID institution, String type, long from, long to) throws SQLException {
        return activeRange(c, institution, type, from, to, "E" + COMBINATIONS.incrementAndGet(), "001");
    }

    /** An active range of the type for the establishment and the emission point given (one active range per combination). */
    public static Range activeRange(Connection c, UUID institution, String type, long from, long to, String establishment,
            String point) throws SQLException {
        UUID id = UUID.randomUUID();
        update(c, """
                insert into invoicing_cai_range (institution_id, id, cai, document_type, establishment_code,
                    emission_point_code, range_from, range_to, current_number, authorized_on, issuance_deadline, registered_by)
                values (?, ?, 'ABC-123', ?, ?, ?, ?, ?, ? - 1, date '2026-11-30', ?, ?)
                """, institution, id, type, establishment, point, from, to, from, DEADLINE, REGISTRANT);
        update(c, """
                update invoicing_cai_range set status = 'active', activated_by = ?, activated_at = clock_timestamp()
                 where institution_id = ? and id = ?
                """, APPROVER, institution, id);
        return new Range(id, type, establishment, point, from, to);
    }

    /** The counter of the range moves first, as the issuance does. */
    public static void takeNumber(Connection c, UUID institution, Range range, long number) throws SQLException {
        update(c, "update invoicing_cai_range set current_number = ? where institution_id = ? and id = ?", number,
                institution, range.id());
    }

    public static Map<String, Object> documentColumns(UUID institution, UUID id, Range range, long sequence, UUID payment,
            String subtotal, String discount, String tax) {
        BigDecimal grand = new BigDecimal(subtotal).subtract(new BigDecimal(discount)).add(new BigDecimal(tax));
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("institution_id", institution);
        d.put("id", id);
        d.put("document_type", range.type());
        d.put("cai_range_id", range.id());
        d.put("establishment_code", range.establishment());
        d.put("emission_point_code", range.point());
        d.put("type_code", "invoice".equals(range.type()) ? "01" : "03");
        d.put("sequence_number", sequence);
        d.put("cai", "ABC-123");
        d.put("authorized_from", range.from());
        d.put("authorized_to", range.to());
        d.put("issuance_deadline", DEADLINE);
        d.put("issued_at", OffsetDateTime.now());
        d.put("issuer_name", "Colegio Ejemplo");
        d.put("issuer_rtn", "08011999123456");
        d.put("issuer_address", "Col. Centro");
        d.put("receiver_name", "Maria Perez");
        d.put("receiver_rtn_encrypted", "v1:dek-1:AAAA:BBBB:CCCC");
        d.put("subtotal", new BigDecimal(subtotal));
        d.put("discount_total", new BigDecimal(discount));
        d.put("tax_total", new BigDecimal(tax));
        d.put("grand_total", grand);
        d.put("currency", "HNL");
        d.put("status", "issued");
        d.put("payment_id", payment);
        d.put("content_hash", "b".repeat(64));
        d.put("issued_by", "invoice".equals(range.type()) ? INVOICE_ISSUER : CREDIT_NOTE_ISSUER);
        d.put("request_key", "key-" + UUID.randomUUID());
        d.put("request_hash", "a".repeat(64));
        return d;
    }

    public static Map<String, Object> lineColumns(UUID institution, UUID document, int number, UUID charge, String unitPrice,
            String discount, String tax, String total) {
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("institution_id", institution);
        l.put("id", UUID.randomUUID());
        l.put("document_id", document);
        l.put("line_number", number);
        l.put("charge_id", charge);
        l.put("description", "Tuition 2026-03");
        l.put("quantity", 1);
        l.put("unit_price", new BigDecimal(unitPrice));
        l.put("discount_amount", new BigDecimal(discount));
        l.put("tax_rate_percent", new BigDecimal("15.0000"));
        l.put("tax_amount", new BigDecimal(tax));
        l.put("line_total", new BigDecimal(total));
        l.put("currency", "HNL");
        return l;
    }

    /** An invoice of 100.00 + 15.00 = 115.00 for the payment, with its line (the counter of the range moved to the number). */
    public static Invoice invoice(Connection c, UUID institution, Range range, long sequence, UUID payment)
            throws SQLException {
        takeNumber(c, institution, range, sequence);
        UUID id = UUID.randomUUID();
        UUID charge = UUID.randomUUID();
        insert(c, "invoicing_fiscal_document",
                documentColumns(institution, id, range, sequence, payment, "100.00", "0.00", "15.00"));
        Map<String, Object> line = lineColumns(institution, id, 1, charge, "100.00", "0.00", "15.00", "115.00");
        insert(c, "invoicing_fiscal_document_line", line);
        return new Invoice(id, (UUID) line.get("id"), charge, payment);
    }

    /**
     * The header of a credit note of the invoice (the payment and the currency of the invoice), for these amounts, the counter of
     * the range moved to the number. The lines come after, with {@link #noteLine}.
     */
    public static UUID creditNote(Connection c, UUID institution, Range range, long sequence, Invoice original,
            String subtotal, String discount, String tax) throws SQLException {
        takeNumber(c, institution, range, sequence);
        UUID id = UUID.randomUUID();
        Map<String, Object> note = documentColumns(institution, id, range, sequence, original.payment(), subtotal, discount,
                tax);
        note.put("original_document_id", original.id());
        note.put("credit_reason_code", "amount_error");
        insert(c, "invoicing_fiscal_document", note);
        return id;
    }

    /** One line of a credit note: it credits the line of the invoice, repeating its charge and its rate (read from that line). */
    public static UUID noteLine(Connection c, UUID institution, UUID note, int number, Invoice original, String unitPrice,
            String discount, String tax, String total) throws SQLException {
        Map<String, Object> line = lineColumns(institution, note, number, original.chargeId(), unitPrice, discount, tax, total);
        line.put("original_line_id", original.lineId());
        try (PreparedStatement rate = c.prepareStatement(
                "select tax_rate_percent from invoicing_fiscal_document_line where institution_id = ? and id = ?")) {
            rate.setObject(1, institution);
            rate.setObject(2, original.lineId());
            try (java.sql.ResultSet rows = rate.executeQuery()) {
                rows.next();
                line.put("tax_rate_percent", rows.getBigDecimal(1));
            }
        }
        insert(c, "invoicing_fiscal_document_line", line);
        return (UUID) line.get("id");
    }

    /** The invoice moves to credited, as the use case does with the first note. */
    public static void markCredited(Connection c, UUID institution, Invoice original) throws SQLException {
        update(c, "update invoicing_fiscal_document set status = 'credited' where institution_id = ? and id = ?", institution,
                original.id());
    }
}
