-- Forty-sixth migration (F4, payments cut 3; docs/cortes/payments-reversal.md). Adds to the payments module the reversal of a
-- CONFIRMED payment with four-eyes approval: a request that touches no account and no cash, and an insert-only decision that,
-- when it approves, names the REVERSAL transaction of the ledger that was posted in the same database transaction and, for a cash
-- payment, the payment_out movement that was left in the cash session where the money was collected. Nothing is edited and nothing
-- is deleted: the state of a request (PENDING, APPROVED, REJECTED, EXPIRED after 72 hours) is DERIVED from the decision and from
-- the clock, never stored. The status of the payment moves confirmed -> reversed together with the approval and with nothing else.
--
-- THE DATABASE REFUSES, to every role including the owner:
--   * an UPDATE, a DELETE or a TRUNCATE of a request or of a decision;
--   * a payment inserted already reversed (reversed is reached only by the approved UPDATE below);
--   * a request written by an account other than the one of the session, for a payment that is not confirmed, with an amount or a
--     student other than the ones of the payment, for a cash payment whose session is not open (the money already left the drawer),
--     or while another request for the same payment is pending;
--   * a second decision on a request, and a second use of a request key (a key is permanent);
--   * a decision written by an account other than the one of the session (the decision is its author's);
--   * an approval or a rejection by the account that made the request (segregation of duties, docs/03-seguridad.md 5.3);
--   * a decision more than 72 hours after the request, or before it;
--   * an approval of a payment that is not confirmed, without the REVERSAL this database transaction posted for it (kind, source,
--     original, author, day in America/Tegucigalpa and the whole amount) and, for cash, without the payment_out movement of the
--     same amount, in the session of the payment and by the same author, and one for a transfer that names a movement;
--   * a REVERSAL of the payments module that no approval names by the end of the database transaction, and a payment_out
--     movement that no approval claims (deferred constraint triggers): no reversal without a second person;
--   * an approval that does not move the payment to reversed by the end of the transaction, and a payment that moves to reversed
--     without an approval whose REVERSAL was posted in the same transaction (the status guard of V35 is replaced);
--   * (INV-17) an allocation that, together with the allocations of the payments that were not reversed, exceeds the total of the
--     charge, and the void of a charge whose only allocations belong to reversed payments is now allowed: the allocations stay as
--     insert-only rows, they just stop counting once their payment is reversed.
--
-- cashbox: the movement payment_out is cash that leaves the expected amount of the session, written by the approver of the reversal
-- (the movement guard of V34 asked for the cashier of the session; for this type it asks for the actor of the transaction), and
-- the expected amount of the session keeps being the opening float plus the movements, with payment_out subtracting.
--
-- Trigger functions are SECURITY INVOKER with a fixed search_path and no PUBLIC execute. The institution comes from the session,
-- never from a request: forced row-level security keeps one institution from reading or writing another.

-- ---------------------------------------------------------------------------------------------------------------------
-- payments: the status reversed
-- ---------------------------------------------------------------------------------------------------------------------
ALTER TABLE payments_payment DROP CONSTRAINT payments_payment_status_chk;
ALTER TABLE payments_payment ADD CONSTRAINT payments_payment_status_chk
    CHECK (status IN ('declared', 'confirmed', 'rejected', 'reversed'));
ALTER TABLE payments_payment DROP CONSTRAINT payments_payment_shape_chk;
ALTER TABLE payments_payment ADD CONSTRAINT payments_payment_shape_chk CHECK (
    (method = 'CASH' AND status IN ('confirmed', 'reversed') AND cash_session_id IS NOT NULL AND cash_movement_id IS NOT NULL
        AND ledger_transaction_id IS NOT NULL AND reference IS NULL AND bank_name IS NULL)
    OR (method = 'BANK_TRANSFER' AND cash_session_id IS NULL AND cash_movement_id IS NULL
        AND ledger_transaction_id IS NULL AND reference IS NOT NULL AND bank_name IS NOT NULL
        AND char_length(btrim(reference)) BETWEEN 4 AND 40 AND char_length(reference) <= 40
        AND char_length(btrim(bank_name)) BETWEEN 1 AND 80 AND char_length(bank_name) <= 80));

-- The shape check now admits a cash payment in status reversed, and the insert trigger of V35 never reads the status of a cash
-- payment: without this guard a payment could be born reversed, with no REVERSAL and no second person. A payment is only ever
-- inserted declared (transfer) or confirmed (cash); reversed is reached by an UPDATE that the status guard ties to an approval.
CREATE FUNCTION payments_payment_not_born_reversed() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
BEGIN
    IF NEW.status = 'reversed' THEN
        RAISE EXCEPTION 'a payment is not inserted reversed' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION payments_payment_not_born_reversed() FROM PUBLIC;
-- Named to sort before payments_payment_before_insert_trg: triggers of one event fire in name order, so this check comes first.
CREATE TRIGGER payments_payment_a_not_born_reversed_trg
    BEFORE INSERT ON payments_payment
    FOR EACH ROW EXECUTE FUNCTION payments_payment_not_born_reversed();

-- ---------------------------------------------------------------------------------------------------------------------
-- cashbox: the movement that a reversal of cash leaves in the session where the money was collected
-- ---------------------------------------------------------------------------------------------------------------------
ALTER TABLE cashbox_movement DROP CONSTRAINT cashbox_movement_type_chk;
ALTER TABLE cashbox_movement ADD CONSTRAINT cashbox_movement_type_chk
    CHECK (type IN ('deposit', 'withdrawal', 'adjustment', 'payment_in', 'payment_out'));
ALTER TABLE cashbox_movement DROP CONSTRAINT cashbox_movement_amount_chk;
ALTER TABLE cashbox_movement ADD CONSTRAINT cashbox_movement_amount_chk CHECK (
    (type IN ('deposit', 'withdrawal', 'payment_in', 'payment_out') AND amount > 0)
    OR (type = 'adjustment' AND amount <> 0));

-- INV-21 as in V34, with one difference: a payment_out is written by the actor of the transaction (the approver of a reversal),
-- who is not the cashier of the session. Every other type is still written by the cashier. payment_out subtracts.
CREATE OR REPLACE FUNCTION cashbox_movement_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    owner_session cashbox_session%ROWTYPE;
    actor         uuid := NULLIF(current_setting('app.actor_id', true), '')::uuid;
    moved         numeric;
BEGIN
    SELECT * INTO owner_session FROM cashbox_session
        WHERE institution_id = NEW.institution_id AND id = NEW.session_id FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a movement names a session of the institution' USING ERRCODE = 'check_violation';
    END IF;
    IF owner_session.status <> 'open' THEN
        RAISE EXCEPTION 'a session that is not open accepts no movement' USING ERRCODE = 'check_violation';
    END IF;
    IF owner_session.currency <> NEW.currency THEN
        RAISE EXCEPTION 'a movement is in the currency of its session' USING ERRCODE = 'check_violation';
    END IF;
    IF actor IS NULL OR NEW.created_by <> actor
            OR (NEW.type <> 'payment_out' AND NEW.created_by <> owner_session.cashier_id) THEN
        RAISE EXCEPTION 'a movement is written by the cashier of its session' USING ERRCODE = 'check_violation';
    END IF;
    SELECT COALESCE(sum(CASE type WHEN 'deposit' THEN amount WHEN 'withdrawal' THEN -amount
                                  WHEN 'payment_out' THEN -amount ELSE amount END), 0)
      INTO moved
      FROM cashbox_movement
     WHERE institution_id = NEW.institution_id AND session_id = NEW.session_id;
    NEW.expected_after := owner_session.opening_float + moved
        + CASE NEW.type WHEN 'deposit' THEN NEW.amount WHEN 'withdrawal' THEN -NEW.amount
                        WHEN 'payment_out' THEN -NEW.amount ELSE NEW.amount END;
    IF NEW.expected_after < 0 THEN
        RAISE EXCEPTION 'the expected amount of a session is never negative' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

-- INV-23 as in V34: the expected amount of a close is recomputed from the rows, now with payment_out subtracting.
CREATE OR REPLACE FUNCTION cashbox_session_close_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    owner_session cashbox_session%ROWTYPE;
    actor         uuid := NULLIF(current_setting('app.actor_id', true), '')::uuid;
    moved         numeric;
BEGIN
    SELECT * INTO owner_session FROM cashbox_session
        WHERE institution_id = NEW.institution_id AND id = NEW.session_id FOR UPDATE;
    IF NOT FOUND OR owner_session.status <> 'open' THEN
        RAISE EXCEPTION 'only an open session is closed' USING ERRCODE = 'check_violation';
    END IF;
    IF actor IS NULL OR NEW.closed_by <> actor OR owner_session.cashier_id <> NEW.closed_by
            OR owner_session.currency <> NEW.currency THEN
        RAISE EXCEPTION 'a session is closed by its cashier, in its currency' USING ERRCODE = 'check_violation';
    END IF;
    SELECT COALESCE(sum(CASE type WHEN 'deposit' THEN amount WHEN 'withdrawal' THEN -amount
                                  WHEN 'payment_out' THEN -amount ELSE amount END), 0)
      INTO moved
      FROM cashbox_movement
     WHERE institution_id = NEW.institution_id AND session_id = NEW.session_id;
    IF NEW.expected_amount <> owner_session.opening_float + moved THEN
        RAISE EXCEPTION 'the expected amount is the opening float plus the movements of the session'
            USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.expected_amount < 0 THEN
        RAISE EXCEPTION 'the expected amount of a session is never negative' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

-- ---------------------------------------------------------------------------------------------------------------------
-- Requests for the reversal of a payment: INSERT-ONLY
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE payments_payment_reversal_request (
    institution_id UUID          NOT NULL,
    id             UUID          NOT NULL,
    payment_id     UUID          NOT NULL,
    -- Copies of the student, the amount and the currency of the payment, so a list can be narrowed and shown without a join; the
    -- trigger compares them with the payment.
    student_id     UUID          NOT NULL,
    amount         NUMERIC(14,4) NOT NULL,
    currency       CHAR(3)       NOT NULL,
    -- Free text that may name a person: it lives only here and in the rejection, never in the ledger or the audit trail (only its
    -- SHA-256 does).
    reason         TEXT          NOT NULL,
    requested_by   UUID          NOT NULL,
    requested_at   TIMESTAMPTZ   NOT NULL DEFAULT clock_timestamp(),
    -- The Idempotency-Key of the request, PERMANENT, with the hash of what it asked.
    request_key    VARCHAR(128)  NOT NULL,
    request_hash   CHAR(64)      NOT NULL,
    CONSTRAINT payments_payment_reversal_request_pk PRIMARY KEY (institution_id, id),
    CONSTRAINT payments_payment_reversal_request_payment_fk FOREIGN KEY (institution_id, payment_id)
        REFERENCES payments_payment (institution_id, id),
    CONSTRAINT payments_payment_reversal_request_student_fk FOREIGN KEY (institution_id, student_id)
        REFERENCES students_student (institution_id, id),
    CONSTRAINT payments_payment_reversal_request_key_uq UNIQUE (institution_id, request_key),
    CONSTRAINT payments_payment_reversal_request_currency_chk CHECK (currency IN ('HNL', 'USD')),
    CONSTRAINT payments_payment_reversal_request_amount_chk CHECK (amount > 0 AND amount = round(amount, 2)),
    CONSTRAINT payments_payment_reversal_request_reason_chk CHECK (char_length(btrim(reason)) BETWEEN 20 AND 500
        AND char_length(reason) <= 500),
    CONSTRAINT payments_payment_reversal_request_key_chk CHECK (request_key ~ '^[!-~]{1,128}$'),
    CONSTRAINT payments_payment_reversal_request_hash_chk CHECK (request_hash ~ '^[0-9a-f]{64}$')
);

CREATE INDEX payments_payment_reversal_request_payment_idx
    ON payments_payment_reversal_request (institution_id, payment_id, requested_at DESC);
CREATE INDEX payments_payment_reversal_request_listing_idx
    ON payments_payment_reversal_request (institution_id, requested_at DESC, id);

-- ---------------------------------------------------------------------------------------------------------------------
-- Decisions on a request: INSERT-ONLY. One approval or rejection per request, forever.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE payments_payment_reversal_decision (
    institution_id        UUID         NOT NULL,
    id                    UUID         NOT NULL,
    request_id            UUID         NOT NULL,
    decision              TEXT         NOT NULL,
    -- Only a rejection carries a reason; it is free text that may name a person and is never copied to the audit trail.
    reason                TEXT,
    -- Only an approval names the REVERSAL transaction it posted, and the payment_out movement when the payment was cash.
    ledger_transaction_id UUID,
    cash_movement_id      UUID,
    decided_by            UUID         NOT NULL,
    decided_at            TIMESTAMPTZ  NOT NULL DEFAULT clock_timestamp(),
    request_key           VARCHAR(128) NOT NULL,
    request_hash          CHAR(64)     NOT NULL,
    CONSTRAINT payments_payment_reversal_decision_pk PRIMARY KEY (institution_id, id),
    CONSTRAINT payments_payment_reversal_decision_request_fk FOREIGN KEY (institution_id, request_id)
        REFERENCES payments_payment_reversal_request (institution_id, id),
    CONSTRAINT payments_payment_reversal_decision_ledger_fk FOREIGN KEY (institution_id, ledger_transaction_id)
        REFERENCES ledger_transaction (institution_id, id),
    CONSTRAINT payments_payment_reversal_decision_movement_fk FOREIGN KEY (institution_id, cash_movement_id)
        REFERENCES cashbox_movement (institution_id, id),
    -- A request is decided once, a transaction and a movement are the result of one approval, and a key is used once.
    CONSTRAINT payments_payment_reversal_decision_request_uq UNIQUE (institution_id, request_id),
    CONSTRAINT payments_payment_reversal_decision_ledger_uq UNIQUE (institution_id, ledger_transaction_id),
    CONSTRAINT payments_payment_reversal_decision_movement_uq UNIQUE (institution_id, cash_movement_id),
    CONSTRAINT payments_payment_reversal_decision_key_uq UNIQUE (institution_id, request_key),
    CONSTRAINT payments_payment_reversal_decision_kind_chk CHECK (decision IN ('APPROVED', 'REJECTED')),
    CONSTRAINT payments_payment_reversal_decision_shape_chk CHECK (
        (decision = 'APPROVED' AND reason IS NULL AND ledger_transaction_id IS NOT NULL)
        OR (decision = 'REJECTED' AND ledger_transaction_id IS NULL AND cash_movement_id IS NULL AND reason IS NOT NULL
            AND char_length(btrim(reason)) BETWEEN 20 AND 500 AND char_length(reason) <= 500)),
    CONSTRAINT payments_payment_reversal_decision_key_chk CHECK (request_key ~ '^[!-~]{1,128}$'),
    CONSTRAINT payments_payment_reversal_decision_hash_chk CHECK (request_hash ~ '^[0-9a-f]{64}$')
);

-- ---------------------------------------------------------------------------------------------------------------------
-- Guards
-- ---------------------------------------------------------------------------------------------------------------------

-- A request: written by the account of the session, for a confirmed payment, with its student, amount and currency; a cash payment
-- only while the session where it was collected is open; one pending request per payment. The row of the payment is locked, so two
-- requests for the same payment take turns and the second one sees the first.
CREATE FUNCTION payments_reversal_request_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    actor         uuid := NULLIF(current_setting('app.actor_id', true), '')::uuid;
    target        payments_payment%ROWTYPE;
    owner_session cashbox_session%ROWTYPE;
BEGIN
    IF actor IS NULL OR NEW.requested_by <> actor THEN
        RAISE EXCEPTION 'a request is written by its author' USING ERRCODE = 'check_violation';
    END IF;
    SELECT * INTO target FROM payments_payment
        WHERE institution_id = NEW.institution_id AND id = NEW.payment_id FOR UPDATE;
    IF NOT FOUND OR target.student_id <> NEW.student_id OR target.amount <> NEW.amount OR target.currency <> NEW.currency THEN
        RAISE EXCEPTION 'a reversal is requested for a payment of the institution, with its student, amount and currency'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_payment_reversal_request_payment_chk';
    END IF;
    IF target.status <> 'confirmed' THEN
        RAISE EXCEPTION 'only a confirmed payment is reversed'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_payment_reversal_request_status_chk';
    END IF;
    IF target.method = 'CASH' THEN
        SELECT * INTO owner_session FROM cashbox_session
            WHERE institution_id = target.institution_id AND id = target.cash_session_id;
        IF NOT FOUND OR owner_session.status <> 'open' THEN
            RAISE EXCEPTION 'a cash payment is reversed only while the session where it was collected is open'
                USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_payment_reversal_request_session_chk';
        END IF;
    END IF;
    IF EXISTS (SELECT 1 FROM payments_payment_reversal_request r
                WHERE r.institution_id = NEW.institution_id AND r.payment_id = NEW.payment_id
                  AND r.requested_at > NEW.requested_at - interval '72 hours'
                  AND NOT EXISTS (SELECT 1 FROM payments_payment_reversal_decision d
                                   WHERE d.institution_id = r.institution_id AND d.request_id = r.id)) THEN
        RAISE EXCEPTION 'a payment has one pending reversal request at a time'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_payment_reversal_request_pending_chk';
    END IF;
    RETURN NEW;
END;
$$;

-- A decision: the author is the one of the session, it is not the author of the request, it comes within 72 hours, and an approval
-- names the REVERSAL this database transaction posted for the payment (and the payment_out movement of a cash payment).
CREATE FUNCTION payments_reversal_decision_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    actor       uuid := NULLIF(current_setting('app.actor_id', true), '')::uuid;
    asked       payments_payment_reversal_request%ROWTYPE;
    target      payments_payment%ROWTYPE;
    posting     ledger_transaction%ROWTYPE;
    moved       cashbox_movement%ROWTYPE;
    original_tx uuid;
    debits      numeric;
BEGIN
    SELECT * INTO asked FROM payments_payment_reversal_request
        WHERE institution_id = NEW.institution_id AND id = NEW.request_id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a decision names a request of the institution' USING ERRCODE = 'check_violation';
    END IF;
    IF actor IS NULL OR NEW.decided_by <> actor THEN
        RAISE EXCEPTION 'a decision is written by its author' USING ERRCODE = 'check_violation';
    END IF;
    IF asked.requested_by = NEW.decided_by THEN
        RAISE EXCEPTION 'the one who requests a reversal never approves or rejects it'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_payment_reversal_decision_self_chk';
    END IF;
    IF NEW.decided_at < asked.requested_at OR NEW.decided_at > asked.requested_at + interval '72 hours' THEN
        RAISE EXCEPTION 'a request is decided within 72 hours of its request'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_payment_reversal_decision_window_chk';
    END IF;
    IF NEW.decision = 'APPROVED' THEN
        SELECT * INTO target FROM payments_payment
            WHERE institution_id = NEW.institution_id AND id = asked.payment_id FOR UPDATE;
        IF NOT FOUND OR target.status <> 'confirmed' THEN
            RAISE EXCEPTION 'only a confirmed payment is reversed'
                USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_payment_reversal_decision_status_chk';
        END IF;
        IF target.method = 'CASH' THEN
            original_tx := target.ledger_transaction_id;
        ELSE
            SELECT ledger_transaction_id INTO original_tx FROM payments_payment_decision
                WHERE institution_id = NEW.institution_id AND payment_id = target.id AND decision = 'confirmed';
        END IF;
        SELECT * INTO posting FROM ledger_transaction
            WHERE institution_id = NEW.institution_id AND id = NEW.ledger_transaction_id;
        IF NOT FOUND
                OR posting.kind <> 'REVERSAL'
                OR posting.source_module <> 'payments'
                OR posting.source_ref_id IS DISTINCT FROM target.id
                OR posting.reverses_transaction_id IS DISTINCT FROM original_tx
                OR posting.created_by <> NEW.decided_by
                OR posting.posting_xid <> pg_current_xact_id()::text::bigint
                OR posting.effective_on <> (NEW.decided_at AT TIME ZONE 'America/Tegucigalpa')::date THEN
            RAISE EXCEPTION 'an approval names the REVERSAL that this database transaction posted for the payment, dated the day of the approval'
                USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_payment_reversal_decision_posting_chk';
        END IF;
        SELECT COALESCE(sum(amount), 0) INTO debits FROM ledger_entry
            WHERE institution_id = NEW.institution_id AND transaction_id = NEW.ledger_transaction_id AND side = 'DEBIT';
        IF debits <> target.amount THEN
            RAISE EXCEPTION 'the reversal of a payment is for the whole amount of the payment'
                USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_payment_reversal_decision_amount_chk';
        END IF;
        IF target.method = 'CASH' THEN
            SELECT * INTO moved FROM cashbox_movement
                WHERE institution_id = NEW.institution_id AND id = NEW.cash_movement_id;
            IF NOT FOUND OR moved.type <> 'payment_out' OR moved.session_id <> target.cash_session_id
                    OR moved.amount <> target.amount OR moved.currency <> target.currency
                    OR moved.created_by <> NEW.decided_by THEN
                RAISE EXCEPTION 'the reversal of a cash payment leaves one payment_out movement of the same amount in its session'
                    USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_payment_reversal_decision_movement_chk';
            END IF;
        ELSIF NEW.cash_movement_id IS NOT NULL THEN
            RAISE EXCEPTION 'the reversal of a transfer touches no cash'
                USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_payment_reversal_decision_movement_chk';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

-- By the end of the transaction every REVERSAL of the payments module is the one an approval names: no reversal without a second
-- person.
CREATE FUNCTION payments_reversal_posting_is_approved() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM payments_payment_reversal_decision d
                    WHERE d.institution_id = NEW.institution_id AND d.ledger_transaction_id = NEW.id
                      AND d.decision = 'APPROVED') THEN
        RAISE EXCEPTION 'a reversal of the payments is the result of an approved request'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_reversal_approved_chk';
    END IF;
    RETURN NULL;
