-- Forty-fourth migration (F3, cut 4a; docs/cortes/charges-manual-charges.md). Adds to the charges module the manual charge with
-- four-eyes approval: a request that touches no account, and an insert-only decision that, when it approves, names the MANUAL charge
-- that was posted in the same database transaction. Nothing is edited and nothing is deleted: the state of a request (PENDING,
-- APPROVED, REJECTED, EXPIRED after 72 hours) is DERIVED from the decision and from the clock, never stored.
--
-- THE DATABASE REFUSES, to every role including the owner:
--   * an UPDATE, a DELETE or a TRUNCATE of a request or of a decision;
--   * a request for a student without an enrollment in the institution, written by an account other than the one of the session, or
--     whose amounts break INV-08, INV-09, INV-10 and INV-45 (the same CHECKs as a charge, with no discount);
--   * a second decision on a request, and a second use of a request key (a key is permanent);
--   * a decision written by an account other than the one of the session (the decision is its author's);
--   * an approval or a rejection by the account that made the request (segregation of duties, docs/03-seguridad.md 5.3);
--   * a decision more than 72 hours after the request, or before it;
--   * an approval without the MANUAL charge that the request asked for (same student, concept, period, due date and amounts, created
--     by the approver), and a rejection with a charge or without a reason of 20 to 500 characters;
--   * a MANUAL charge that is not the one an approval names by the end of the transaction.
-- The posting of the charge (balanced, with its accounts) is guaranteed by the ledger (V30) and by the trigger of the charge (V32,
-- V40); this migration does not repeat it.
--
-- Trigger functions are SECURITY INVOKER with a fixed search_path and no PUBLIC execute. The institution comes from the session,
-- never from a request: forced row-level security keeps one institution from reading or writing another.

-- ---------------------------------------------------------------------------------------------------------------------
-- Requests for a manual charge: INSERT-ONLY
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE charges_manual_charge_request (
    institution_id     UUID          NOT NULL,
    id                 UUID          NOT NULL,
    student_id         UUID          NOT NULL,
    payment_concept_id UUID          NOT NULL,
    -- Copy of the category of the concept when the request was made: the approval compares it with the one in force.
    concept_category   TEXT          NOT NULL,
    period_start       DATE          NOT NULL,
    period_end         DATE          NOT NULL,
    period_label       VARCHAR(7)    NOT NULL,
    due_on             DATE          NOT NULL,
    base_amount        NUMERIC(14,4) NOT NULL,
    base_currency      CHAR(3)       NOT NULL,
    tax_amount         NUMERIC(14,4) NOT NULL,
    tax_currency       CHAR(3)       NOT NULL,
    total_amount       NUMERIC(14,4) NOT NULL,
    total_currency     CHAR(3)       NOT NULL,
    -- The tax as the server computed it when the request was made: what the approver is shown and what the approval must find again.
    is_taxable         BOOLEAN       NOT NULL,
    tax_rate_id        UUID,
    tax_rate_period_id UUID,
    tax_rate_percent   NUMERIC(7,4),
    -- Free text that may name a person: it lives only here and in the decision, never in the audit trail (only its SHA-256 does).
    reason             TEXT          NOT NULL,
    requested_by       UUID          NOT NULL,
    requested_at       TIMESTAMPTZ   NOT NULL DEFAULT clock_timestamp(),
    -- The Idempotency-Key of the request, PERMANENT, with the hash of what it asked.
    request_key        VARCHAR(128)  NOT NULL,
    request_hash       CHAR(64)      NOT NULL,
    CONSTRAINT charges_manual_charge_request_pk PRIMARY KEY (institution_id, id),
    CONSTRAINT charges_manual_charge_request_student_fk FOREIGN KEY (institution_id, student_id)
        REFERENCES students_student (institution_id, id),
    CONSTRAINT charges_manual_charge_request_concept_fk FOREIGN KEY (institution_id, payment_concept_id)
        REFERENCES catalog_payment_concept (institution_id, id),
    CONSTRAINT charges_manual_charge_request_tax_rate_fk FOREIGN KEY (institution_id, tax_rate_id)
        REFERENCES catalog_tax_rate (institution_id, id),
    CONSTRAINT charges_manual_charge_request_tax_period_fk FOREIGN KEY (institution_id, tax_rate_period_id)
        REFERENCES catalog_tax_rate_period (institution_id, id),
    CONSTRAINT charges_manual_charge_request_key_uq UNIQUE (institution_id, request_key),
    CONSTRAINT charges_manual_charge_request_category_chk CHECK (concept_category IN ('TUITION', 'ENROLLMENT', 'TRANSPORT',
        'MATERIAL', 'FINE', 'OTHER')),
    -- The period is a calendar month: the same rules as the period of a charge (V32), whose period_end is the last day of the month.
    CONSTRAINT charges_manual_charge_request_period_chk CHECK (EXTRACT(DAY FROM period_start) = 1
        AND period_start BETWEEN date '2000-01-01' AND date '2100-12-31'
        AND period_end = (period_start + interval '1 month' - interval '1 day')::date),
    CONSTRAINT charges_manual_charge_request_label_chk CHECK (period_label = to_char(period_start, 'YYYY-MM')),
    CONSTRAINT charges_manual_charge_request_due_chk CHECK (due_on >= period_start AND due_on <= period_end + 28),
    -- INV-08, INV-09, INV-10: positive base, non-negative tax, total = base + tax, one currency, minor unit. No discount in this cut.
    CONSTRAINT charges_manual_charge_request_currency_chk CHECK (base_currency IN ('HNL', 'USD')
        AND tax_currency = base_currency AND total_currency = base_currency),
    CONSTRAINT charges_manual_charge_request_amounts_chk CHECK (base_amount > 0 AND tax_amount >= 0
        AND total_amount = base_amount + tax_amount),
    CONSTRAINT charges_manual_charge_request_minor_unit_chk CHECK (base_amount = round(base_amount, 2)
        AND tax_amount = round(tax_amount, 2) AND total_amount = round(total_amount, 2)),
    -- INV-45: taxable -> rate, period and percent, and tax = round(base * percent / 100, 2), ONE rounding; not taxable -> no rate, no tax.
    CONSTRAINT charges_manual_charge_request_tax_chk CHECK (
        (is_taxable AND tax_rate_id IS NOT NULL AND tax_rate_period_id IS NOT NULL AND tax_rate_percent IS NOT NULL
            AND tax_rate_percent > 0 AND tax_rate_percent <= 100
            AND tax_amount = round(base_amount * tax_rate_percent / 100, 2))
        OR (NOT is_taxable AND tax_rate_id IS NULL AND tax_rate_period_id IS NULL AND tax_rate_percent IS NULL
            AND tax_amount = 0)),
    CONSTRAINT charges_manual_charge_request_reason_chk CHECK (char_length(btrim(reason)) BETWEEN 20 AND 500
        AND char_length(reason) <= 500),
    CONSTRAINT charges_manual_charge_request_key_chk CHECK (request_key ~ '^[!-~]{1,128}$'),
    CONSTRAINT charges_manual_charge_request_hash_chk CHECK (request_hash ~ '^[0-9a-f]{64}$')
);

CREATE INDEX charges_manual_charge_request_student_idx
    ON charges_manual_charge_request (institution_id, student_id, requested_at DESC, id);
CREATE INDEX charges_manual_charge_request_listing_idx
    ON charges_manual_charge_request (institution_id, requested_at DESC, id);

-- ---------------------------------------------------------------------------------------------------------------------
-- Decisions on a request: INSERT-ONLY. One approval or rejection per request, forever.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE charges_manual_charge_decision (
    institution_id UUID         NOT NULL,
    id             UUID         NOT NULL,
    request_id     UUID         NOT NULL,
    decision       TEXT         NOT NULL,
    -- Only a rejection carries a reason; it is free text that may name a person and is never copied to the audit trail.
    reason         TEXT,
    -- Only an approval names the MANUAL charge it created.
    charge_id      UUID,
    decided_by     UUID         NOT NULL,
    decided_at     TIMESTAMPTZ  NOT NULL DEFAULT clock_timestamp(),
    request_key    VARCHAR(128) NOT NULL,
    request_hash   CHAR(64)     NOT NULL,
    CONSTRAINT charges_manual_charge_decision_pk PRIMARY KEY (institution_id, id),
    CONSTRAINT charges_manual_charge_decision_request_fk FOREIGN KEY (institution_id, request_id)
        REFERENCES charges_manual_charge_request (institution_id, id),
    CONSTRAINT charges_manual_charge_decision_charge_fk FOREIGN KEY (institution_id, charge_id)
        REFERENCES charges_charge (institution_id, id),
    -- A request is decided once, a charge is the result of one approval, and a key is used once.
    CONSTRAINT charges_manual_charge_decision_request_uq UNIQUE (institution_id, request_id),
    CONSTRAINT charges_manual_charge_decision_charge_uq UNIQUE (institution_id, charge_id),
    CONSTRAINT charges_manual_charge_decision_key_uq UNIQUE (institution_id, request_key),
    CONSTRAINT charges_manual_charge_decision_kind_chk CHECK (decision IN ('APPROVED', 'REJECTED')),
    CONSTRAINT charges_manual_charge_decision_shape_chk CHECK (
        (decision = 'APPROVED' AND reason IS NULL AND charge_id IS NOT NULL)
        OR (decision = 'REJECTED' AND charge_id IS NULL AND reason IS NOT NULL
            AND char_length(btrim(reason)) BETWEEN 20 AND 500 AND char_length(reason) <= 500)),
    CONSTRAINT charges_manual_charge_decision_key_chk CHECK (request_key ~ '^[!-~]{1,128}$'),
    CONSTRAINT charges_manual_charge_decision_hash_chk CHECK (request_hash ~ '^[0-9a-f]{64}$')
);

-- ---------------------------------------------------------------------------------------------------------------------
-- Guards
-- ---------------------------------------------------------------------------------------------------------------------

-- A request: written by the account of the session, for a student with an enrollment in the institution.
CREATE FUNCTION charges_manual_charge_request_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    actor uuid := NULLIF(current_setting('app.actor_id', true), '')::uuid;
BEGIN
    IF actor IS NULL OR NEW.requested_by <> actor THEN
        RAISE EXCEPTION 'a request is written by its author' USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM students_enrollment e
                    WHERE e.institution_id = NEW.institution_id AND e.student_id = NEW.student_id) THEN
        RAISE EXCEPTION 'a manual charge is requested for a student with an enrollment'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'charges_manual_charge_request_enrolled_chk';
    END IF;
    RETURN NEW;
