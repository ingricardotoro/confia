-- Forty-fifth migration (F3, cut 4b; docs/cortes/charges-adjustments.md). Adds to the charges module the administrative adjustment in
-- favor of the student on one charge, with four-eyes approval: a request that touches no account, and an insert-only decision that,
-- when it approves, names the ADJUSTMENT transaction of the ledger that was posted in the same database transaction. Nothing is edited
-- and nothing is deleted: the state of a request (PENDING, APPROVED, REJECTED, EXPIRED after 72 hours) is DERIVED from the decision
-- and from the clock, never stored. The charge is never touched (INV-47): what is outstanding on it is derived from its total, the
-- allocations of the payments and the approved adjustments.
--
-- THE DATABASE REFUSES, to every role including the owner:
--   * an UPDATE, a DELETE or a TRUNCATE of a request or of a decision;
--   * a request written by an account other than the one of the session, for a charge that is voided, for a student other than the
--     one of the charge, in a currency other than the one of the charge, or above the total of the charge;
--   * a second decision on a request, and a second use of a request key (a key is permanent);
--   * a decision written by an account other than the one of the session (the decision is its author's);
--   * an approval or a rejection by the account that made the request (segregation of duties, docs/03-seguridad.md 5.3);
--   * a decision more than 72 hours after the request, or before it;
--   * an approval of a voided charge, or one that takes the approved adjustments of the charge above its total;
--   * an approval without the ADJUSTMENT transaction this database transaction posted for it (kind, source, reason, author, and two
--     entries: the debit of the adjustments account and the credit of the receivable of the student, both for the amount asked), and
--     a rejection with a transaction or without a reason of 20 to 500 characters;
--   * an ADJUSTMENT transaction of the charges module that no approval names by the end of the database transaction.
-- That the balance is balanced is guaranteed by the ledger (V30); that the amount does not exceed what is outstanding after the
-- payments is checked by the use case under the lock of the student sub-account, because the allocations belong to another module.
--
-- The map of posting accounts gains the purpose ADJUSTMENTS: the account that receives the debit of the adjustment, of type INCOME
-- (contra-revenue) or EXPENSE, like the benefits. The accountant has not validated it yet (assumption S5 of the cut).
--
-- Trigger functions are SECURITY INVOKER with a fixed search_path and no PUBLIC execute. The institution comes from the session,
-- never from a request: forced row-level security keeps one institution from reading or writing another.

ALTER TABLE charges_posting_account DROP CONSTRAINT charges_posting_account_purpose_chk;
ALTER TABLE charges_posting_account ADD CONSTRAINT charges_posting_account_purpose_chk
    CHECK (purpose IN ('RECEIVABLE', 'REVENUE', 'TAX_PAYABLE', 'BENEFITS', 'ADJUSTMENTS'));

-- ---------------------------------------------------------------------------------------------------------------------
-- Requests for an adjustment: INSERT-ONLY
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE charges_adjustment_request (
    institution_id UUID          NOT NULL,
    id             UUID          NOT NULL,
    charge_id      UUID          NOT NULL,
    -- Copy of the student of the charge, so a list can be narrowed by student; the trigger compares it with the charge.
    student_id     UUID          NOT NULL,
    amount         NUMERIC(14,4) NOT NULL,
    currency       CHAR(3)       NOT NULL,
    -- Free text that may name a person: it lives only here, in the decision and in the ledger, never in the audit trail (only its
    -- SHA-256 does).
    reason         TEXT          NOT NULL,
    requested_by   UUID          NOT NULL,
    requested_at   TIMESTAMPTZ   NOT NULL DEFAULT clock_timestamp(),
    -- The Idempotency-Key of the request, PERMANENT, with the hash of what it asked.
    request_key    VARCHAR(128)  NOT NULL,
    request_hash   CHAR(64)      NOT NULL,
    CONSTRAINT charges_adjustment_request_pk PRIMARY KEY (institution_id, id),
    CONSTRAINT charges_adjustment_request_charge_fk FOREIGN KEY (institution_id, charge_id)
        REFERENCES charges_charge (institution_id, id),
    CONSTRAINT charges_adjustment_request_student_fk FOREIGN KEY (institution_id, student_id)
        REFERENCES students_student (institution_id, id),
    CONSTRAINT charges_adjustment_request_key_uq UNIQUE (institution_id, request_key),
    -- INV-06, INV-08, INV-40: one currency, positive, in the minor unit.
    CONSTRAINT charges_adjustment_request_currency_chk CHECK (currency IN ('HNL', 'USD')),
    CONSTRAINT charges_adjustment_request_amount_chk CHECK (amount > 0 AND amount = round(amount, 2)),
    CONSTRAINT charges_adjustment_request_reason_chk CHECK (char_length(btrim(reason)) BETWEEN 20 AND 500
        AND char_length(reason) <= 500),
    CONSTRAINT charges_adjustment_request_key_chk CHECK (request_key ~ '^[!-~]{1,128}$'),
    CONSTRAINT charges_adjustment_request_hash_chk CHECK (request_hash ~ '^[0-9a-f]{64}$')
);

CREATE INDEX charges_adjustment_request_charge_idx
    ON charges_adjustment_request (institution_id, charge_id);
CREATE INDEX charges_adjustment_request_student_idx
    ON charges_adjustment_request (institution_id, student_id, requested_at DESC, id);
CREATE INDEX charges_adjustment_request_listing_idx
    ON charges_adjustment_request (institution_id, requested_at DESC, id);

-- ---------------------------------------------------------------------------------------------------------------------
-- Decisions on a request: INSERT-ONLY. One approval or rejection per request, forever.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE charges_adjustment_decision (
    institution_id        UUID         NOT NULL,
    id                    UUID         NOT NULL,
    request_id            UUID         NOT NULL,
    decision              TEXT         NOT NULL,
    -- Only a rejection carries a reason; it is free text that may name a person and is never copied to the audit trail.
    reason                TEXT,
    -- Only an approval names the ADJUSTMENT transaction it posted.
    ledger_transaction_id UUID,
    decided_by            UUID         NOT NULL,
    decided_at            TIMESTAMPTZ  NOT NULL DEFAULT clock_timestamp(),
    request_key           VARCHAR(128) NOT NULL,
    request_hash          CHAR(64)     NOT NULL,
    CONSTRAINT charges_adjustment_decision_pk PRIMARY KEY (institution_id, id),
    CONSTRAINT charges_adjustment_decision_request_fk FOREIGN KEY (institution_id, request_id)
        REFERENCES charges_adjustment_request (institution_id, id),
    CONSTRAINT charges_adjustment_decision_ledger_fk FOREIGN KEY (institution_id, ledger_transaction_id)
        REFERENCES ledger_transaction (institution_id, id),
    -- A request is decided once, a transaction is the result of one approval, and a key is used once.
    CONSTRAINT charges_adjustment_decision_request_uq UNIQUE (institution_id, request_id),
    CONSTRAINT charges_adjustment_decision_ledger_uq UNIQUE (institution_id, ledger_transaction_id),
    CONSTRAINT charges_adjustment_decision_key_uq UNIQUE (institution_id, request_key),
    CONSTRAINT charges_adjustment_decision_kind_chk CHECK (decision IN ('APPROVED', 'REJECTED')),
    CONSTRAINT charges_adjustment_decision_shape_chk CHECK (
        (decision = 'APPROVED' AND reason IS NULL AND ledger_transaction_id IS NOT NULL)
        OR (decision = 'REJECTED' AND ledger_transaction_id IS NULL AND reason IS NOT NULL
            AND char_length(btrim(reason)) BETWEEN 20 AND 500 AND char_length(reason) <= 500)),
    CONSTRAINT charges_adjustment_decision_key_chk CHECK (request_key ~ '^[!-~]{1,128}$'),
    CONSTRAINT charges_adjustment_decision_hash_chk CHECK (request_hash ~ '^[0-9a-f]{64}$')
);

-- ---------------------------------------------------------------------------------------------------------------------
-- Guards
-- ---------------------------------------------------------------------------------------------------------------------

-- A request: written by the account of the session, for an active charge of the student it names, in its currency, up to its total.
CREATE FUNCTION charges_adjustment_request_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    actor  uuid := NULLIF(current_setting('app.actor_id', true), '')::uuid;
    target charges_charge%ROWTYPE;
BEGIN
    IF actor IS NULL OR NEW.requested_by <> actor THEN
        RAISE EXCEPTION 'a request is written by its author' USING ERRCODE = 'check_violation';
    END IF;
    SELECT * INTO target FROM charges_charge WHERE institution_id = NEW.institution_id AND id = NEW.charge_id;
    IF NOT FOUND
            OR target.student_id <> NEW.student_id
            OR target.total_currency <> NEW.currency
            OR NEW.amount > target.total_amount THEN
        RAISE EXCEPTION 'an adjustment is requested for a charge of the student, in its currency, up to its total'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'charges_adjustment_request_charge_chk';
    END IF;
    IF EXISTS (SELECT 1 FROM charges_charge_void v
                WHERE v.institution_id = NEW.institution_id AND v.charge_id = NEW.charge_id) THEN
        RAISE EXCEPTION 'a voided charge is not adjusted'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'charges_adjustment_request_voided_chk';
    END IF;
    RETURN NEW;
END;
$$;

-- A decision: the author is the one of the session, it is not the author of the request, it comes within 72 hours, and an approval
-- names the ADJUSTMENT transaction this database transaction posted for the request, on a charge that is still active and whose
-- approved adjustments stay within its total.
CREATE FUNCTION charges_adjustment_decision_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    actor    uuid := NULLIF(current_setting('app.actor_id', true), '')::uuid;
    asked    charges_adjustment_request%ROWTYPE;
    target   charges_charge%ROWTYPE;
    posting  ledger_transaction%ROWTYPE;
    already  numeric(14,4);
    entries  integer;
    debits   integer;
    credits  integer;
BEGIN
    SELECT * INTO asked FROM charges_adjustment_request
        WHERE institution_id = NEW.institution_id AND id = NEW.request_id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a decision names a request of the institution' USING ERRCODE = 'check_violation';
    END IF;
    IF actor IS NULL OR NEW.decided_by <> actor THEN
        RAISE EXCEPTION 'a decision is written by its author' USING ERRCODE = 'check_violation';
    END IF;
    IF asked.requested_by = NEW.decided_by THEN
        RAISE EXCEPTION 'the one who requests an adjustment never approves or rejects it'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'charges_adjustment_decision_self_chk';
    END IF;
    IF NEW.decided_at < asked.requested_at OR NEW.decided_at > asked.requested_at + interval '72 hours' THEN
        RAISE EXCEPTION 'a request is decided within 72 hours of its request'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'charges_adjustment_decision_window_chk';
    END IF;
    IF NEW.decision = 'APPROVED' THEN
        SELECT * INTO target FROM charges_charge WHERE institution_id = NEW.institution_id AND id = asked.charge_id;
        IF NOT FOUND OR EXISTS (SELECT 1 FROM charges_charge_void v
                                 WHERE v.institution_id = NEW.institution_id AND v.charge_id = asked.charge_id) THEN
            RAISE EXCEPTION 'a voided charge is not adjusted'
                USING ERRCODE = 'check_violation', CONSTRAINT = 'charges_adjustment_decision_voided_chk';
        END IF;
        SELECT COALESCE(sum(r.amount), 0) INTO already
          FROM charges_adjustment_decision d
          JOIN charges_adjustment_request r ON r.institution_id = d.institution_id AND r.id = d.request_id
         WHERE d.institution_id = NEW.institution_id AND d.decision = 'APPROVED' AND r.charge_id = asked.charge_id;
        IF already + asked.amount > target.total_amount THEN
            RAISE EXCEPTION 'the approved adjustments of a charge never exceed its total'
                USING ERRCODE = 'check_violation', CONSTRAINT = 'charges_adjustment_decision_total_chk';
        END IF;
        SELECT * INTO posting FROM ledger_transaction
            WHERE institution_id = NEW.institution_id AND id = NEW.ledger_transaction_id;
        IF NOT FOUND
                OR posting.kind <> 'ADJUSTMENT'
                OR posting.source_module <> 'charges'
                OR posting.source_ref_id IS DISTINCT FROM asked.id
                OR posting.reason IS DISTINCT FROM asked.reason
                OR posting.created_by <> NEW.decided_by
                OR posting.posting_xid <> pg_current_xact_id()::text::bigint THEN
            RAISE EXCEPTION 'an approval names the ADJUSTMENT transaction that this database transaction posted for the request'
                USING ERRCODE = 'check_violation', CONSTRAINT = 'charges_adjustment_decision_posting_chk';
        END IF;
        SELECT count(*),
               count(*) FILTER (WHERE e.side = 'DEBIT' AND e.amount = asked.amount AND e.currency = asked.currency
                                  AND e.student_account_id IS NULL),
               count(*) FILTER (WHERE e.side = 'CREDIT' AND e.amount = asked.amount AND e.currency = asked.currency
                                  AND sa.student_id = asked.student_id)
          INTO entries, debits, credits
          FROM ledger_entry e
          LEFT JOIN ledger_student_account sa ON sa.institution_id = e.institution_id AND sa.id = e.student_account_id
         WHERE e.institution_id = NEW.institution_id AND e.transaction_id = NEW.ledger_transaction_id;
        IF entries <> 2 OR debits <> 1 OR credits <> 1 THEN
            RAISE EXCEPTION 'an adjustment debits the adjustments account and credits the receivable of the student, for the amount asked'
                USING ERRCODE = 'check_violation', CONSTRAINT = 'charges_adjustment_decision_entries_chk';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

-- By the end of the transaction every ADJUSTMENT of the charges module is the one an approval names: no adjustment without a second
-- person.
CREATE FUNCTION charges_adjustment_posting_is_approved() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM charges_adjustment_decision d
                    WHERE d.institution_id = NEW.institution_id AND d.ledger_transaction_id = NEW.id
                      AND d.decision = 'APPROVED') THEN
        RAISE EXCEPTION 'an adjustment of the charges is the result of an approved request'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'charges_adjustment_approved_chk';
    END IF;
    RETURN NULL;