END;
$$;

-- By the end of the transaction every payment_out movement is the one an approval claims: no cash leaves a session on its own.
CREATE FUNCTION payments_reversal_payment_out_is_claimed() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
BEGIN
    IF NEW.type = 'payment_out' AND NOT EXISTS (SELECT 1 FROM payments_payment_reversal_decision d
            WHERE d.institution_id = NEW.institution_id AND d.cash_movement_id = NEW.id AND d.decision = 'APPROVED') THEN
        RAISE EXCEPTION 'a payment_out movement is claimed by an approved reversal' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$;

-- An approval agrees with the status of its payment at COMMIT: the payment is reversed. The status moves in a statement after the
-- decision is inserted, so this is a deferred constraint trigger: an approval written without the move of the status never commits.
CREATE FUNCTION payments_reversal_decision_has_status() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
BEGIN
    IF NEW.decision = 'APPROVED' AND NOT EXISTS (
            SELECT 1 FROM payments_payment_reversal_request r
              JOIN payments_payment p ON p.institution_id = r.institution_id AND p.id = r.payment_id
             WHERE r.institution_id = NEW.institution_id AND r.id = NEW.request_id AND p.status = 'reversed') THEN
        RAISE EXCEPTION 'an approval is committed with its payment moved to reversed' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$;

