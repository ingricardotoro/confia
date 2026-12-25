package com.confia.invoicing.infrastructure;

import com.confia.invoicing.application.RequestKeyTakenException;
import com.confia.invoicing.domain.CaiRangeActiveExistsException;
import com.confia.invoicing.domain.CaiRangeOverlapException;
import com.confia.invoicing.domain.InvoiceVoidIssuerDecidesException;
import com.confia.invoicing.domain.InvoiceVoidPendingExistsException;
import com.confia.invoicing.domain.InvoiceVoidRequestDecidedException;
import com.confia.invoicing.domain.InvoiceVoidRequestExpiredException;
import com.confia.invoicing.domain.InvoiceVoidRequesterDecidesException;
import com.confia.invoicing.domain.InvoiceVoidWindowClosedException;
import com.confia.invoicing.domain.PaymentAlreadyInvoicedException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.function.Supplier;
import org.jooq.exception.DataAccessException;
import org.postgresql.util.PSQLException;

/**
 * What every adapter of {@code invoicing} shares: how a write the database refused becomes a domain error, and how an
 * instant crosses to a {@code timestamptz} column and back.
 *
 * <p>The translation is by the {@code SQLState} ({@code 23505}, unique violation, and {@code 23P01}, exclusion
 * violation) and the name of the index or constraint that the server reports, never by message text. A violation of any
 * other kind, and every other failure, is rethrown untouched, so it reaches the translator of the edge as an internal
 * error and its message never reaches a client.
 */
final class InvoicingWrites {

    private static final String UNIQUE_VIOLATION = "23505";
    private static final String EXCLUSION_VIOLATION = "23P01";
    private static final String CHECK_VIOLATION = "23514";
    private static final String RESTRICT_VIOLATION = "23001";
    private static final String ONE_ACTIVE_UNIQUE_INDEX = "invoicing_cai_range_one_active_uq";
    private static final String OVERLAP_EXCLUSION = "invoicing_cai_range_overlap_excl";
    private static final String ONE_INVOICE_PER_PAYMENT_UNIQUE_INDEX = "invoicing_fiscal_document_payment_uq";
    private static final String REQUEST_KEY_UNIQUE = "invoicing_fiscal_document_key_uq";
    private static final String VOID_REQUEST_KEY_UNIQUE = "invoicing_invoice_void_request_key_uq";
    private static final String VOID_DECISION_KEY_UNIQUE = "invoicing_invoice_void_decision_key_uq";
    private static final String VOID_DECISION_REQUEST_UNIQUE = "invoicing_invoice_void_decision_request_uq";

    private InvoicingWrites() {
    }

    /** Runs a write; a uniqueness or an exclusion {@code invoicing} owns becomes its domain error. */
    static void translating(Runnable write) {
        translating(write, null);
    }

    /**
     * The same, and a guard of the database that refuses a write with {@code restrict_violation} (which names no constraint) becomes the
     * error {@code onRestricted} supplies. Only the write that expects that guard passes it, so the same state of another write is not
     * mistaken for it.
     */
    static void translating(Runnable write, Supplier<? extends RuntimeException> onRestricted) {
        try {
            write.run();
        } catch (DataAccessException e) {
            if (onRestricted != null && refusedWith(e, RESTRICT_VIOLATION)) {
                throw onRestricted.get();
            }
            String unique = violatedConstraint(e, UNIQUE_VIOLATION);
            if (ONE_ACTIVE_UNIQUE_INDEX.equals(unique)) {
                throw new CaiRangeActiveExistsException();
            }
            if (ONE_INVOICE_PER_PAYMENT_UNIQUE_INDEX.equals(unique)) {
                throw new PaymentAlreadyInvoicedException();
            }
            if (VOID_DECISION_REQUEST_UNIQUE.equals(unique)) {
                // Two decisions of one request: the one that commits second is refused, and it answers what the use case would have.
                throw new InvoiceVoidRequestDecidedException();
            }
            if (REQUEST_KEY_UNIQUE.equals(unique) || VOID_REQUEST_KEY_UNIQUE.equals(unique) || VOID_DECISION_KEY_UNIQUE.equals(unique)) {
                throw new RequestKeyTakenException();
            }
            if (OVERLAP_EXCLUSION.equals(violatedConstraint(e, EXCLUSION_VIOLATION))) {
                throw new CaiRangeOverlapException();
            }
            translateVoidCheck(violatedConstraint(e, CHECK_VIOLATION));
            throw e;
        }
    }

    /**
     * A check the void triggers of V56 refused, by the name of its constraint. The use case runs the same rules of the domain first, under
     * the lock of the invoice, so this is the backstop for a state the use case did not see; a second approval that reaches the database
     * finds the invoice already voided and surfaces as the status check of the decision, which is the answer of a decided request.
     */
    private static void translateVoidCheck(String constraint) {
        if (constraint == null) {
            return;
        }
        switch (constraint) {
            case "invoicing_invoice_void_decision_status_chk" -> throw new InvoiceVoidRequestDecidedException();
            case "invoicing_invoice_void_decision_day_chk", "invoicing_invoice_void_request_day_chk" ->
                    throw new InvoiceVoidWindowClosedException();
            case "invoicing_invoice_void_request_pending_chk" -> throw new InvoiceVoidPendingExistsException();
            case "invoicing_invoice_void_decision_issuer_chk" -> throw new InvoiceVoidIssuerDecidesException();
            case "invoicing_invoice_void_decision_self_chk" -> throw new InvoiceVoidRequesterDecidesException();
            case "invoicing_invoice_void_decision_window_chk" -> throw new InvoiceVoidRequestExpiredException();
            default -> {
            }
        }
    }

    private static boolean refusedWith(Throwable failure, String sqlState) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof PSQLException postgres && sqlState.equals(postgres.getSQLState())) {
                return true;
            }
        }
        return false;
    }

    private static String violatedConstraint(Throwable failure, String sqlState) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof PSQLException postgres
                    && sqlState.equals(postgres.getSQLState())
                    && postgres.getServerErrorMessage() != null) {
                return postgres.getServerErrorMessage().getConstraint();
            }
        }
        return null;
    }

    static OffsetDateTime toDatabase(Instant instant) {
        return instant == null ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    static Instant fromDatabase(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }
}
