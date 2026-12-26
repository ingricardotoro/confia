package com.confia.invoicing;

import com.confia.catalog.infrastructure.JooqPaymentConceptDirectory;
import com.confia.charges.application.ChargeFiscalSnapshotService;
import com.confia.charges.infrastructure.JooqChargeFiscalSnapshotRepository;
import com.confia.guardians.infrastructure.JooqGuardianBillingDirectory;
import com.confia.invoicing.application.DecideInvoiceVoid;
import com.confia.invoicing.application.IssueCreditNote;
import com.confia.invoicing.application.IssueInvoice;
import com.confia.invoicing.application.RequestInvoiceVoid;
import com.confia.invoicing.application.ViewSequenceContinuity;
import com.confia.invoicing.application.ViewCreditNotes;
import com.confia.invoicing.application.ViewInvoiceVoidRequests;
import com.confia.invoicing.application.ViewInvoices;
import com.confia.invoicing.infrastructure.ColumnEncryptionReceiverRtnProtector;
import com.confia.invoicing.infrastructure.JooqCaiRangeRepository;
import com.confia.invoicing.infrastructure.JooqFiscalDocumentRepository;
import com.confia.invoicing.infrastructure.JooqInvoiceVoidRepository;
import com.confia.invoicing.infrastructure.JooqSequenceContinuityRepository;
import com.confia.invoicing.infrastructure.Sha256ContentHasher;
import com.confia.kernel.AesGcmCipher;
import com.confia.kernel.InstitutionId;
import com.confia.organization.infrastructure.JooqInstitutionIdentityDirectory;
import com.confia.payments.PaymentsFixture;
import com.confia.payments.application.CreditNoteCreditService;
import com.confia.payments.application.InvoiceablePaymentsService;
import com.confia.payments.application.PaymentDetail;
import com.confia.payments.infrastructure.JooqPaymentAllocationRepository;
import com.confia.payments.infrastructure.JooqPaymentRepository;
import com.confia.shared.crypto.ColumnEncryptionMasterKey;
import com.confia.shared.crypto.ColumnEncryptionService;
import com.confia.shared.infrastructure.JooqAuditLogWriter;
import com.confia.shared.infrastructure.JooqDataEncryptionKeyRepository;
import com.confia.shared.security.SecurityContext;
import com.confia.support.SharedPostgresContainer;
import com.confia.support.StaffRoleFixtures;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Base64;
import java.util.UUID;

/**
 * What the integration tests of the invoices share: the institution of {@link PaymentsFixture} (fictional charges of 1,650.00, a
 * cashier with an open session) with a guardian that has an RTN and is the billing recipient of every student, a real column
 * encryption service with a random master key, an active CAI range for one establishment and emission point, and the real use cases
 * over the real database. The invoices stamp the real clock because the database compares it with the deadline of the range. Names,
 * RTN and CAI are fictional.
 */
public abstract class InvoicingFixture extends PaymentsFixture {

    protected static final String EST = "001";
    protected static final String POINT = "002";
    protected static final String RTN = "08011999123456";

    /**
     * The master key of the test, random per JVM and in base64: the same key wraps the data-encryption keys that the tests create
     * and the ones the administrative process of an endpoint test creates when it is started with {@link #MASTER_KEY_PROPERTY}.
     */
    protected static final String MASTER_KEY_BASE64 = randomMasterKey();
    protected static final String MASTER_KEY_PROPERTY = "confia.crypto.column-master-key";

    private final ColumnEncryptionMasterKey masterKey = ColumnEncryptionMasterKey.fromBase64(MASTER_KEY_BASE64);
    private ColumnEncryptionService encryption;