-- The status moves forward, once, with the record that justifies it: declared to confirmed or rejected with the decision on the
-- transfer (V35), and now confirmed to reversed with an approved reversal whose REVERSAL was posted in this very transaction.
-- Nothing else changes.
CREATE OR REPLACE FUNCTION payments_payment_status_guard() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    decided  text;
    expected text := NEW.status;
BEGIN
    IF (NEW.institution_id, NEW.id, NEW.student_id, NEW.guardian_id, NEW.method, NEW.amount, NEW.currency, NEW.received_on,
            NEW.reference, NEW.bank_name, NEW.notes, NEW.cash_session_id, NEW.cash_movement_id, NEW.ledger_transaction_id,
            NEW.registered_by, NEW.registered_at, NEW.request_key, NEW.request_hash)
        IS DISTINCT FROM
       (OLD.institution_id, OLD.id, OLD.student_id, OLD.guardian_id, OLD.method, OLD.amount, OLD.currency, OLD.received_on,
            OLD.reference, OLD.bank_name, OLD.notes, OLD.cash_session_id, OLD.cash_movement_id, OLD.ledger_transaction_id,
            OLD.registered_by, OLD.registered_at, OLD.request_key, OLD.request_hash) THEN
        RAISE EXCEPTION 'only the status of a payment changes' USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.status = 'declared' AND NEW.status IN ('confirmed', 'rejected') THEN
        SELECT decision INTO decided FROM payments_payment_decision
            WHERE institution_id = NEW.institution_id AND payment_id = NEW.id;
        IF NOT FOUND OR decided <> expected THEN
            RAISE EXCEPTION 'a payment leaves declared with the decision that its new status asks'
                USING ERRCODE = 'restrict_violation';
        END IF;
    ELSIF OLD.status = 'confirmed' AND NEW.status = 'reversed' THEN
        IF NOT EXISTS (
                SELECT 1 FROM payments_payment_reversal_request r
                  JOIN payments_payment_reversal_decision d ON d.institution_id = r.institution_id AND d.request_id = r.id
                  JOIN ledger_transaction t ON t.institution_id = d.institution_id AND t.id = d.ledger_transaction_id
                 WHERE r.institution_id = NEW.institution_id AND r.payment_id = NEW.id AND d.decision = 'APPROVED'
                   AND t.kind = 'REVERSAL' AND t.posting_xid = pg_current_xact_id()::text::bigint) THEN
            RAISE EXCEPTION 'a payment is reversed with an approval whose reversal was posted in this transaction'
                USING ERRCODE = 'restrict_violation';
        END IF;
    ELSE
        RAISE EXCEPTION 'a payment status moves forward only: % to % is refused', OLD.status, NEW.status
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

