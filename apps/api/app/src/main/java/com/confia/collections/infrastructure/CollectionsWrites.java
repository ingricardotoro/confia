package com.confia.collections.infrastructure;

import com.confia.collections.domain.DunningRuleActiveExistsException;
import com.confia.collections.domain.DunningRuleSelfActivationException;
import com.confia.collections.domain.InvalidDunningRuleValueException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.jooq.exception.DataAccessException;
import org.postgresql.util.PSQLException;

/**
 * What every adapter of {@code collections} shares: how a write the database refused becomes a domain error, and how an instant
 * crosses to a {@code timestamptz} column and back.
 *
 * <p>The translation is by the {@code SQLState} ({@code 23505}, unique violation; {@code 23514}, check violation; {@code 23503}, foreign
 * key violation) and the name of the index or constraint that the server reports, never by message text. A violation of any other
 * kind, and every other failure, is rethrown untouched, so it reaches the translator of the edge as an internal error and its message
 * never reaches a client.
 */
final class CollectionsWrites {

    private static final String UNIQUE_VIOLATION = "23505";
    private static final String CHECK_VIOLATION = "23514";
    private static final String FOREIGN_KEY_VIOLATION = "23503";
    private static final String ONE_ACTIVE_UNIQUE_INDEX = "collections_dunning_rule_one_active_uq";
    private static final String DUAL_CONTROL_CHECK = "collections_dunning_rule_dual_control_chk";
    private static final String SCHOLARSHIP_FK = "collections_dunning_rule_exemption_scholarship_fk";

    private CollectionsWrites() {
    }

    /** Runs a write; a uniqueness or a check that {@code collections} owns becomes its domain error. */
    static void translating(Runnable write) {
        try {
            write.run();
        } catch (DataAccessException e) {
            if (ONE_ACTIVE_UNIQUE_INDEX.equals(violatedConstraint(e, UNIQUE_VIOLATION))) {
                throw new DunningRuleActiveExistsException();
            }
            if (DUAL_CONTROL_CHECK.equals(violatedConstraint(e, CHECK_VIOLATION))) {
                throw new DunningRuleSelfActivationException();
            }
            if (SCHOLARSHIP_FK.equals(violatedConstraint(e, FOREIGN_KEY_VIOLATION))) {
                throw new InvalidDunningRuleValueException();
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