    private static String randomMasterKey() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }

    protected ColumnEncryptionService encryption() {
        if (encryption == null) {
            encryption = new ColumnEncryptionService(new JooqDataEncryptionKeyRepository(dsl, new AesGcmCipher(), masterKey),
                    new AesGcmCipher());
        }
        return encryption;
    }

    protected IssueInvoice issueInvoice() {
        return new IssueInvoice(transactionRunner(), new JooqCaiRangeRepository(dsl), new JooqFiscalDocumentRepository(dsl),
                new InvoiceablePaymentsService(new JooqPaymentRepository(dsl), new JooqPaymentAllocationRepository(dsl),
                        paymentScope()),
                new ChargeFiscalSnapshotService(new JooqChargeFiscalSnapshotRepository(dsl),
                        new JooqPaymentConceptDirectory(dsl)),
                new JooqGuardianBillingDirectory(dsl, encryption()), new JooqInstitutionIdentityDirectory(dsl),
                new ColumnEncryptionReceiverRtnProtector(encryption()), new Sha256ContentHasher(),
                new JooqAuditLogWriter(dsl), NOW);
    }

    /** The issuance of credit notes over the real ledger, the real credit of payments and the real column encryption. */
    protected IssueCreditNote issueCreditNote() {
        var ledger = ledger();
        ColumnEncryptionReceiverRtnProtector protector = new ColumnEncryptionReceiverRtnProtector(encryption());
        return new IssueCreditNote(transactionRunner(), new JooqCaiRangeRepository(dsl), new JooqFiscalDocumentRepository(dsl),
                new InvoiceablePaymentsService(new JooqPaymentRepository(dsl), new JooqPaymentAllocationRepository(dsl),
                        paymentScope()),
                ledger, ledger, ledger, new CreditNoteCreditService(transactionRunner(), new JooqPaymentRepository(dsl), NOW),
                new JooqInstitutionIdentityDirectory(dsl), protector, protector, new Sha256ContentHasher(),
                new JooqAuditLogWriter(dsl), NOW);
    }

    protected ViewCreditNotes viewCreditNotes() {
        return new ViewCreditNotes(transactionRunner(), new JooqFiscalDocumentRepository(dsl),
                new InvoiceablePaymentsService(new JooqPaymentRepository(dsl), new JooqPaymentAllocationRepository(dsl),
                        paymentScope()));
    }

    protected ViewInvoices viewInvoices() {
        return new ViewInvoices(transactionRunner(), new JooqFiscalDocumentRepository(dsl), invoiceablePayments(),
                new JooqInvoiceVoidRepository(dsl));
    }

    private InvoiceablePaymentsService invoiceablePayments() {
        return new InvoiceablePaymentsService(new JooqPaymentRepository(dsl), new JooqPaymentAllocationRepository(dsl),
                paymentScope());
    }

    /** The request to void an invoice over the real database; its time is the clock of the database. */
    protected RequestInvoiceVoid requestInvoiceVoid() {
        return new RequestInvoiceVoid(transactionRunner(), new JooqInvoiceVoidRepository(dsl), invoiceablePayments(),
                new JooqAuditLogWriter(dsl));
    }

    /** The approval and the rejection of a void over the real database. */
    protected DecideInvoiceVoid decideInvoiceVoid() {
        return new DecideInvoiceVoid(transactionRunner(), new JooqInvoiceVoidRepository(dsl), new JooqFiscalDocumentRepository(dsl),
                invoiceablePayments(), new JooqAuditLogWriter(dsl));
    }

    protected ViewInvoiceVoidRequests viewInvoiceVoidRequests() {
        return new ViewInvoiceVoidRequests(transactionRunner(), new JooqInvoiceVoidRepository(dsl), invoiceablePayments());
    }

    /**
     * The institution of {@link #seedPayments(int)} with its charges accrued (February and March of 2027), one guardian with an
     * RTN that is the billing recipient of every student, and an active range of {@code 1..1000} for the point of the tests.
     */
    protected Pay seedInvoicing(int students) throws SQLException {
        Pay pay = seedPayments(students);
        accrueFebruary(pay.env(), "feb");
        accrue(pay.env(), "mar", MARCH);
        UUID guardian = guardian(pay, "Maria", "Perez", RTN);
        for (UUID student : pay.env().students()) {
            link(pay, guardian, student);
        }
        activeRange(pay, EST, POINT, 1, 1000, today().plusDays(300));
        return pay;
    }

    /** A guardian with this RTN, encrypted exactly as the registry encrypts it (bound to its table, column and row). */
    protected UUID guardian(Pay pay, String firstName, String lastName, String rtn) throws SQLException {
        UUID id = UUID.randomUUID();
        String encrypted = rtn == null ? null : transactionRunner().execute(
                new SecurityContext("", "system", pay.institution().toString(), UUID.randomUUID().toString()),
                () -> encryption().encryptForNewValue("guardians_guardian", "rtn_encrypted",
                        new InstitutionId(pay.institution()), pay.institution() + ":" + id,
                        rtn.getBytes(StandardCharsets.UTF_8)));
        ownerExec(pay, "insert into guardians_guardian (institution_id, id, guardian_code, first_name, last_name, "
                + "rtn_encrypted) values (?, ?, ?, ?, ?, ?)", pay.institution(), id,
                "G-" + id.toString().substring(0, 8), firstName, lastName, encrypted);
        return id;
    }

    protected void link(Pay pay, UUID guardian, UUID student) throws SQLException {
        ownerExec(pay, "insert into guardians_guardian_student (institution_id, id, guardian_id, student_id, relationship, "
                + "financial_responsibility_percent, is_primary_payer, is_billing_recipient, valid_from, created_by) "
                + "values (?, ?, ?, ?, 'MOTHER', 100, true, true, date '2026-01-01', ?)", pay.institution(),
                UUID.randomUUID(), guardian, student, pay.administrator().accountId());
    }

    /** An active range of invoices for the point, unused, activated by another account than the one that registered it. */
    protected UUID activeRange(Pay pay, String establishment, String point, long from, long to, LocalDate deadline)
            throws SQLException {
        return activeRange(pay, "invoice", establishment, point, from, to, deadline);
    }

    /** An active range of credit notes for the point, unused, activated by another account than the one that registered it. */
    protected UUID activeNoteRange(Pay pay, String establishment, String point, long from, long to, LocalDate deadline)
            throws SQLException {
        return activeRange(pay, "credit_note", establishment, point, from, to, deadline);
    }

    private UUID activeRange(Pay pay, String type, String establishment, String point, long from, long to, LocalDate deadline)
            throws SQLException {
        UUID id = UUID.randomUUID();
        ownerExec(pay, "insert into invoicing_cai_range (institution_id, id, cai, document_type, establishment_code, "
                + "emission_point_code, range_from, range_to, current_number, authorized_on, issuance_deadline, "
                + "registered_by) values (?, ?, 'ABC-123-DEF', ?, ?, ?, ?, ?, ? - 1, date '2026-01-01', ?, ?)",
                pay.institution(), id, type, establishment, point, from, to, from, deadline, pay.administrator().accountId());
        ownerExec(pay, "update invoicing_cai_range set status = 'active', activated_by = ?, "
                + "activated_at = clock_timestamp() where institution_id = ? and id = ?", pay.accountant().accountId(),
                pay.institution(), id);
        return id;
    }

    /** A confirmed cash payment of the student, applied to its oldest charges. */
    protected PaymentDetail cashPaymentOf(Pay pay, int student, String amount) {
        return registerPayment().register(pay.cashier(), request(), "pay-" + UUID.randomUUID(),
                cash(pay.student(student), amount));
    }

    /** The continuity report over the real database. */
    protected ViewSequenceContinuity viewSequenceContinuity() {
        return new ViewSequenceContinuity(transactionRunner(), new JooqSequenceContinuityRepository(dsl), NOW);
    }

    /**
     * Writes what no use case can: as the superuser of the container with the triggers off ({@code session_replication_role =
     * replica}), because the counter of a range and the numbers of the documents are guarded by triggers. Exactly {@code rows} rows
     * move.
     */
    protected static void seedAsSuperuser(int rows, String sql, Object... parameters) throws SQLException {
        try (Connection c = SharedPostgresContainer.connectionAs("postgres"); java.sql.Statement s = c.createStatement()) {
            s.execute("set session_replication_role = replica");
            try (java.sql.PreparedStatement update = c.prepareStatement(sql)) {
                for (int n = 0; n < parameters.length; n++) {
                    update.setObject(n + 1, parameters[n]);
                }
                int moved = update.executeUpdate();
                if (moved != rows) {
                    throw new IllegalStateException(sql + " moved " + moved + " rows, not " + rows);
                }
            }
        }
    }

    protected void ownerExec(Pay pay, String sql, Object... parameters) throws SQLException {
        try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution())) {
            exec(c, sql, parameters);
            c.commit();
        }
    }

    /** The first column of the first row as text, read as the owner of the schema (a column the application role may not read too). */
    protected static String text(Pay pay, String sql, Object... parameters) throws SQLException {
        try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution());
                java.sql.PreparedStatement s = c.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                s.setObject(i + 1, parameters[i]);
            }
            try (java.sql.ResultSet rs = s.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        }
    }

    protected static LocalDate todayInHonduras() {
        return LocalDate.now(ZoneId.of("America/Tegucigalpa"));
    }
}