-- INV-17 as in V35, but the allocations of a reversed payment stop counting: they stay as rows and the charge can be paid again.
CREATE OR REPLACE FUNCTION payments_allocation_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    paid       payments_payment%ROWTYPE;
    owed       charges_charge%ROWTYPE;
    taken      numeric;
    paid_so_far numeric;
BEGIN
    SELECT * INTO paid FROM payments_payment
        WHERE institution_id = NEW.institution_id AND id = NEW.payment_id;
    IF NOT FOUND OR paid.status <> 'confirmed' THEN
        RAISE EXCEPTION 'only a confirmed payment is allocated' USING ERRCODE = 'check_violation';
    END IF;
    SELECT * INTO owed FROM charges_charge WHERE institution_id = NEW.institution_id AND id = NEW.charge_id;
    IF NOT FOUND OR owed.student_id <> paid.student_id OR owed.total_currency <> NEW.currency
            OR paid.currency <> NEW.currency THEN
        RAISE EXCEPTION 'a payment is allocated to a charge of its own student, in its own currency'
            USING ERRCODE = 'check_violation';
    END IF;
    PERFORM 1 FROM ledger_student_account
        WHERE institution_id = NEW.institution_id AND student_id = paid.student_id AND currency = NEW.currency FOR UPDATE;
    IF EXISTS (SELECT 1 FROM charges_charge_void WHERE institution_id = NEW.institution_id AND charge_id = NEW.charge_id) THEN
        RAISE EXCEPTION 'a voided charge receives no allocation' USING ERRCODE = 'check_violation';
    END IF;
    SELECT COALESCE(sum(a.amount), 0) INTO taken
      FROM payments_payment_allocation a
      JOIN payments_payment p ON p.institution_id = a.institution_id AND p.id = a.payment_id
     WHERE a.institution_id = NEW.institution_id AND a.charge_id = NEW.charge_id AND p.status <> 'reversed';
    IF taken + NEW.amount > owed.total_amount THEN
        RAISE EXCEPTION 'the allocations of a charge never exceed its total' USING ERRCODE = 'check_violation';
    END IF;
    SELECT COALESCE(sum(amount), 0) INTO paid_so_far FROM payments_payment_allocation
        WHERE institution_id = NEW.institution_id AND payment_id = NEW.payment_id;
    IF paid_so_far + NEW.amount > paid.amount THEN
        RAISE EXCEPTION 'the allocations of a payment never exceed its amount' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