END;
$$;

-- A decision: the author is the one of the session, it is not the author of the request, it comes within 72 hours, and an approval
-- names the MANUAL charge the request asked for.
CREATE FUNCTION charges_manual_charge_decision_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    actor   uuid := NULLIF(current_setting('app.actor_id', true), '')::uuid;
    asked   charges_manual_charge_request%ROWTYPE;
    posted  charges_charge%ROWTYPE;
BEGIN
    SELECT * INTO asked FROM charges_manual_charge_request
        WHERE institution_id = NEW.institution_id AND id = NEW.request_id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a decision names a request of the institution' USING ERRCODE = 'check_violation';
    END IF;
    IF actor IS NULL OR NEW.decided_by <> actor THEN
        RAISE EXCEPTION 'a decision is written by its author' USING ERRCODE = 'check_violation';
    END IF;
    IF asked.requested_by = NEW.decided_by THEN
        RAISE EXCEPTION 'the one who requests a manual charge never approves or rejects it'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'charges_manual_charge_decision_self_chk';
    END IF;
    IF NEW.decided_at < asked.requested_at OR NEW.decided_at > asked.requested_at + interval '72 hours' THEN
        RAISE EXCEPTION 'a request is decided within 72 hours of its request'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'charges_manual_charge_decision_window_chk';
    END IF;
    IF NEW.decision = 'APPROVED' THEN
        SELECT * INTO posted FROM charges_charge
            WHERE institution_id = NEW.institution_id AND id = NEW.charge_id;
        IF NOT FOUND
                OR posted.origin <> 'MANUAL'
                OR posted.student_id <> asked.student_id
                OR posted.payment_concept_id <> asked.payment_concept_id
                OR posted.concept_category <> asked.concept_category
                OR posted.period_start <> asked.period_start
                OR posted.period_end <> asked.period_end
                OR posted.due_on <> asked.due_on
                OR posted.base_amount <> asked.base_amount
                OR posted.base_currency <> asked.base_currency
                OR posted.discount_amount <> 0
                OR posted.tax_amount <> asked.tax_amount
                OR posted.total_amount <> asked.total_amount
                OR posted.created_by <> NEW.decided_by THEN
            RAISE EXCEPTION 'an approval names the manual charge that the request asked for, created by the approver'
                USING ERRCODE = 'check_violation', CONSTRAINT = 'charges_manual_charge_decision_charge_chk';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