END;
$$;

REVOKE ALL ON FUNCTION charges_adjustment_request_before_insert() FROM PUBLIC;
REVOKE ALL ON FUNCTION charges_adjustment_decision_before_insert() FROM PUBLIC;
REVOKE ALL ON FUNCTION charges_adjustment_posting_is_approved() FROM PUBLIC;

CREATE TRIGGER charges_adjustment_request_before_insert_trg
    BEFORE INSERT ON charges_adjustment_request
    FOR EACH ROW EXECUTE FUNCTION charges_adjustment_request_before_insert();
CREATE TRIGGER charges_adjustment_request_append_only_trg
    BEFORE UPDATE OR DELETE ON charges_adjustment_request
    FOR EACH ROW EXECUTE FUNCTION charges_append_only_guard();
CREATE TRIGGER charges_adjustment_request_truncate_trg
    BEFORE TRUNCATE ON charges_adjustment_request
    FOR EACH STATEMENT EXECUTE FUNCTION charges_append_only_guard();
CREATE TRIGGER charges_adjustment_decision_before_insert_trg
    BEFORE INSERT ON charges_adjustment_decision
    FOR EACH ROW EXECUTE FUNCTION charges_adjustment_decision_before_insert();
CREATE TRIGGER charges_adjustment_decision_append_only_trg
    BEFORE UPDATE OR DELETE ON charges_adjustment_decision
    FOR EACH ROW EXECUTE FUNCTION charges_append_only_guard();
