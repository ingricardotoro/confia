package com.confia.invoicing;

import static com.confia.invoicing.FiscalDocumentSql.activeRange;
import static com.confia.invoicing.FiscalDocumentSql.creditNote;
import static com.confia.invoicing.FiscalDocumentSql.insert;
import static com.confia.invoicing.FiscalDocumentSql.invoiceIssuedAt;
import static com.confia.invoicing.FiscalDocumentSql.markCredited;
import static com.confia.invoicing.FiscalDocumentSql.noteLine;
import static com.confia.invoicing.FiscalDocumentSql.update;
import static org.assertj.core.api.Assertions.assertThat;

import com.confia.invoicing.FiscalDocumentSql.Invoice;
import com.confia.invoicing.FiscalDocumentSql.Range;
import com.confia.support.CommittingPostgresIntegrationTest;
import com.confia.support.SharedPostgresContainer;
import com.confia.support.StaffRoleFixtures;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * The voiding of an invoice in the database (V56, docs/cortes/invoicing-invoice-voids.md) against a real PostgreSQL: the request and
 * its insert-only decision, the move of the invoice to {@code voided} only with the approval written by the same transaction, the
 * segregation of the people, the day of Honduras and the 72 hours, one pending request per invoice, the credit note refused on a
 * voided invoice, the payment that a voided invoice frees, the row-level security, the privileges and two races. The reasons, the day
 * limit and the rest are PROVISIONAL values pending the accountant (risk R02). Rejections run as {@code confia_owner}, which holds
 * every privilege, so what refuses the row is the constraint or the trigger under test.
 */
class InvoicingInvoiceVoidSchemaIT extends CommittingPostgresIntegrationTest {

    private static final UUID REQUESTER = UUID.fromString("00000000-0000-0000-0000-00000000c001");
    private static final UUID DECIDER = UUID.fromString("00000000-0000-0000-0000-00000000c002");
    private static final UUID OTHER_DECIDER = UUID.fromString("00000000-0000-0000-0000-00000000c003");
    private static final String REASON_TEXT = "The name of the receiver was typed wrong";
    private static final String EMOJI = new String(Character.toChars(0x1F600));

    private interface SqlAction {
        void run() throws SQLException;
    }

    /** An institution with a range of invoices, a range of notes and one invoice issued two seconds ago (number 1). */
    private record Setup(UUID institution, Range invoices, Range notes, Invoice invoice) {
    }

    private static SQLException rejected(Connection connection, SqlAction statement) throws SQLException {
        Savepoint before = connection.setSavepoint();
        try {
            statement.run();
        } catch (SQLException e) {
            connection.rollback(before);
            return e;
        }
        throw new AssertionError("the database accepted a statement it had to refuse");
    }

    private static void assertRefused(Connection c, String sqlState, String text, SqlAction statement) throws SQLException {
        SQLException e = rejected(c, statement);
        assertThat(e.getSQLState()).isEqualTo(sqlState);
        assertThat(e.getMessage()).contains(text);
    }

    /** Runs the statement, which must be accepted, and takes it back so the next case starts from the same state. */
    private static void assertAccepted(Connection c, SqlAction statement) throws SQLException {
        Savepoint before = c.setSavepoint();
        statement.run();
        c.rollback(before);
    }

    private static long count(Connection c, String sql) throws SQLException {
        try (ResultSet rows = c.createStatement().executeQuery(sql)) {
            rows.next();
            return rows.getLong(1);
        }
    }

    private static String textOf(Connection c, String sql) throws SQLException {
        try (ResultSet rows = c.createStatement().executeQuery(sql)) {
            rows.next();
            return rows.getString(1);
        }
    }

    private static void prove(Connection c) throws SQLException {
        update(c, "set constraints all immediate");
    }

    private static void actor(Connection c, UUID account) throws SQLException {
        update(c, "select set_config('app.actor_id', ?, true)", account.toString());
    }

    /**
     * A moment of the current day of Honduras just before now: two seconds back, but never before the day's midnight (06:00 UTC), so a
     * run that crosses that midnight does not issue the invoice on the previous day and see its approval refused by the day limit.
     */
    private static OffsetDateTime justNow() {
        OffsetDateTime now = OffsetDateTime.now(java.time.ZoneOffset.UTC);
        OffsetDateTime hondurasMidnight = now.minusHours(6).toLocalDate().atStartOfDay().atOffset(java.time.ZoneOffset.UTC)
                .plusHours(6);
        OffsetDateTime twoSecondsBack = now.minusSeconds(2);
        return twoSecondsBack.isBefore(hondurasMidnight) ? hondurasMidnight : twoSecondsBack;
    }

    private static Setup setup(Connection owner, UUID institution) throws SQLException {
        FiscalDocumentSql.seedCreditLedger(owner, institution);
        Range invoices = activeRange(owner, institution, "invoice", 1, 1000);
        Range notes = activeRange(owner, institution, "credit_note", 1, 1000, invoices.establishment(), invoices.point());
        return new Setup(institution, invoices, notes,
                invoiceIssuedAt(owner, institution, invoices, 1, UUID.randomUUID(), justNow()));
    }