-- By the end of the transaction every MANUAL charge is the one an approval names: no manual charge without a second person.
CREATE FUNCTION charges_manual_charge_is_approved() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM charges_manual_charge_decision d
                    WHERE d.institution_id = NEW.institution_id AND d.charge_id = NEW.id AND d.decision = 'APPROVED') THEN
        RAISE EXCEPTION 'a manual charge is the result of an approved request'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'charges_manual_charge_approved_chk';
    END IF;
    RETURN NULL;
END;
$$;

REVOKE ALL ON FUNCTION charges_manual_charge_request_before_insert() FROM PUBLIC;
REVOKE ALL ON FUNCTION charges_manual_charge_decision_before_insert() FROM PUBLIC;
REVOKE ALL ON FUNCTION charges_manual_charge_is_approved() FROM PUBLIC;

CREATE TRIGGER charges_manual_charge_request_before_insert_trg
    BEFORE INSERT ON charges_manual_charge_request
    FOR EACH ROW EXECUTE FUNCTION charges_manual_charge_request_before_insert();
CREATE TRIGGER charges_manual_charge_request_append_only_trg
    BEFORE UPDATE OR DELETE ON charges_manual_charge_request
    FOR EACH ROW EXECUTE FUNCTION charges_append_only_guard();
CREATE TRIGGER charges_manual_charge_request_truncate_trg
    BEFORE TRUNCATE ON charges_manual_charge_request
    FOR EACH STATEMENT EXECUTE FUNCTION charges_append_only_guard();