-- A charge whose allocations all belong to reversed payments is voided like a charge nobody paid. The lock comes first, as in V35.
CREATE OR REPLACE FUNCTION payments_charge_void_guard() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    voided charges_charge%ROWTYPE;
BEGIN
    SELECT * INTO voided FROM charges_charge WHERE institution_id = NEW.institution_id AND id = NEW.charge_id;
    IF FOUND THEN
        PERFORM 1 FROM ledger_student_account
            WHERE institution_id = NEW.institution_id AND student_id = voided.student_id
                AND currency = voided.total_currency FOR UPDATE;
    END IF;
    IF EXISTS (SELECT 1 FROM payments_payment_allocation a
                 JOIN payments_payment p ON p.institution_id = a.institution_id AND p.id = a.payment_id
                WHERE a.institution_id = NEW.institution_id AND a.charge_id = NEW.charge_id AND p.status <> 'reversed') THEN
        RAISE EXCEPTION 'a charge with payments is not voided' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION payments_reversal_request_before_insert() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_reversal_decision_before_insert() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_reversal_posting_is_approved() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_reversal_payment_out_is_claimed() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_reversal_decision_has_status() FROM PUBLIC;

CREATE TRIGGER payments_payment_reversal_request_before_insert_trg
    BEFORE INSERT ON payments_payment_reversal_request
    FOR EACH ROW EXECUTE FUNCTION payments_reversal_request_before_insert();
