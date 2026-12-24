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
        return invoiceIssuedAt(c, institution, range, sequence, payment, OffsetDateTime.now());
    }

    /** The same invoice, with the moment it was issued given (the voiding limits depend on the Honduras day of it). */
    public static Invoice invoiceIssuedAt(Connection c, UUID institution, Range range, long sequence, UUID payment,
            OffsetDateTime issuedAt) throws SQLException {
        takeNumber(c, institution, range, sequence);
        UUID id = UUID.randomUUID();
        UUID charge = UUID.randomUUID();
        Map<String, Object> columns = documentColumns(institution, id, range, sequence, payment, "100.00", "0.00", "15.00");
        columns.put("issued_at", issuedAt);
        insert(c, "invoicing_fiscal_document", columns);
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

    /** What a committed credit note needs in the ledger and in payments (V54, V55): a student, accounts and a student sub-account. */
    public record CreditLedger(UUID student, UUID revenue, UUID receivable, UUID studentAccount) {
    }

    private static UUID derived(UUID institution, String name) {
        return UUID.nameUUIDFromBytes((institution + ":" + name).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /**
     * The student, the revenue and receivable accounts and the sub-account that the credit of a note is posted on, for the tests that
     * commit a credit note and care only about the document (V55 refuses a note without its ledger transaction and its credit). Run it
     * once per institution, as the owner: the rows are the same for every call.
     */
    public static CreditLedger seedCreditLedger(Connection c, UUID institution) throws SQLException {
        CreditLedger ledger = new CreditLedger(derived(institution, "student"), derived(institution, "revenue"),
                derived(institution, "receivable"), derived(institution, "student-account"));
        update(c, "insert into students_student (institution_id, id, student_code, first_name, last_name, birth_date, sex) "
                + "values (?, ?, 'CRED-1', 'Ana', 'Ejemplo', date '2015-01-01', 'F') on conflict do nothing", institution,
                ledger.student());
        update(c, "insert into ledger_account (institution_id, id, code, name, account_type, holds_student_balances) "
                + "values (?, ?, 'CRED-REV', 'Ingresos de prueba', 'INCOME', false) on conflict do nothing", institution,
                ledger.revenue());
        update(c, "insert into ledger_account (institution_id, id, code, name, account_type, holds_student_balances) "
                + "values (?, ?, 'CRED-REC', 'Cuentas por cobrar de prueba', 'ASSET', true) on conflict do nothing", institution,
                ledger.receivable());
        update(c, "insert into ledger_student_account (institution_id, id, student_id, currency) values (?, ?, ?, 'HNL') "
                + "on conflict do nothing", institution, ledger.studentAccount(), ledger.student());
        return ledger;
    }

    /**
     * The CREDIT_NOTE ledger transaction and the credit row of the note, as the use case leaves them, for the amount and the day of
     * the note (both read from its header, which must already be inserted). The connection fixes the institution; the actor is the
     * registrant of the fixtures.
     */
    public static void leaveCredit(Connection c, UUID institution, UUID note) throws SQLException {
        CreditLedger ledger = new CreditLedger(derived(institution, "student"), derived(institution, "revenue"),
                derived(institution, "receivable"), derived(institution, "student-account"));
        UUID transaction = UUID.randomUUID();
        update(c, "select set_config('app.actor_id', ?, true)", CREDIT_NOTE_ISSUER.toString());
        update(c, """
                insert into ledger_transaction (institution_id, id, kind, effective_on, posting_xid, source_module,
                    source_ref_id, idempotency_key, payload_hash, created_by)
                select institution_id, ?, 'CREDIT_NOTE', (issued_at at time zone 'America/Tegucigalpa')::date, 0, 'invoicing',
                    id, ?, ?, ? from invoicing_fiscal_document where institution_id = ? and id = ?
                """, transaction, "test:credit-note:" + transaction, "c".repeat(64), CREDIT_NOTE_ISSUER, institution, note);
        update(c, """
                insert into ledger_entry (institution_id, id, transaction_id, line_number, account_id, student_account_id, side,
                    amount, currency)
                select institution_id, ?, ?, 1, ?, null, 'DEBIT', grand_total, currency
                from invoicing_fiscal_document where institution_id = ? and id = ?
                """, UUID.randomUUID(), transaction, ledger.revenue(), institution, note);
        update(c, """
                insert into ledger_entry (institution_id, id, transaction_id, line_number, account_id, student_account_id, side,
                    amount, currency)
                select institution_id, ?, ?, 2, ?, ?, 'CREDIT', grand_total, currency
                from invoicing_fiscal_document where institution_id = ? and id = ?
                """, UUID.randomUUID(), transaction, ledger.receivable(), ledger.studentAccount(), institution, note);
        update(c, """
                insert into payments_payment (institution_id, id, student_id, method, status, amount, currency, received_on,
                    ledger_transaction_id, registered_by, request_key, request_hash, source_kind, credit_note_id)
                select institution_id, ?, ?, 'CREDIT_NOTE', 'confirmed', grand_total, currency,
                    (issued_at at time zone 'America/Tegucigalpa')::date, ?, ?, ?, ?, 'credit_note', id
                from invoicing_fiscal_document where institution_id = ? and id = ?
                """, UUID.randomUUID(), ledger.student(), transaction, CREDIT_NOTE_ISSUER, "credit-note:" + note, "d".repeat(64),
                institution, note);
    }
}