CREATE TRIGGER charges_manual_charge_decision_before_insert_trg
    BEFORE INSERT ON charges_manual_charge_decision
    FOR EACH ROW EXECUTE FUNCTION charges_manual_charge_decision_before_insert();
CREATE TRIGGER charges_manual_charge_decision_append_only_trg
    BEFORE UPDATE OR DELETE ON charges_manual_charge_decision
    FOR EACH ROW EXECUTE FUNCTION charges_append_only_guard();
CREATE TRIGGER charges_manual_charge_decision_truncate_trg
    BEFORE TRUNCATE ON charges_manual_charge_decision
    FOR EACH STATEMENT EXECUTE FUNCTION charges_append_only_guard();
CREATE CONSTRAINT TRIGGER charges_manual_charge_approved_trg
    AFTER INSERT ON charges_charge
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW WHEN (NEW.origin = 'MANUAL')
    EXECUTE FUNCTION charges_manual_charge_is_approved();

-- ---------------------------------------------------------------------------------------------------------------------
-- Row-level security and privileges
-- ---------------------------------------------------------------------------------------------------------------------
ALTER TABLE charges_manual_charge_request  ENABLE ROW LEVEL SECURITY;
ALTER TABLE charges_manual_charge_request  FORCE  ROW LEVEL SECURITY;
ALTER TABLE charges_manual_charge_decision ENABLE ROW LEVEL SECURITY;
ALTER TABLE charges_manual_charge_decision FORCE  ROW LEVEL SECURITY;

CREATE POLICY charges_manual_charge_request_institution_isolation ON charges_manual_charge_request
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);
CREATE POLICY charges_manual_charge_decision_institution_isolation ON charges_manual_charge_decision
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);

REVOKE ALL ON charges_manual_charge_request  FROM PUBLIC;
REVOKE ALL ON charges_manual_charge_decision FROM PUBLIC;

GRANT SELECT, INSERT ON charges_manual_charge_request  TO confia_admin_app;
GRANT SELECT, INSERT ON charges_manual_charge_decision TO confia_admin_app;
GRANT SELECT ON charges_manual_charge_request  TO confia_readonly;
GRANT SELECT ON charges_manual_charge_decision TO confia_readonly;
-- confia_portal_app: no grant, staff data. confia_owner: schema owner, without BYPASSRLS, and bound by every trigger above.