CREATE TRIGGER payments_payment_reversal_request_append_only_trg
    BEFORE UPDATE OR DELETE ON payments_payment_reversal_request
    FOR EACH ROW EXECUTE FUNCTION payments_append_only_guard();
CREATE TRIGGER payments_payment_reversal_request_truncate_trg
    BEFORE TRUNCATE ON payments_payment_reversal_request
    FOR EACH STATEMENT EXECUTE FUNCTION payments_append_only_guard();
CREATE TRIGGER payments_payment_reversal_decision_before_insert_trg
    BEFORE INSERT ON payments_payment_reversal_decision
    FOR EACH ROW EXECUTE FUNCTION payments_reversal_decision_before_insert();
CREATE TRIGGER payments_payment_reversal_decision_append_only_trg
    BEFORE UPDATE OR DELETE ON payments_payment_reversal_decision
    FOR EACH ROW EXECUTE FUNCTION payments_append_only_guard();
CREATE TRIGGER payments_payment_reversal_decision_truncate_trg
    BEFORE TRUNCATE ON payments_payment_reversal_decision
    FOR EACH STATEMENT EXECUTE FUNCTION payments_append_only_guard();
CREATE CONSTRAINT TRIGGER payments_reversal_approved_trg
    AFTER INSERT ON ledger_transaction
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW WHEN (NEW.kind = 'REVERSAL' AND NEW.source_module = 'payments')
    EXECUTE FUNCTION payments_reversal_posting_is_approved();
