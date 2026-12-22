package com.confia.invoicing.infrastructure;

import com.confia.invoicing.application.RequestKeyTakenException;
import com.confia.invoicing.domain.CaiRangeActiveExistsException;
import com.confia.invoicing.domain.CaiRangeOverlapException;
import com.confia.invoicing.domain.PaymentAlreadyInvoicedException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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
    private static final String ONE_ACTIVE_UNIQUE_INDEX = "invoicing_cai_range_one_active_uq";
    private static final String OVERLAP_EXCLUSION = "invoicing_cai_range_overlap_excl";
    private static final String ONE_INVOICE_PER_PAYMENT_UNIQUE_INDEX = "invoicing_fiscal_document_payment_uq";
    private static final String REQUEST_KEY_UNIQUE = "invoicing_fiscal_document_key_uq";

    private InvoicingWrites() {
    }

    /** Runs a write; a uniqueness or an exclusion {@code invoicing} owns becomes its domain error. */
    static void translating(Runnable write) {
        try {
            write.run();
        } catch (DataAccessException e) {
            String unique = violatedConstraint(e, UNIQUE_VIOLATION);
            if (ONE_ACTIVE_UNIQUE_INDEX.equals(unique)) {
                throw new CaiRangeActiveExistsException();
            }
            if (ONE_INVOICE_PER_PAYMENT_UNIQUE_INDEX.equals(unique)) {
                throw new PaymentAlreadyInvoicedException();
            }
            if (REQUEST_KEY_UNIQUE.equals(unique)) {
                throw new RequestKeyTakenException();
            }
            if (OVERLAP_EXCLUSION.equals(violatedConstraint(e, EXCLUSION_VIOLATION))) {
                throw new CaiRangeOverlapException();
            }
            throw e;
        }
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