    private static Map<String, Object> requestColumns(UUID institution, UUID id, UUID document, UUID by) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("institution_id", institution);
        r.put("id", id);
        r.put("document_id", document);
        r.put("reason_code", "receiver_data_error");
        r.put("reason_text", REASON_TEXT);
        r.put("requested_by", by);
        r.put("request_key", "req-" + UUID.randomUUID());
        r.put("request_hash", "a".repeat(64));
        return r;
    }

    private static Map<String, Object> decisionColumns(UUID institution, UUID request, String decision, UUID by) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("institution_id", institution);
        d.put("id", UUID.randomUUID());
        d.put("request_id", request);
        d.put("decision", decision);
        d.put("decided_by", by);
        d.put("request_key", "dec-" + UUID.randomUUID());
        d.put("request_hash", "b".repeat(64));
        return d;
    }

    private static Map<String, Object> with(Map<String, Object> base, Object... overrides) {
        Map<String, Object> copy = new LinkedHashMap<>(base);
        for (int i = 0; i < overrides.length; i += 2) {
            copy.put((String) overrides[i], overrides[i + 1]);
        }
        return copy;
    }

    /** The request of an invoice, written by {@code by} (the actor of the transaction is set to it). */
    private static UUID request(Connection c, UUID institution, UUID document, UUID by) throws SQLException {
        UUID id = UUID.randomUUID();
        actor(c, by);
        insert(c, "invoicing_invoice_void_request", requestColumns(institution, id, document, by));
        return id;
    }

    private static void decide(Connection c, UUID institution, UUID request, String decision, UUID by) throws SQLException {
        actor(c, by);
        insert(c, "invoicing_invoice_void_decision", decisionColumns(institution, request, decision, by));
    }

    private static void markVoided(Connection c, UUID institution, UUID invoice) throws SQLException {
        update(c, "update invoicing_fiscal_document set status = 'voided' where institution_id = ? and id = ?", institution,
                invoice);
    }

    /** What the use case of the approval does: the decision and the move of the status, in one transaction. */
    private static UUID voidInvoice(Connection c, Setup s, UUID by) throws SQLException {
        UUID request = request(c, s.institution(), s.invoice().id(), REQUESTER);
        decide(c, s.institution(), request, "APPROVED", by);
        markVoided(c, s.institution(), s.invoice().id());
        return request;
    }

    private static String statusOf(Connection c, UUID invoice) throws SQLException {
        return textOf(c, "select status from invoicing_fiscal_document where id = '" + invoice + "'");
    }

    /** A note of the invoice with one line, the amounts given as base, discount and tax (the line total follows). */
    private static UUID note(Connection c, Setup s, long sequence, String base, String discount, String tax)
            throws SQLException {
        UUID id = creditNote(c, s.institution(), s.notes(), sequence, s.invoice(), base, discount, tax);
        String total = new java.math.BigDecimal(base).subtract(new java.math.BigDecimal(discount))
                .add(new java.math.BigDecimal(tax)).toPlainString();
        noteLine(c, s.institution(), id, 1, s.invoice(), base, discount, tax, total);
        FiscalDocumentSql.leaveCredit(c, s.institution(), id);
        return id;
    }

    // --- The approval that is right ---

    @Test
    void aRequestUnderRepeatableReadIsRefusedBecauseItsPendingCheckNeedsAFreshSnapshot() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            owner.rollback();
            owner.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            StaffRoleFixtures.fixInstitution(owner, institution);
            Setup s = setup(owner, institution);
            assertRefused(owner, "23514", "READ COMMITTED or SERIALIZABLE",
                    () -> request(owner, institution, s.invoice().id(), REQUESTER));
            owner.rollback();
        }
    }

    @Test
    void anApprovalByAnotherPersonVoidsTheInvoiceAndPostsNothingToTheLedger() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            voidInvoice(owner, s, DECIDER);
            prove(owner);

            assertThat(statusOf(owner, s.invoice().id())).isEqualTo("voided");
            assertThat(count(owner, "select count(*) from invoicing_invoice_void_decision where decision = 'APPROVED'"))
                    .isEqualTo(1);
            assertThat(count(owner, "select count(*) from ledger_transaction")).isZero();
            // The invoice keeps everything else: its number is consumed and stays on the row (INV-25, INV-26, INV-28).
            assertThat(count(owner, "select count(*) from invoicing_fiscal_document where id = '" + s.invoice().id()
                    + "' and sequence_number = 1 and grand_total = 115.00")).isEqualTo(1);
            owner.rollback();
        }
    }

    @Test
    void aRejectionLeavesTheInvoiceIssuedAndANewRequestMayFollow() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            UUID first = request(owner, institution, s.invoice().id(), REQUESTER);
            decide(owner, institution, first, "REJECTED", DECIDER);
            prove(owner);
            assertThat(statusOf(owner, s.invoice().id())).isEqualTo("issued");

            // The one pending request of the invoice is decided, so another one is accepted.
            request(owner, institution, s.invoice().id(), REQUESTER);
            assertThat(count(owner, "select count(*) from invoicing_invoice_void_request")).isEqualTo(2);
            owner.rollback();
        }
    }

    // --- The status of the invoice ---

    @Test
    void theStatusMovesToVoidedOnlyWithAnApprovedDecisionOfThisInvoiceWrittenByThisTransaction() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            Invoice other = invoiceIssuedAt(owner, institution, s.invoices(), 2, UUID.randomUUID(), justNow());
            // By itself.
            assertRefused(owner, "23001", "together with the approval", () -> markVoided(owner, institution, s.invoice().id()));
            // With a pending request and with a rejection.
            UUID pending = request(owner, institution, s.invoice().id(), REQUESTER);
            assertRefused(owner, "23001", "together with the approval", () -> markVoided(owner, institution, s.invoice().id()));
            decide(owner, institution, pending, "REJECTED", DECIDER);
            assertRefused(owner, "23001", "together with the approval", () -> markVoided(owner, institution, s.invoice().id()));
            // With the approval of ANOTHER invoice.
            UUID elsewhere = request(owner, institution, other.id(), REQUESTER);
            decide(owner, institution, elsewhere, "APPROVED", DECIDER);
            assertRefused(owner, "23001", "together with the approval", () -> markVoided(owner, institution, s.invoice().id()));
            // With its own: accepted.
            markVoided(owner, institution, other.id());
            owner.rollback();
        }
    }

    @Test
    void anApprovalThatLeavesItsInvoiceIssuedDoesNotCommit() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            UUID request = request(owner, institution, s.invoice().id(), REQUESTER);
            decide(owner, institution, request, "APPROVED", DECIDER);
            assertRefused(owner, "23514", "an approved void leaves its invoice voided", () -> prove(owner));
            owner.rollback();
        }
    }

    @Test
    void aVoidedInvoiceStaysVoidedAndNoOtherColumnMoves() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            voidInvoice(owner, s, DECIDER);
            prove(owner);
            String id = s.invoice().id().toString();

            for (String status : List.of("issued", "credited")) {
                assertRefused(owner, "23001", "not allowed", () -> update(owner,
                        "update invoicing_fiscal_document set status = '" + status + "' where id = ?", s.invoice().id()));
            }
            assertRefused(owner, "23001", "never changes",
                    () -> update(owner, "update invoicing_fiscal_document set receiver_name = 'x' where id = ?", s.invoice().id()));
            assertRefused(owner, "23001", "never deleted",
                    () -> update(owner, "delete from invoicing_fiscal_document where id = ?", s.invoice().id()));
            assertThat(statusOf(owner, s.invoice().id())).as(id).isEqualTo("voided");
            owner.rollback();
        }
    }

    @Test
    void aCreditedInvoiceIsNeverVoidedAndAMoveOfAnyNoteIsRefused() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            UUID request = request(owner, institution, s.invoice().id(), REQUESTER);
            note(owner, s, 1, "50.00", "0.00", "7.50");
            markCredited(owner, institution, s.invoice());
            // The approval of a request whose invoice was credited meanwhile.
            assertRefused(owner, "23514", "only an issued invoice without credit notes",
                    () -> decide(owner, institution, request, "APPROVED", DECIDER));
            // The invoice is credited: neither the move nor a new request.
            assertRefused(owner, "23001", "not allowed", () -> markVoided(owner, institution, s.invoice().id()));
            assertRefused(owner, "23514", "only an issued invoice without credit notes",
                    () -> request(owner, institution, s.invoice().id(), OTHER_DECIDER));
            owner.rollback();
        }
    }

    @Test
    void anIssuedInvoiceWithACreditNoteCannotBeVoidedEvenIfItsStatusWasNotMovedYet() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            UUID request = request(owner, institution, s.invoice().id(), REQUESTER);
            note(owner, s, 1, "50.00", "0.00", "7.50");
            // Within the transaction of the note, before its invoice moves to credited, the invoice is still issued.
            assertRefused(owner, "23514", "only an issued invoice without credit notes",
                    () -> decide(owner, institution, request, "APPROVED", DECIDER));
            assertRefused(owner, "23514", "only an issued invoice without credit notes",
                    () -> request(owner, institution, s.invoice().id(), OTHER_DECIDER));
            owner.rollback();
        }
    }

    @Test
    void aSecondDecisionOnAVoidedRequestIsRefused() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            UUID request = voidInvoice(owner, s, DECIDER);
            assertRefused(owner, "23514", "only an issued invoice without credit notes",
                    () -> decide(owner, institution, request, "APPROVED", OTHER_DECIDER));
            assertRefused(owner, "23505", "invoicing_invoice_void_decision_request_uq",
                    () -> decide(owner, institution, request, "REJECTED", OTHER_DECIDER));
            // A voided invoice is not requested again.
            assertRefused(owner, "23514", "only an issued invoice without credit notes",
                    () -> request(owner, institution, s.invoice().id(), REQUESTER));
            owner.rollback();
        }
    }

    // --- The people ---

    @Test
    void theIssuerAndTheRequesterNeverDecideAndTheRequesterMayBeTheIssuer() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            UUID request = request(owner, institution, s.invoice().id(), REQUESTER);
            for (String decision : List.of("APPROVED", "REJECTED")) {
                assertRefused(owner, "23514", "never decides its void",
                        () -> decide(owner, institution, request, decision, FiscalDocumentSql.INVOICE_ISSUER));
                assertRefused(owner, "23514", "never approves or rejects",
                        () -> decide(owner, institution, request, decision, REQUESTER));
            }
            // The issuer asks to void its own invoice (the segregation is on the decision) and then still cannot decide it.
            UUID byIssuer = UUID.randomUUID();
            Invoice another = invoiceIssuedAt(owner, institution, s.invoices(), 2, UUID.randomUUID(), justNow());
            actor(owner, FiscalDocumentSql.INVOICE_ISSUER);
            insert(owner, "invoicing_invoice_void_request",
                    requestColumns(institution, byIssuer, another.id(), FiscalDocumentSql.INVOICE_ISSUER));
            assertRefused(owner, "23514", "never decides its void",
                    () -> decide(owner, institution, byIssuer, "APPROVED", FiscalDocumentSql.INVOICE_ISSUER));
            decide(owner, institution, byIssuer, "APPROVED", DECIDER);
            owner.rollback();
        }
    }

    @Test
    void aRowIsWrittenByTheAccountOfTheSessionAndNobodyElse() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            Map<String, Object> asked = requestColumns(institution, UUID.randomUUID(), s.invoice().id(), REQUESTER);
            // Another account than the one of the session.
            actor(owner, DECIDER);
            assertRefused(owner, "23514", "written by its author", () -> insert(owner, "invoicing_invoice_void_request", asked));
            // No account at all.
            update(owner, "select set_config('app.actor_id', '', true)");
            assertRefused(owner, "23514", "written by its author", () -> insert(owner, "invoicing_invoice_void_request", asked));

            UUID request = request(owner, institution, s.invoice().id(), REQUESTER);
            actor(owner, OTHER_DECIDER);
            assertRefused(owner, "23514", "written by its author", () -> insert(owner, "invoicing_invoice_void_decision",
                    decisionColumns(institution, request, "REJECTED", DECIDER)));
            update(owner, "select set_config('app.actor_id', '', true)");
            assertRefused(owner, "23514", "written by its author", () -> insert(owner, "invoicing_invoice_void_decision",
                    decisionColumns(institution, request, "REJECTED", DECIDER)));
            owner.rollback();
        }
    }

    // --- The day of Honduras ---

    @Test
    void aRequestIsAcceptedOnTheHondurasDayOfTheIssuanceAndRefusedAtItsMidnight() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            // Issued at 23:59:59 of the 19th in Honduras (05:59:59 UTC of the 20th): one second later it is the 20th.
            Invoice late = invoiceIssuedAt(owner, institution, s.invoices(), 2, UUID.randomUUID(),
                    OffsetDateTime.parse("2026-12-20T05:59:59Z"));
            // Issued at 00:00:00 of the 20th in Honduras (06:00:00 UTC).
            Invoice early = invoiceIssuedAt(owner, institution, s.invoices(), 3, UUID.randomUUID(),
                    OffsetDateTime.parse("2026-12-20T06:00:00Z"));
            actor(owner, REQUESTER);

            assertAccepted(owner, () -> insert(owner, "invoicing_invoice_void_request",
                    with(requestColumns(institution, UUID.randomUUID(), late.id(), REQUESTER), "requested_at",
                            OffsetDateTime.parse("2026-12-20T05:59:59.999999Z"))));
            assertRefused(owner, "23514", "on the day it was issued", () -> insert(owner, "invoicing_invoice_void_request",
                    with(requestColumns(institution, UUID.randomUUID(), late.id(), REQUESTER), "requested_at",
                            OffsetDateTime.parse("2026-12-20T06:00:00Z"))));

            assertAccepted(owner, () -> insert(owner, "invoicing_invoice_void_request",
                    with(requestColumns(institution, UUID.randomUUID(), early.id(), REQUESTER), "requested_at",
                            OffsetDateTime.parse("2026-12-21T05:59:59.999999Z"))));
            assertRefused(owner, "23514", "on the day it was issued", () -> insert(owner, "invoicing_invoice_void_request",
                    with(requestColumns(institution, UUID.randomUUID(), early.id(), REQUESTER), "requested_at",
                            OffsetDateTime.parse("2026-12-21T06:00:00Z"))));
            // Before the invoice existed is not the same day either, even in the same Honduras day.
            assertRefused(owner, "23514", "on the day it was issued", () -> insert(owner, "invoicing_invoice_void_request",
                    with(requestColumns(institution, UUID.randomUUID(), early.id(), REQUESTER), "requested_at",
                            OffsetDateTime.parse("2026-12-20T05:59:59.999999Z"))));
            owner.rollback();
        }
    }

    @Test
    void anInvoiceOfAnotherDayIsNotRequestedWithTheClockOfTheTransaction() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            Invoice old = invoiceIssuedAt(owner, institution, s.invoices(), 2, UUID.randomUUID(),
                    OffsetDateTime.parse("2026-12-20T16:00:00Z"));
            assertRefused(owner, "23514", "on the day it was issued", () -> request(owner, institution, old.id(), REQUESTER));
            owner.rollback();
        }
    }

    @Test
    void anApprovalOnAnotherHondurasDayIsRefusedForTheDayOfTheDecisionAndForTheDayOfTheTransactionAndARejectionIsNot()
            throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            // The day of the decision: issued and requested today, decided a day and a half later (within the 72 hours).
            UUID today = request(owner, institution, s.invoice().id(), REQUESTER);
            OffsetDateTime later = OffsetDateTime.now().plusHours(36);
            assertRefused(owner, "23514", "on the day it was issued", () -> {
                actor(owner, DECIDER);
                insert(owner, "invoicing_invoice_void_decision",
                        with(decisionColumns(institution, today, "APPROVED", DECIDER), "decided_at", later));
            });
            assertAccepted(owner, () -> {
                actor(owner, DECIDER);
                insert(owner, "invoicing_invoice_void_decision",
                        with(decisionColumns(institution, today, "REJECTED", DECIDER), "decided_at", later));
            });

            // The day of the transaction: an invoice issued and requested and decided on a past day, approved now.
            Invoice old = invoiceIssuedAt(owner, institution, s.invoices(), 2, UUID.randomUUID(),
                    OffsetDateTime.parse("2026-12-20T16:00:00Z"));
            UUID past = UUID.randomUUID();
            actor(owner, REQUESTER);
            insert(owner, "invoicing_invoice_void_request", with(requestColumns(institution, past, old.id(), REQUESTER),
                    "requested_at", OffsetDateTime.parse("2026-12-20T17:00:00Z")));
            assertRefused(owner, "23514", "on the day it was issued", () -> {
                actor(owner, DECIDER);
                insert(owner, "invoicing_invoice_void_decision", with(decisionColumns(institution, past, "APPROVED", DECIDER),
                        "decided_at", OffsetDateTime.parse("2026-12-20T18:00:00Z")));
            });
            assertAccepted(owner, () -> {
                actor(owner, DECIDER);
                insert(owner, "invoicing_invoice_void_decision", with(decisionColumns(institution, past, "REJECTED", DECIDER),
                        "decided_at", OffsetDateTime.parse("2026-12-20T18:00:00Z")));
            });
            owner.rollback();
        }
    }

    // --- The 72 hours and the one pending request ---

    @Test
    void aDecisionComesWithinSeventyTwoHoursOfTheRequestInclusiveAndNeverBeforeIt() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            Invoice old = invoiceIssuedAt(owner, institution, s.invoices(), 2, UUID.randomUUID(),
                    OffsetDateTime.parse("2026-12-20T16:00:00Z"));
            OffsetDateTime requestedAt = OffsetDateTime.parse("2026-12-20T17:00:00Z");
            UUID request = UUID.randomUUID();
            actor(owner, REQUESTER);
            insert(owner, "invoicing_invoice_void_request",
                    with(requestColumns(institution, request, old.id(), REQUESTER), "requested_at", requestedAt));

            for (OffsetDateTime at : List.of(requestedAt, requestedAt.plusHours(72))) {
                assertAccepted(owner, () -> {
                    actor(owner, DECIDER);
                    insert(owner, "invoicing_invoice_void_decision",
                            with(decisionColumns(institution, request, "REJECTED", DECIDER), "decided_at", at));
                });
            }
            for (OffsetDateTime at : List.of(requestedAt.plusHours(72).plusNanos(1_000), requestedAt.minusNanos(1_000))) {
                assertRefused(owner, "23514", "within 72 hours", () -> {
                    actor(owner, DECIDER);
                    insert(owner, "invoicing_invoice_void_decision",
                            with(decisionColumns(institution, request, "REJECTED", DECIDER), "decided_at", at));
                });
            }
            owner.rollback();
        }
    }

    @Test
    void anInvoiceHasOnePendingRequestAtATime() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            request(owner, institution, s.invoice().id(), REQUESTER);
            assertRefused(owner, "23514", "one pending void request",
                    () -> request(owner, institution, s.invoice().id(), REQUESTER));
            assertRefused(owner, "23514", "one pending void request",
                    () -> request(owner, institution, s.invoice().id(), OTHER_DECIDER));
            // Another invoice is not blocked.
            Invoice another = invoiceIssuedAt(owner, institution, s.invoices(), 2, UUID.randomUUID(), justNow());
            request(owner, institution, another.id(), REQUESTER);
            owner.rollback();
        }
    }


    // --- Shape of the rows ---

    @Test
    void theReasonIsOfTheCatalogAndTheTextHasTwentyToFiveHundredCharactersWithoutControlCharacters() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            actor(owner, REQUESTER);
            Map<String, Object> base = requestColumns(institution, UUID.randomUUID(), s.invoice().id(), REQUESTER);

            for (String code : List.of("receiver_data_error", "payment_registered_in_error", "issued_in_error", "other")) {
                assertAccepted(owner, () -> insert(owner, "invoicing_invoice_void_request", with(base, "reason_code", code)));
            }
            for (String code : List.of("amount_error", "OTHER", "", "unknown")) {
                assertRefused(owner, "23514", "reason_chk", () -> insert(owner, "invoicing_invoice_void_request",
                        with(base, "reason_code", code)));
            }
            assertAccepted(owner, () -> insert(owner, "invoicing_invoice_void_request", with(base, "reason_text", "a".repeat(20))));
            assertAccepted(owner, () -> insert(owner, "invoicing_invoice_void_request", with(base, "reason_text", "a".repeat(500))));
            assertAccepted(owner, () -> insert(owner, "invoicing_invoice_void_request",
                    with(base, "reason_text", EMOJI.repeat(20))));
            for (String text : List.of("a".repeat(19), "a".repeat(501), " ".repeat(30), "a".repeat(19) + " ".repeat(10),
                    "A receiver name\nwas typed wrong", "A receiver name\twas typed wrong", "A receiver name\u0000was typed",
                    "A receiver" + (char) 0x200B + "name was typed wrong", "A receiver" + (char) 0x202E + "name was typed wrong",
                    "A receiver" + (char) 0xFEFF + "name was typed wrong")) {
                SQLException e;
                try {
                    e = rejected(owner, () -> insert(owner, "invoicing_invoice_void_request", with(base, "reason_text", text)));
                } catch (AssertionError accepted) {
                    throw new AssertionError("accepted a text of " + text.length() + " characters, code points "
                            + text.codePoints().filter(cp -> cp < 32 || cp > 126).boxed().toList(), accepted);
                }
                assertThat(e.getSQLState()).as("text of %d characters", text.length()).isIn("23514", "22021", "22001");
            }
            owner.rollback();
        }
    }

    @Test
    void aKeyIsUsedOnceAndHasTheShapeOfAKey() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            Invoice other = invoiceIssuedAt(owner, institution, s.invoices(), 2, UUID.randomUUID(), justNow());
            actor(owner, REQUESTER);
            Map<String, Object> first = requestColumns(institution, UUID.randomUUID(), s.invoice().id(), REQUESTER);
            insert(owner, "invoicing_invoice_void_request", first);
            assertRefused(owner, "23505", "invoicing_invoice_void_request_key_uq", () -> insert(owner,
                    "invoicing_invoice_void_request",
                    with(requestColumns(institution, UUID.randomUUID(), other.id(), REQUESTER), "request_key",
                            first.get("request_key"))));
            assertRefused(owner, "23514", "key_chk", () -> insert(owner, "invoicing_invoice_void_request",
                    with(requestColumns(institution, UUID.randomUUID(), other.id(), REQUESTER), "request_key", "has space")));
            assertRefused(owner, "23514", "hash_chk", () -> insert(owner, "invoicing_invoice_void_request",
                    with(requestColumns(institution, UUID.randomUUID(), other.id(), REQUESTER), "request_hash", "short")));

            // The first request is decided, then a decision of the second one that repeats the key of the first is refused.
            UUID firstId = (UUID) first.get("id");
            Map<String, Object> decision = decisionColumns(institution, firstId, "REJECTED", DECIDER);
            actor(owner, DECIDER);
            insert(owner, "invoicing_invoice_void_decision", decision);
            UUID second = request(owner, institution, other.id(), REQUESTER);
            actor(owner, DECIDER);
            assertRefused(owner, "23505", "invoicing_invoice_void_decision_key_uq", () -> insert(owner,
                    "invoicing_invoice_void_decision", with(decisionColumns(institution, second, "REJECTED", DECIDER),
                            "request_key", decision.get("request_key"))));
            assertRefused(owner, "23514", "kind_chk", () -> insert(owner, "invoicing_invoice_void_decision",
                    decisionColumns(institution, second, "approved", DECIDER)));
            owner.rollback();
        }
    }

    @Test
    void aRequestNamesAnInvoiceOfTheInstitutionAndNothingElse() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            UUID note = note(owner, s, 1, "50.00", "0.00", "7.50");
            markCredited(owner, institution, s.invoice());
            assertRefused(owner, "23514", "for an invoice of the institution", () -> request(owner, institution, note, REQUESTER));
            assertRefused(owner, "23514", "for an invoice of the institution",
                    () -> request(owner, institution, UUID.randomUUID(), REQUESTER));
            owner.rollback();
        }
    }

    // --- Append-only ---

    @Test
    void neitherTableAcceptsAnUpdateADeleteOrATruncate() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            UUID request = request(owner, institution, s.invoice().id(), REQUESTER);
            decide(owner, institution, request, "REJECTED", DECIDER);

            for (String sql : List.of("update invoicing_invoice_void_request set reason_code = 'other'",
                    "update invoicing_invoice_void_request set reason_text = 'Another text that is long enough'",
                    "delete from invoicing_invoice_void_request", "truncate invoicing_invoice_void_request cascade",
                    "update invoicing_invoice_void_decision set decision = 'APPROVED'",
                    "delete from invoicing_invoice_void_decision", "truncate invoicing_invoice_void_decision")) {
                assertRefused(owner, "23001", "append-only", () -> owner.createStatement().execute(sql));
            }
            assertThat(count(owner, "select count(*) from invoicing_invoice_void_request")).isEqualTo(1);
            assertThat(count(owner, "select count(*) from invoicing_invoice_void_decision")).isEqualTo(1);
            owner.rollback();
        }
    }

    // --- The credit note and the payment ---

    @Test
    void aCreditNoteOfAVoidedInvoiceIsRefused() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            voidInvoice(owner, s, DECIDER);
            prove(owner);

            assertRefused(owner, "23514", "a voided invoice is not credited",
                    () -> creditNote(owner, institution, s.notes(), 1, s.invoice(), "50.00", "0.00", "7.50"));
            owner.rollback();
        }
    }

    @Test
    void aPendingVoidRequestDoesNotStopACreditNoteOfTheInvoice()
            throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            // A pending request does not stop a credit note of the invoice (the credit then makes the request moot).
            request(owner, institution, s.invoice().id(), REQUESTER);
            note(owner, s, 1, "50.00", "0.00", "7.50");
            markCredited(owner, institution, s.invoice());
            prove(owner);
            assertThat(statusOf(owner, s.invoice().id())).isEqualTo("credited");
            owner.rollback();
        }
    }

    @Test
    void aVoidedInvoiceFreesItsPaymentForANewInvoiceButAnInvoiceThatIsNotVoidedStillHoldsIt() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            UUID payment = s.invoice().payment();
            // Not voided: a second invoice for the payment is refused, as before.
            assertRefused(owner, "23505", "invoicing_fiscal_document_payment_uq",
                    () -> invoiceIssuedAt(owner, institution, s.invoices(), 2, payment, justNow()));

            voidInvoice(owner, s, DECIDER);
            prove(owner);
            // Voided, in the same transaction: the payment is free.
            update(owner, "set constraints all deferred");
            Invoice second = invoiceIssuedAt(owner, institution, s.invoices(), 2, payment, justNow());
            // And only once: the new invoice holds it.
            assertRefused(owner, "23505", "invoicing_fiscal_document_payment_uq",
                    () -> invoiceIssuedAt(owner, institution, s.invoices(), 3, payment, justNow()));
            assertThat(statusOf(owner, second.id())).isEqualTo("issued");
            assertThat(count(owner, "select count(*) from invoicing_fiscal_document where payment_id = '" + payment
                    + "' and document_type = 'invoice'")).as("the voided one stays beside the new one").isEqualTo(2);
            owner.rollback();
        }
    }

    @Test
    void theFreedPaymentIsInvoicedAgainInALaterTransactionAndACreditedInvoiceKeepsItsPayment() throws SQLException {
        UUID institution = UUID.randomUUID();
        Setup s;
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            s = setup(owner, institution);
            voidInvoice(owner, s, DECIDER);
            owner.commit();
        }
        Invoice second;
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            second = invoiceIssuedAt(owner, institution, s.invoices(), 2, s.invoice().payment(), justNow());
            owner.commit();
        }
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            // The second invoice is credited, not voided: it holds the payment still.
            UUID id = creditNote(owner, institution, s.notes(), 1, second, "50.00", "0.00", "7.50");
            noteLine(owner, institution, id, 1, second, "50.00", "0.00", "7.50", "57.50");
            FiscalDocumentSql.leaveCredit(owner, institution, id);
            markCredited(owner, institution, second);
            prove(owner);
            assertRefused(owner, "23505", "invoicing_fiscal_document_payment_uq",
                    () -> invoiceIssuedAt(owner, institution, s.invoices(), 3, s.invoice().payment(), justNow()));
            owner.rollback();
        }
    }

    // --- Privileges and row-level security ---

    @Test
    void theApplicationRoleVoidsWithTheTwoStepsAndNothingMoreAndTheReadOnlyRoleDoesNotSeeTheText() throws SQLException {
        UUID institution = UUID.randomUUID();
        Setup s;
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            s = setup(owner, institution);
            owner.commit();
        }
        try (Connection admin = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            admin.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(admin, institution);
            UUID request = voidInvoice(admin, s, DECIDER);
            prove(admin);
            assertThat(statusOf(admin, s.invoice().id())).isEqualTo("voided");

            for (String sql : List.of("update invoicing_invoice_void_request set reason_code = 'other'",
                    "update invoicing_invoice_void_decision set decision = 'REJECTED'",
                    "delete from invoicing_invoice_void_request", "delete from invoicing_invoice_void_decision",
                    "truncate invoicing_invoice_void_request", "update invoicing_fiscal_document set receiver_name = 'x'")) {
                SQLException e = rejected(admin, () -> admin.createStatement().execute(sql));
                assertThat(e.getSQLState()).as(sql).isEqualTo("42501");
            }
            assertThat(request).isNotNull();
            admin.commit();
        }
        try (Connection readonly = SharedPostgresContainer.connectionAs("confia_readonly")) {
            readonly.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(readonly, institution);
            assertThat(textOf(readonly, "select reason_code from invoicing_invoice_void_request")).isEqualTo("receiver_data_error");
            assertThat(textOf(readonly, "select decision from invoicing_invoice_void_decision")).isEqualTo("APPROVED");
            SQLException text = rejected(readonly,
                    () -> readonly.createStatement().executeQuery("select reason_text from invoicing_invoice_void_request"));
            assertThat(text.getSQLState()).isEqualTo("42501");
            SQLException star = rejected(readonly,
                    () -> readonly.createStatement().executeQuery("select * from invoicing_invoice_void_request"));
            assertThat(star.getSQLState()).isEqualTo("42501");
            SQLException write = rejected(readonly,
                    () -> update(readonly, "update invoicing_invoice_void_decision set decision = 'REJECTED'"));
            assertThat(write.getSQLState()).isEqualTo("42501");
            readonly.rollback();
        }
        try (Connection portal = SharedPostgresContainer.connectionAs("confia_portal_app")) {
            portal.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(portal, institution);
            for (String table : List.of("invoicing_invoice_void_request", "invoicing_invoice_void_decision")) {
                SQLException read = rejected(portal, () -> portal.createStatement().executeQuery("select count(*) from " + table));
                assertThat(read.getSQLState()).as(table).isEqualTo("42501");
            }
            portal.rollback();
        }
    }

    @Test
    void anotherInstitutionNeitherSeesNorWritesTheRequestsAndDecisionsOfMine() throws SQLException {
        UUID mine = UUID.randomUUID();
        UUID theirs = UUID.randomUUID();
        Setup s;
        UUID request;
        try (Connection owner = StaffRoleFixtures.ownerTransaction(mine)) {
            s = setup(owner, mine);
            request = request(owner, mine, s.invoice().id(), REQUESTER);
            owner.commit();
        }
        try (Connection owner = StaffRoleFixtures.ownerTransaction(theirs)) {
            owner.commit();
        }
        try (Connection admin = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            admin.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(admin, theirs);
            assertThat(count(admin, "select count(*) from invoicing_invoice_void_request")).isZero();
            assertThat(count(admin, "select count(*) from invoicing_invoice_void_decision")).isZero();
            // Their institution asks to void my invoice: the invoice is not theirs, the row of it is not even visible.
            actor(admin, REQUESTER);
            assertRefused(admin, "23514", "for an invoice of the institution", () -> insert(admin, "invoicing_invoice_void_request",
                    requestColumns(theirs, UUID.randomUUID(), s.invoice().id(), REQUESTER)));
            // And a row that carries my institution is refused by the policy.
            SQLException forged = rejected(admin, () -> insert(admin, "invoicing_invoice_void_request",
                    requestColumns(mine, UUID.randomUUID(), s.invoice().id(), REQUESTER)));
            assertThat(forged.getSQLState()).isIn("42501", "23514");
            // Decide my request from their session: the request is not visible.
            actor(admin, DECIDER);
            assertRefused(admin, "23514", "names a void request of the institution", () -> insert(admin,
                    "invoicing_invoice_void_decision", decisionColumns(theirs, request, "REJECTED", DECIDER)));
            SQLException forgedDecision = rejected(admin, () -> insert(admin, "invoicing_invoice_void_decision",
                    decisionColumns(mine, request, "REJECTED", DECIDER)));
            assertThat(forgedDecision.getSQLState()).isIn("42501", "23514");
            admin.rollback();
        }
    }

    // --- Races ---

    private static boolean waitingForALock(Connection observer) throws SQLException {
        return count(observer, "select count(*) from pg_stat_activity where wait_event_type = 'Lock' "
                + "and datname = current_database() and pid <> pg_backend_pid()") > 0;
    }

    private static void awaitLock(Connection holder, CompletableFuture<Void> racing) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!waitingForALock(holder) && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(waitingForALock(holder)).as("the second transaction waits for the first one").isTrue();
        assertThat(racing.isDone()).isFalse();
    }

    @Test
    void twoApprovalsOfTheSameRequestTakeTurnsAndLeaveOneDecision() throws Exception {
        UUID institution = UUID.randomUUID();
        Setup s;
        UUID request;
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            s = setup(owner, institution);
            request = request(owner, institution, s.invoice().id(), REQUESTER);
            owner.commit();
        }
        AtomicReference<SQLException> failure = new AtomicReference<>();
        try (Connection first = SharedPostgresContainer.connectionAs("confia_admin_app");
                Connection second = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            first.setAutoCommit(false);
            second.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(first, institution);
            StaffRoleFixtures.fixInstitution(second, institution);
            decide(first, institution, request, "APPROVED", DECIDER);
            markVoided(first, institution, s.invoice().id());

            CompletableFuture<Void> racing = CompletableFuture.runAsync(() -> {
                try {
                    decide(second, institution, request, "APPROVED", OTHER_DECIDER);
                    markVoided(second, institution, s.invoice().id());
                    second.commit();
                } catch (SQLException e) {
                    failure.set(e);
                }
            });
            awaitLock(first, racing);
            first.commit();
            racing.get(10, TimeUnit.SECONDS);

            assertThat((Object) failure.get()).as("the second approval failed").isNotNull();
            assertThat(failure.get().getSQLState()).isEqualTo("23514");
            assertThat(failure.get().getMessage()).contains("only an issued invoice without credit notes");
            second.rollback();
        }
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            assertThat(count(owner, "select count(*) from invoicing_invoice_void_decision")).isEqualTo(1);
            assertThat(statusOf(owner, s.invoice().id())).isEqualTo("voided");
            owner.rollback();
        }
    }

    @Test
    void anApprovalThatRacesACreditNoteOfTheSameInvoiceLeavesOneCoherentOutcomeWhicheverCommitsFirst() throws Exception {
        // The approval holds the invoice first: the note waits, finds the invoice voided and is refused.
        UUID institution = UUID.randomUUID();
        Setup s;
        UUID request;
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            s = setup(owner, institution);
            request = request(owner, institution, s.invoice().id(), REQUESTER);
            owner.commit();
        }
        AtomicReference<SQLException> failure = new AtomicReference<>();
        try (Connection approving = SharedPostgresContainer.connectionAs("confia_admin_app");
                Connection crediting = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            approving.setAutoCommit(false);
            crediting.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(approving, institution);
            StaffRoleFixtures.fixInstitution(crediting, institution);
            decide(approving, institution, request, "APPROVED", DECIDER);
            markVoided(approving, institution, s.invoice().id());

            CompletableFuture<Void> racing = CompletableFuture.runAsync(() -> {
                try {
                    note(crediting, s, 1, "50.00", "0.00", "7.50");
                    markCredited(crediting, institution, s.invoice());
                    crediting.commit();
                } catch (SQLException e) {
                    failure.set(e);
                }
            });
            awaitLock(approving, racing);
            approving.commit();
            racing.get(10, TimeUnit.SECONDS);

            assertThat((Object) failure.get()).as("the credit note failed").isNotNull();
            assertThat(failure.get().getSQLState()).isEqualTo("23514");
            assertThat(failure.get().getMessage()).contains("a voided invoice is not credited");
            crediting.rollback();
        }
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            assertThat(statusOf(owner, s.invoice().id())).isEqualTo("voided");
            assertThat(count(owner, "select count(*) from invoicing_fiscal_document where document_type = 'credit_note'"))
                    .isZero();
            owner.rollback();
        }
    }

    @Test
    void aCreditNoteThatHoldsTheInvoiceFirstMakesTheApprovalWaitAndThenRefuseIt() throws Exception {
        UUID institution = UUID.randomUUID();
        Setup s;
        UUID request;
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            s = setup(owner, institution);
            request = request(owner, institution, s.invoice().id(), REQUESTER);
            owner.commit();
        }
        AtomicReference<SQLException> failure = new AtomicReference<>();
        try (Connection crediting = SharedPostgresContainer.connectionAs("confia_admin_app");
                Connection approving = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            crediting.setAutoCommit(false);
            approving.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(crediting, institution);
            StaffRoleFixtures.fixInstitution(approving, institution);
            note(crediting, s, 1, "50.00", "0.00", "7.50");
            markCredited(crediting, institution, s.invoice());

            CompletableFuture<Void> racing = CompletableFuture.runAsync(() -> {
                try {
                    decide(approving, institution, request, "APPROVED", DECIDER);
                    markVoided(approving, institution, s.invoice().id());
                    approving.commit();
                } catch (SQLException e) {
                    failure.set(e);
                }
            });
            awaitLock(crediting, racing);
            crediting.commit();
            racing.get(10, TimeUnit.SECONDS);

            assertThat((Object) failure.get()).as("the approval failed").isNotNull();
            assertThat(failure.get().getSQLState()).isEqualTo("23514");
            assertThat(failure.get().getMessage()).contains("only an issued invoice without credit notes");
            approving.rollback();
        }
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            assertThat(statusOf(owner, s.invoice().id())).isEqualTo("credited");
            assertThat(count(owner, "select count(*) from invoicing_invoice_void_decision")).isZero();
            owner.rollback();
        }
    }

    @Test
    void twoRequestsOfTheSameInvoiceThatRaceTakeTurnsAndTheSecondIsRefusedAsPending() throws Exception {
        UUID institution = UUID.randomUUID();
        Setup s;
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            s = setup(owner, institution);
            owner.commit();
        }
        AtomicReference<SQLException> failure = new AtomicReference<>();
        try (Connection first = SharedPostgresContainer.connectionAs("confia_admin_app");
                Connection second = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            first.setAutoCommit(false);
            second.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(first, institution);
            StaffRoleFixtures.fixInstitution(second, institution);
            request(first, institution, s.invoice().id(), REQUESTER);

            CompletableFuture<Void> racing = CompletableFuture.runAsync(() -> {
                try {
                    request(second, institution, s.invoice().id(), OTHER_DECIDER);
                    second.commit();
                } catch (SQLException e) {
                    failure.set(e);
                }
            });
            awaitLock(first, racing);
            first.commit();
            racing.get(10, TimeUnit.SECONDS);

            assertThat((Object) failure.get()).as("the second request failed").isNotNull();
            assertThat(failure.get().getSQLState()).isEqualTo("23514");
            assertThat(failure.get().getMessage()).contains("one pending void request");
            second.rollback();
        }
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            assertThat(count(owner, "select count(*) from invoicing_invoice_void_request")).isEqualTo(1);
            owner.rollback();
        }
    }
}