CREATE CONSTRAINT TRIGGER payments_reversal_payment_out_claimed_trg
    AFTER INSERT ON cashbox_movement
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW WHEN (NEW.type = 'payment_out')
    EXECUTE FUNCTION payments_reversal_payment_out_is_claimed();
CREATE CONSTRAINT TRIGGER payments_reversal_decision_has_status_trg
    AFTER INSERT ON payments_payment_reversal_decision
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION payments_reversal_decision_has_status();

-- ---------------------------------------------------------------------------------------------------------------------
-- Row-level security and privileges
-- ---------------------------------------------------------------------------------------------------------------------
ALTER TABLE payments_payment_reversal_request  ENABLE ROW LEVEL SECURITY;
ALTER TABLE payments_payment_reversal_request  FORCE  ROW LEVEL SECURITY;
ALTER TABLE payments_payment_reversal_decision ENABLE ROW LEVEL SECURITY;
ALTER TABLE payments_payment_reversal_decision FORCE  ROW LEVEL SECURITY;

CREATE POLICY payments_payment_reversal_request_institution_isolation ON payments_payment_reversal_request
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);
CREATE POLICY payments_payment_reversal_decision_institution_isolation ON payments_payment_reversal_decision
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);

REVOKE ALL ON payments_payment_reversal_request  FROM PUBLIC;
REVOKE ALL ON payments_payment_reversal_decision FROM PUBLIC;

GRANT SELECT, INSERT ON payments_payment_reversal_request  TO confia_admin_app;
GRANT SELECT, INSERT ON payments_payment_reversal_decision TO confia_admin_app;
GRANT SELECT ON payments_payment_reversal_request  TO confia_readonly;
GRANT SELECT ON payments_payment_reversal_decision TO confia_readonly;
-- confia_portal_app: no grant, staff data. confia_owner: schema owner, without BYPASSRLS, and bound by every trigger above.