CREATE TRIGGER charges_adjustment_decision_truncate_trg
    BEFORE TRUNCATE ON charges_adjustment_decision
    FOR EACH STATEMENT EXECUTE FUNCTION charges_append_only_guard();
CREATE CONSTRAINT TRIGGER charges_adjustment_approved_trg
    AFTER INSERT ON ledger_transaction
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW WHEN (NEW.kind = 'ADJUSTMENT' AND NEW.source_module = 'charges')
    EXECUTE FUNCTION charges_adjustment_posting_is_approved();

-- ---------------------------------------------------------------------------------------------------------------------
-- Row-level security and privileges
-- ---------------------------------------------------------------------------------------------------------------------
ALTER TABLE charges_adjustment_request  ENABLE ROW LEVEL SECURITY;
ALTER TABLE charges_adjustment_request  FORCE  ROW LEVEL SECURITY;
ALTER TABLE charges_adjustment_decision ENABLE ROW LEVEL SECURITY;
ALTER TABLE charges_adjustment_decision FORCE  ROW LEVEL SECURITY;

CREATE POLICY charges_adjustment_request_institution_isolation ON charges_adjustment_request
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);
CREATE POLICY charges_adjustment_decision_institution_isolation ON charges_adjustment_decision
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);

REVOKE ALL ON charges_adjustment_request  FROM PUBLIC;
REVOKE ALL ON charges_adjustment_decision FROM PUBLIC;

GRANT SELECT, INSERT ON charges_adjustment_request  TO confia_admin_app;
GRANT SELECT, INSERT ON charges_adjustment_decision TO confia_admin_app;
GRANT SELECT ON charges_adjustment_request  TO confia_readonly;
GRANT SELECT ON charges_adjustment_decision TO confia_readonly;
-- confia_portal_app: no grant, staff data. confia_owner: schema owner, without BYPASSRLS, and bound by every trigger above.
