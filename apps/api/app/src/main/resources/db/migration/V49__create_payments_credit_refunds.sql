-- Forty-ninth migration (F4, payments cut 6; docs/cortes/payments-credit-refund.md). Adds to the payments module the refund of the
-- credit balance of a student to a guardian, in cash or by bank transfer, in three steps by two or three different people: a request
-- that touches no account, an insert-only decision of ANOTHER person that, when it approves, RESERVES the amount through lines that
-- name the payments of the student it is taken from, oldest first, and the delivery, when the money really leaves, that names the
-- REFUND transaction of the ledger posted in the same database transaction (it debits the receivable sub-account of the student and
-- credits the cash or the bank account of the payments map) and, for cash, the refund_out movement left in the open session of the
-- cashier who delivers. An approved refund that was not delivered can be cancelled by an insert-only cancellation, which releases the
-- reservation. Nothing is edited and nothing is deleted: the state of a request (PENDING, APPROVED, REJECTED, EXPIRED after 72 hours,
-- CANCELLED, DELIVERED) is DERIVED from its records and from the clock, never stored.
--
-- THE DATABASE REFUSES, to every role including the owner:
--   * an UPDATE, a DELETE or a TRUNCATE of a request, a decision, a line, a cancellation or a delivery;
--   * a record written by an account other than the one of the session (a record is its author's);
--   * a second decision, a second cancellation or a second delivery on a request, and a second use of a key (a key is permanent);
--   * an approval or a rejection by the account that made the request (segregation of duties, docs/03-seguridad.md 5.3);
--   * a decision more than 72 hours after the request, or before it;
--   * a line that is not of a confirmed payment of the student of the request, in its currency, or that is added outside the
--     transaction of its approval, and an approval that, by the end of the transaction, is not the exact sum of its lines;
--   * INV-18 extended: the allocations of a payment PLUS the lines of the refunds approved and not cancelled never exceed the amount
--     of the payment, whoever writes the allocation or the line (the sub-account of the student is locked first, in both guards);
--   * the cancellation of a refund that was not approved or that was already delivered, and the delivery of a refund that was not
--     approved or was cancelled (the request is serialized with an advisory lock, so a cancellation and a delivery that race
--     cannot both commit);
--   * a delivery without the REFUND this database transaction posted for it (kind, source, request, author, day in
--     America/Tegucigalpa) with exactly two entries: a debit of the amount to the sub-account of the student and a credit of the same
--     amount to the cash account (or the bank account, for a transfer) of the map of payments, in the currency of the request;
--   * a cash delivery without the refund_out movement of the same amount in the OPEN session of the cashier who delivers, a transfer
--     with a movement or without bank and reference, and a delivery that is not stamped now;
--   * a REFUND of the ledger, or a refund_out movement of cashbox, that no delivery names by the end of the database transaction
--     (deferred constraint triggers): money never leaves without a record of who handed it over;
--   * the reversal of a payment (confirmed to reversed) while a line of an approved, not cancelled refund names it: the credit that
--     was reserved or paid out is not given back by reversing the payment (the status guard of V48 is replaced).
-- The expected cash of a session subtracts refund_out like a withdrawal and never ends below zero (INV-23).
--
-- Trigger functions are SECURITY INVOKER with a fixed search_path and no PUBLIC execute. The institution comes from the session,
-- never from a request: forced row-level security keeps one institution from reading or writing another.

-- ---------------------------------------------------------------------------------------------------------------------
-- ledger: the kind of the transaction that gives the credit of a student back
-- ---------------------------------------------------------------------------------------------------------------------
ALTER TABLE ledger_transaction DROP CONSTRAINT ledger_transaction_kind_chk;
ALTER TABLE ledger_transaction ADD CONSTRAINT ledger_transaction_kind_chk CHECK (kind IN ('CHARGE', 'DISCOUNT', 'PAYMENT',
    'LATE_FEE', 'CREDIT_NOTE', 'REVERSAL', 'ADJUSTMENT', 'WRITE_OFF', 'CREDIT_TRANSFER', 'REFUND'));

-- ---------------------------------------------------------------------------------------------------------------------
-- cashbox: the movement that the delivery of a cash refund leaves in the open session of the cashier
-- ---------------------------------------------------------------------------------------------------------------------
ALTER TABLE cashbox_movement DROP CONSTRAINT cashbox_movement_type_chk;
ALTER TABLE cashbox_movement ADD CONSTRAINT cashbox_movement_type_chk
    CHECK (type IN ('deposit', 'withdrawal', 'adjustment', 'payment_in', 'payment_out', 'refund_out'));
ALTER TABLE cashbox_movement DROP CONSTRAINT cashbox_movement_amount_chk;
ALTER TABLE cashbox_movement ADD CONSTRAINT cashbox_movement_amount_chk CHECK (
    (type IN ('deposit', 'withdrawal', 'payment_in', 'payment_out', 'refund_out') AND amount > 0)
    OR (type = 'adjustment' AND amount <> 0));

-- INV-21 as in V46: every type is written by the cashier of the session except payment_out, which the approver of a reversal
-- writes. refund_out is the cashier's own: the one who hands the money over. withdrawal, payment_out and refund_out subtract.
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
    SELECT COALESCE(sum(CASE WHEN type IN ('withdrawal', 'payment_out', 'refund_out') THEN -amount ELSE amount END), 0)
      INTO moved
      FROM cashbox_movement
     WHERE institution_id = NEW.institution_id AND session_id = NEW.session_id;
    NEW.expected_after := owner_session.opening_float + moved
        + CASE WHEN NEW.type IN ('withdrawal', 'payment_out', 'refund_out') THEN -NEW.amount ELSE NEW.amount END;
    IF NEW.expected_after < 0 THEN
        RAISE EXCEPTION 'the expected amount of a session is never negative' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

-- INV-23 as in V46: the expected amount of a close is recomputed from the rows, now with refund_out subtracting too.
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
    SELECT COALESCE(sum(CASE WHEN type IN ('withdrawal', 'payment_out', 'refund_out') THEN -amount ELSE amount END), 0)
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
-- Requests for the refund of a credit balance: INSERT-ONLY
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE payments_credit_refund_request (
    institution_id UUID          NOT NULL,
    id             UUID          NOT NULL,
    student_id     UUID          NOT NULL,
    -- The guardian who receives the money; the link with the student is checked by the application through the lookup guardians
    -- publishes, at the request and at the approval.
    guardian_id    UUID          NOT NULL,
    method         TEXT          NOT NULL,
    currency       CHAR(3)       NOT NULL,
    amount         NUMERIC(14,4) NOT NULL,
    -- Free text that may name a person: it lives only here and in the rejection and the cancellation, never in the ledger or the
    -- audit trail (only its SHA-256 does).
    reason         TEXT          NOT NULL,
    requested_by   UUID          NOT NULL,
    requested_at   TIMESTAMPTZ   NOT NULL DEFAULT clock_timestamp(),
    -- The Idempotency-Key of the request, PERMANENT, with the hash of what it asked.
    request_key    VARCHAR(128)  NOT NULL,
    request_hash   CHAR(64)      NOT NULL,
    CONSTRAINT payments_credit_refund_request_pk PRIMARY KEY (institution_id, id),
    CONSTRAINT payments_credit_refund_request_student_fk FOREIGN KEY (institution_id, student_id)
        REFERENCES students_student (institution_id, id),
    CONSTRAINT payments_credit_refund_request_guardian_fk FOREIGN KEY (institution_id, guardian_id)
        REFERENCES guardians_guardian (institution_id, id),
    CONSTRAINT payments_credit_refund_request_key_uq UNIQUE (institution_id, request_key),
    CONSTRAINT payments_credit_refund_request_method_chk CHECK (method IN ('CASH', 'BANK_TRANSFER')),
    CONSTRAINT payments_credit_refund_request_currency_chk CHECK (currency IN ('HNL', 'USD')),
    CONSTRAINT payments_credit_refund_request_amount_chk CHECK (amount > 0 AND amount = round(amount, 2)),
    CONSTRAINT payments_credit_refund_request_reason_chk CHECK (char_length(btrim(reason)) BETWEEN 20 AND 500
        AND char_length(reason) <= 500),
    CONSTRAINT payments_credit_refund_request_key_chk CHECK (request_key ~ '^[!-~]{1,128}$'),
    CONSTRAINT payments_credit_refund_request_hash_chk CHECK (request_hash ~ '^[0-9a-f]{64}$')
);

CREATE INDEX payments_credit_refund_request_student_idx
    ON payments_credit_refund_request (institution_id, student_id, requested_at DESC, id);
CREATE INDEX payments_credit_refund_request_listing_idx
    ON payments_credit_refund_request (institution_id, requested_at DESC, id);

-- ---------------------------------------------------------------------------------------------------------------------
-- Decisions on a request: INSERT-ONLY. One approval or rejection per request, forever.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE payments_credit_refund_decision (
    institution_id UUID         NOT NULL,
    id             UUID         NOT NULL,
    request_id     UUID         NOT NULL,
    decision       TEXT         NOT NULL,
    -- Only a rejection carries a reason; it is free text that may name a person and is never copied to the audit trail.
    reason         TEXT,
    decided_by     UUID         NOT NULL,
    decided_at     TIMESTAMPTZ  NOT NULL DEFAULT clock_timestamp(),
    request_key    VARCHAR(128) NOT NULL,
    request_hash   CHAR(64)     NOT NULL,
    CONSTRAINT payments_credit_refund_decision_pk PRIMARY KEY (institution_id, id),
    CONSTRAINT payments_credit_refund_decision_request_fk FOREIGN KEY (institution_id, request_id)
        REFERENCES payments_credit_refund_request (institution_id, id),
    -- A request is decided once and a key is used once.
    CONSTRAINT payments_credit_refund_decision_request_uq UNIQUE (institution_id, request_id),
    CONSTRAINT payments_credit_refund_decision_key_uq UNIQUE (institution_id, request_key),
    CONSTRAINT payments_credit_refund_decision_kind_chk CHECK (decision IN ('APPROVED', 'REJECTED')),
    CONSTRAINT payments_credit_refund_decision_shape_chk CHECK (
        (decision = 'APPROVED' AND reason IS NULL)
        OR (decision = 'REJECTED' AND reason IS NOT NULL
            AND char_length(btrim(reason)) BETWEEN 20 AND 500 AND char_length(reason) <= 500)),
    CONSTRAINT payments_credit_refund_decision_key_chk CHECK (request_key ~ '^[!-~]{1,128}$'),
    CONSTRAINT payments_credit_refund_decision_hash_chk CHECK (request_hash ~ '^[0-9a-f]{64}$')
);

-- ---------------------------------------------------------------------------------------------------------------------
-- The reservation: the part of each payment an approval takes. INSERT-ONLY.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE payments_credit_refund_line (
    institution_id UUID          NOT NULL,
    decision_id    UUID          NOT NULL,
    payment_id     UUID          NOT NULL,
    currency       CHAR(3)       NOT NULL,
    amount         NUMERIC(14,4) NOT NULL,
    -- The place of the line in the approval, from 1, in the order the plan wrote them (oldest payment first).
    position       INTEGER       NOT NULL,
    CONSTRAINT payments_credit_refund_line_pk PRIMARY KEY (institution_id, decision_id, payment_id),
    CONSTRAINT payments_credit_refund_line_position_uq UNIQUE (institution_id, decision_id, position),
    CONSTRAINT payments_credit_refund_line_decision_fk FOREIGN KEY (institution_id, decision_id)
        REFERENCES payments_credit_refund_decision (institution_id, id),
    CONSTRAINT payments_credit_refund_line_payment_fk FOREIGN KEY (institution_id, payment_id)
        REFERENCES payments_payment (institution_id, id),
    CONSTRAINT payments_credit_refund_line_currency_chk CHECK (currency IN ('HNL', 'USD')),
    CONSTRAINT payments_credit_refund_line_amount_chk CHECK (amount > 0 AND amount = round(amount, 2)),
    CONSTRAINT payments_credit_refund_line_position_chk CHECK (position >= 1)
);

CREATE INDEX payments_credit_refund_line_payment_idx ON payments_credit_refund_line (institution_id, payment_id);

-- ---------------------------------------------------------------------------------------------------------------------
-- Cancellations of an approved refund that was not delivered: INSERT-ONLY. They release the reservation.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE payments_credit_refund_cancellation (
    institution_id UUID         NOT NULL,
    id             UUID         NOT NULL,
    request_id     UUID         NOT NULL,
    reason         TEXT         NOT NULL,
    cancelled_by   UUID         NOT NULL,
    cancelled_at   TIMESTAMPTZ  NOT NULL DEFAULT clock_timestamp(),
    request_key    VARCHAR(128) NOT NULL,
    request_hash   CHAR(64)     NOT NULL,
    CONSTRAINT payments_credit_refund_cancellation_pk PRIMARY KEY (institution_id, id),
    CONSTRAINT payments_credit_refund_cancellation_request_fk FOREIGN KEY (institution_id, request_id)
        REFERENCES payments_credit_refund_request (institution_id, id),
    CONSTRAINT payments_credit_refund_cancellation_request_uq UNIQUE (institution_id, request_id),
    CONSTRAINT payments_credit_refund_cancellation_key_uq UNIQUE (institution_id, request_key),
    CONSTRAINT payments_credit_refund_cancellation_reason_chk CHECK (char_length(btrim(reason)) BETWEEN 20 AND 500
        AND char_length(reason) <= 500),
    CONSTRAINT payments_credit_refund_cancellation_key_chk CHECK (request_key ~ '^[!-~]{1,128}$'),
    CONSTRAINT payments_credit_refund_cancellation_hash_chk CHECK (request_hash ~ '^[0-9a-f]{64}$')
);

-- ---------------------------------------------------------------------------------------------------------------------
-- Deliveries: the moment the money leaves. INSERT-ONLY, once per request, forever.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE payments_credit_refund_delivery (
    institution_id        UUID         NOT NULL,
    id                    UUID         NOT NULL,
    request_id            UUID         NOT NULL,
    -- The REFUND transaction of the ledger posted in the same database transaction.
    ledger_transaction_id UUID         NOT NULL,
    -- Cash: the open session of the cashier who delivers and the refund_out movement it holds. Transfer: neither.
    cash_session_id       UUID,
    cash_movement_id      UUID,
    -- Transfer: the bank and the reference of the transfer, never an account number. Cash: neither.
    bank_name             VARCHAR(80),
    bank_reference        VARCHAR(40),
    delivered_by          UUID         NOT NULL,
    delivered_at          TIMESTAMPTZ  NOT NULL DEFAULT clock_timestamp(),
    request_key           VARCHAR(128) NOT NULL,
    request_hash          CHAR(64)     NOT NULL,
    CONSTRAINT payments_credit_refund_delivery_pk PRIMARY KEY (institution_id, id),
    CONSTRAINT payments_credit_refund_delivery_request_fk FOREIGN KEY (institution_id, request_id)
        REFERENCES payments_credit_refund_request (institution_id, id),
    CONSTRAINT payments_credit_refund_delivery_ledger_fk FOREIGN KEY (institution_id, ledger_transaction_id)
        REFERENCES ledger_transaction (institution_id, id),
    CONSTRAINT payments_credit_refund_delivery_session_fk FOREIGN KEY (institution_id, cash_session_id)
        REFERENCES cashbox_session (institution_id, id),
    CONSTRAINT payments_credit_refund_delivery_movement_fk FOREIGN KEY (institution_id, cash_movement_id)
        REFERENCES cashbox_movement (institution_id, id),
    -- A refund is delivered once, a transaction and a movement are the result of one delivery, and a key is used once.
    CONSTRAINT payments_credit_refund_delivery_request_uq UNIQUE (institution_id, request_id),
    CONSTRAINT payments_credit_refund_delivery_ledger_uq UNIQUE (institution_id, ledger_transaction_id),
    CONSTRAINT payments_credit_refund_delivery_movement_uq UNIQUE (institution_id, cash_movement_id),
    CONSTRAINT payments_credit_refund_delivery_key_uq UNIQUE (institution_id, request_key),
    CONSTRAINT payments_credit_refund_delivery_shape_chk CHECK (
        (cash_session_id IS NOT NULL AND cash_movement_id IS NOT NULL AND bank_name IS NULL AND bank_reference IS NULL)
        OR (cash_session_id IS NULL AND cash_movement_id IS NULL AND bank_name IS NOT NULL AND bank_reference IS NOT NULL
            AND char_length(btrim(bank_name)) >= 1 AND char_length(btrim(bank_reference)) >= 4)),
    CONSTRAINT payments_credit_refund_delivery_key_chk CHECK (request_key ~ '^[!-~]{1,128}$'),
    CONSTRAINT payments_credit_refund_delivery_hash_chk CHECK (request_hash ~ '^[0-9a-f]{64}$')
);

-- ---------------------------------------------------------------------------------------------------------------------
-- Guards
-- ---------------------------------------------------------------------------------------------------------------------

-- A request: written by the account of the session. The student and the guardian are proven to exist by their keys.
CREATE FUNCTION payments_credit_refund_request_before_insert() RETURNS trigger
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
    RETURN NEW;
END;
$$;

-- A decision: the author is the one of the session, it is not the author of the request and it comes within 72 hours.
CREATE FUNCTION payments_credit_refund_decision_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    actor uuid := NULLIF(current_setting('app.actor_id', true), '')::uuid;
    asked payments_credit_refund_request%ROWTYPE;
BEGIN
    SELECT * INTO asked FROM payments_credit_refund_request
        WHERE institution_id = NEW.institution_id AND id = NEW.request_id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a decision names a request of the institution' USING ERRCODE = 'check_violation';
    END IF;
    IF actor IS NULL OR NEW.decided_by <> actor THEN
        RAISE EXCEPTION 'a decision is written by its author' USING ERRCODE = 'check_violation';
    END IF;
    IF asked.requested_by = NEW.decided_by THEN
        RAISE EXCEPTION 'the one who requests a refund never approves or rejects it'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_refund_decision_self_chk';
    END IF;
    IF NEW.decided_at < asked.requested_at OR NEW.decided_at > asked.requested_at + interval '72 hours' THEN
        RAISE EXCEPTION 'a request is decided within 72 hours of its request'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_refund_decision_window_chk';
    END IF;
    RETURN NEW;
END;
$$;

-- A line: of an approval of this very database transaction, for a confirmed payment of the student of the request in its currency.
-- INV-18 extended: what the payment already applied to charges, plus what the refunds approved and not cancelled hold of it, plus
-- this line, never exceeds its amount. The sub-account of the student is locked first, the lock every writer of the credit takes.
CREATE FUNCTION payments_credit_refund_line_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    decided   payments_credit_refund_decision%ROWTYPE;
    asked     payments_credit_refund_request%ROWTYPE;
    paid      payments_payment%ROWTYPE;
    allocated numeric;
    reserved  numeric;
BEGIN
    SELECT * INTO decided FROM payments_credit_refund_decision
        WHERE institution_id = NEW.institution_id AND id = NEW.decision_id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a line names a decision of the institution' USING ERRCODE = 'check_violation';
    END IF;
    IF decided.decision <> 'APPROVED' THEN
        RAISE EXCEPTION 'only an approval has lines'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_refund_line_kind_chk';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM payments_credit_refund_decision d
                    WHERE d.institution_id = NEW.institution_id AND d.id = NEW.decision_id
                      AND d.xmin = pg_current_xact_id()::xid) THEN
        RAISE EXCEPTION 'a line is added only in the transaction of its approval'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_refund_line_decision_xact_chk';
    END IF;
    SELECT * INTO asked FROM payments_credit_refund_request
        WHERE institution_id = NEW.institution_id AND id = decided.request_id;
    SELECT * INTO paid FROM payments_payment WHERE institution_id = NEW.institution_id AND id = NEW.payment_id;
    IF NOT FOUND OR paid.status <> 'confirmed' OR paid.student_id <> asked.student_id
            OR paid.currency <> asked.currency OR NEW.currency <> asked.currency THEN
        RAISE EXCEPTION 'a refund takes only from the confirmed payments of the student, in the currency of the request'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_refund_line_owner_chk';
    END IF;
    PERFORM 1 FROM ledger_student_account
        WHERE institution_id = NEW.institution_id AND student_id = paid.student_id AND currency = NEW.currency
        ORDER BY student_id FOR UPDATE;
    SELECT COALESCE(sum(amount), 0) INTO allocated FROM payments_payment_allocation
        WHERE institution_id = NEW.institution_id AND payment_id = NEW.payment_id;
    SELECT COALESCE(sum(l.amount), 0) INTO reserved
      FROM payments_credit_refund_line l
      JOIN payments_credit_refund_decision d ON d.institution_id = l.institution_id AND d.id = l.decision_id
     WHERE l.institution_id = NEW.institution_id AND l.payment_id = NEW.payment_id
       AND NOT EXISTS (SELECT 1 FROM payments_credit_refund_cancellation c
                        WHERE c.institution_id = d.institution_id AND c.request_id = d.request_id);
    IF allocated + reserved + NEW.amount > paid.amount THEN
        RAISE EXCEPTION 'the allocations and the refunds of a payment never exceed its amount'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_refund_line_amount_exceeds_chk';
    END IF;
    RETURN NEW;
END;
$$;

-- By the end of the transaction an approval is exactly the sum of its lines, which is the amount of its request.
CREATE FUNCTION payments_credit_refund_is_whole() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    held   numeric;
    wanted numeric;
BEGIN
    SELECT COALESCE(sum(amount), 0) INTO held FROM payments_credit_refund_line
        WHERE institution_id = NEW.institution_id AND decision_id = NEW.id;
    SELECT amount INTO wanted FROM payments_credit_refund_request
        WHERE institution_id = NEW.institution_id AND id = NEW.request_id;
    IF held <> wanted THEN
        RAISE EXCEPTION 'an approved refund is the sum of the lines that reserve it'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_refund_total_chk';
    END IF;
    RETURN NULL;
END;
$$;

-- A cancellation: written by the account of the session, of an approved refund that nobody delivered. The request is serialized with
-- an advisory lock (the table is insert-only, so there is no row to lock), so a cancellation and a delivery that race take turns
-- and the one that commits second sees the other.
CREATE FUNCTION payments_credit_refund_cancellation_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    actor   uuid := NULLIF(current_setting('app.actor_id', true), '')::uuid;
    decided payments_credit_refund_decision%ROWTYPE;
BEGIN
    PERFORM pg_advisory_xact_lock(hashtextextended('payments_credit_refund:' || NEW.request_id::text, 0));
    IF actor IS NULL OR NEW.cancelled_by <> actor THEN
        RAISE EXCEPTION 'a cancellation is written by its author' USING ERRCODE = 'check_violation';
    END IF;
    SELECT * INTO decided FROM payments_credit_refund_decision
        WHERE institution_id = NEW.institution_id AND request_id = NEW.request_id;
    IF NOT FOUND OR decided.decision <> 'APPROVED' OR NEW.cancelled_at < decided.decided_at THEN
        RAISE EXCEPTION 'only an approved refund is cancelled'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_refund_cancellation_approved_chk';
    END IF;
    IF EXISTS (SELECT 1 FROM payments_credit_refund_delivery
                WHERE institution_id = NEW.institution_id AND request_id = NEW.request_id) THEN
        RAISE EXCEPTION 'a refund that was delivered is not cancelled'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_refund_cancellation_delivered_chk';
    END IF;
    RETURN NEW;
END;
$$;

-- A delivery: written by the account of the session, stamped now, of an approved refund that was not cancelled, with the REFUND this
-- database transaction posted for it (two entries: the debit of the receivable sub-account of the student and the credit of the cash
-- or the bank account of the map of payments) and, for cash, the refund_out movement of the same amount in the open session of the
-- cashier who delivers.
CREATE FUNCTION payments_credit_refund_delivery_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    actor         uuid := NULLIF(current_setting('app.actor_id', true), '')::uuid;
    asked         payments_credit_refund_request%ROWTYPE;
    decided       payments_credit_refund_decision%ROWTYPE;
    posting       ledger_transaction%ROWTYPE;
    mapped        uuid;
    owner_session cashbox_session%ROWTYPE;
    moved         cashbox_movement%ROWTYPE;
    entries       integer;
    matched       integer;
BEGIN
    PERFORM pg_advisory_xact_lock(hashtextextended('payments_credit_refund:' || NEW.request_id::text, 0));
    SELECT * INTO asked FROM payments_credit_refund_request
        WHERE institution_id = NEW.institution_id AND id = NEW.request_id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a delivery names a request of the institution' USING ERRCODE = 'check_violation';
    END IF;
    IF actor IS NULL OR NEW.delivered_by <> actor THEN
        RAISE EXCEPTION 'a delivery is written by its author' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.delivered_at NOT BETWEEN clock_timestamp() - interval '1 minute' AND clock_timestamp() + interval '1 minute' THEN
        RAISE EXCEPTION 'a refund is delivered now' USING ERRCODE = 'check_violation';
    END IF;
    SELECT * INTO decided FROM payments_credit_refund_decision
        WHERE institution_id = NEW.institution_id AND request_id = NEW.request_id;
    IF NOT FOUND OR decided.decision <> 'APPROVED' OR NEW.delivered_at < decided.decided_at THEN
        RAISE EXCEPTION 'only an approved refund is delivered'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_refund_delivery_approved_chk';
    END IF;
    IF EXISTS (SELECT 1 FROM payments_credit_refund_cancellation
                WHERE institution_id = NEW.institution_id AND request_id = NEW.request_id) THEN
        RAISE EXCEPTION 'a cancelled refund is not delivered'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_refund_delivery_cancelled_chk';
    END IF;
    IF (asked.method = 'CASH') <> (NEW.cash_session_id IS NOT NULL) THEN
        RAISE EXCEPTION 'cash is delivered with a cash movement and a transfer with its bank and reference'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_refund_delivery_method_chk';
    END IF;
    SELECT * INTO posting FROM ledger_transaction
        WHERE institution_id = NEW.institution_id AND id = NEW.ledger_transaction_id;
    IF NOT FOUND
            OR posting.kind <> 'REFUND'
            OR posting.source_module <> 'payments'
            OR posting.source_ref_id IS DISTINCT FROM asked.id
            OR posting.created_by <> NEW.delivered_by
            OR posting.posting_xid <> pg_current_xact_id()::text::bigint
            OR posting.effective_on <> (NEW.delivered_at AT TIME ZONE 'America/Tegucigalpa')::date THEN
        RAISE EXCEPTION 'a delivery names the REFUND that this database transaction posted for the request, dated the day of the delivery'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_refund_delivery_posting_chk';
    END IF;
    SELECT ledger_account_id INTO mapped FROM payments_posting_account
        WHERE institution_id = NEW.institution_id AND purpose = CASE asked.method WHEN 'CASH' THEN 'CASH' ELSE 'BANK' END;
    SELECT count(*) INTO entries FROM ledger_entry
        WHERE institution_id = NEW.institution_id AND transaction_id = NEW.ledger_transaction_id;
    SELECT count(*) INTO matched FROM ledger_entry e
        LEFT JOIN ledger_student_account s ON s.institution_id = e.institution_id AND s.id = e.student_account_id
        WHERE e.institution_id = NEW.institution_id AND e.transaction_id = NEW.ledger_transaction_id
          AND e.amount = asked.amount AND e.currency = asked.currency
          AND ((e.side = 'DEBIT' AND s.student_id = asked.student_id)
               OR (e.side = 'CREDIT' AND e.student_account_id IS NULL AND e.account_id = mapped));
    IF entries <> 2 OR matched <> 2 THEN
        RAISE EXCEPTION 'a refund debits the student and credits the cash or the bank account of the map for the whole amount of the request'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_refund_delivery_entries_chk';
    END IF;
    IF asked.method = 'CASH' THEN
        SELECT * INTO owner_session FROM cashbox_session
            WHERE institution_id = NEW.institution_id AND id = NEW.cash_session_id;
        IF NOT FOUND OR owner_session.status <> 'open' OR owner_session.cashier_id <> NEW.delivered_by
                OR owner_session.currency <> asked.currency THEN
            RAISE EXCEPTION 'cash is handed over from the open session of the cashier who delivers'
                USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_refund_delivery_session_chk';
        END IF;
        SELECT * INTO moved FROM cashbox_movement
            WHERE institution_id = NEW.institution_id AND id = NEW.cash_movement_id;
        IF NOT FOUND OR moved.type <> 'refund_out' OR moved.session_id <> NEW.cash_session_id
                OR moved.amount <> asked.amount OR moved.currency <> asked.currency OR moved.created_by <> NEW.delivered_by THEN
            RAISE EXCEPTION 'a cash refund leaves one refund_out movement of the same amount in the session of the cashier'
                USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_refund_delivery_movement_chk';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

-- By the end of the transaction every REFUND of the ledger is the one a delivery names: no credit leaves without a record of who
-- handed the money over.
CREATE FUNCTION payments_credit_refund_posting_is_delivered() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM payments_credit_refund_delivery d
                    WHERE d.institution_id = NEW.institution_id AND d.ledger_transaction_id = NEW.id) THEN
        RAISE EXCEPTION 'a refund of the ledger is the result of a delivery of an approved request'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_refund_delivered_chk';
    END IF;
    RETURN NULL;
END;
$$;

-- By the end of the transaction every refund_out movement is the one a delivery names.
CREATE FUNCTION payments_credit_refund_out_is_claimed() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
BEGIN
    IF NEW.type = 'refund_out' AND NOT EXISTS (SELECT 1 FROM payments_credit_refund_delivery d
                                                 WHERE d.institution_id = NEW.institution_id AND d.cash_movement_id = NEW.id) THEN
        RAISE EXCEPTION 'a refund_out movement is claimed by the delivery of a refund' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$;

-- INV-17 and INV-18 as in V48, with one difference: what the refunds approved and not cancelled hold of a payment counts together
-- with its allocations, so a payment never applies more than its amount minus what a refund reserved.
CREATE OR REPLACE FUNCTION payments_allocation_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    paid        payments_payment%ROWTYPE;
    owed        charges_charge%ROWTYPE;
    taken       numeric;
    paid_so_far numeric;
    reserved    numeric;
BEGIN
    SELECT * INTO paid FROM payments_payment
        WHERE institution_id = NEW.institution_id AND id = NEW.payment_id;
    IF NOT FOUND OR paid.status <> 'confirmed' THEN
        RAISE EXCEPTION 'only a confirmed payment is allocated' USING ERRCODE = 'check_violation';
    END IF;
    SELECT * INTO owed FROM charges_charge WHERE institution_id = NEW.institution_id AND id = NEW.charge_id;
    IF NOT FOUND OR owed.total_currency <> NEW.currency OR paid.currency <> NEW.currency THEN
        RAISE EXCEPTION 'a payment is allocated to a charge of its own student, in its own currency'
            USING ERRCODE = 'check_violation';
    END IF;
    IF owed.student_id <> paid.student_id AND NOT EXISTS (
            SELECT 1 FROM payments_credit_transfer_decision d
              JOIN payments_credit_transfer_request r ON r.institution_id = d.institution_id AND r.id = d.request_id
             WHERE d.institution_id = NEW.institution_id AND d.decision = 'APPROVED'
               AND d.xmin = pg_current_xact_id()::xid
               AND r.from_student_id = paid.student_id AND r.to_student_id = owed.student_id
               AND r.currency = NEW.currency) THEN
        RAISE EXCEPTION 'a payment is allocated to a charge of its own student, in its own currency'
            USING ERRCODE = 'check_violation';
    END IF;
    PERFORM 1 FROM ledger_student_account
        WHERE institution_id = NEW.institution_id AND student_id IN (paid.student_id, owed.student_id)
          AND currency = NEW.currency
        ORDER BY student_id FOR UPDATE;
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
    SELECT COALESCE(sum(l.amount), 0) INTO reserved
      FROM payments_credit_refund_line l
      JOIN payments_credit_refund_decision d ON d.institution_id = l.institution_id AND d.id = l.decision_id
     WHERE l.institution_id = NEW.institution_id AND l.payment_id = NEW.payment_id
       AND NOT EXISTS (SELECT 1 FROM payments_credit_refund_cancellation c
                        WHERE c.institution_id = d.institution_id AND c.request_id = d.request_id);
    IF paid_so_far + reserved + NEW.amount > paid.amount THEN
        RAISE EXCEPTION 'the allocations of a payment never exceed its amount' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

-- The status moves forward, once, with the record that justifies it, as in V48, and a payment that a refund approved and not
-- cancelled holds credit of is never reversed.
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
        IF EXISTS (SELECT 1 FROM payments_credit_transfer_line l
                     JOIN payments_payment_allocation a ON a.institution_id = l.institution_id AND a.id = l.allocation_id
                    WHERE a.institution_id = NEW.institution_id AND a.payment_id = NEW.id) THEN
            RAISE EXCEPTION 'a payment whose credit was transferred to a sibling is not reversed'
                USING ERRCODE = 'restrict_violation';
        END IF;
        IF EXISTS (SELECT 1 FROM payments_credit_refund_line l
                     JOIN payments_credit_refund_decision d ON d.institution_id = l.institution_id AND d.id = l.decision_id
                    WHERE l.institution_id = NEW.institution_id AND l.payment_id = NEW.id
                      AND NOT EXISTS (SELECT 1 FROM payments_credit_refund_cancellation c
                                       WHERE c.institution_id = d.institution_id AND c.request_id = d.request_id)) THEN
            RAISE EXCEPTION 'a payment whose credit was reserved or paid out as a refund is not reversed'
                USING ERRCODE = 'restrict_violation';
        END IF;
    ELSE
        RAISE EXCEPTION 'a payment status moves forward only: % to % is refused', OLD.status, NEW.status
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION payments_credit_refund_request_before_insert() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_credit_refund_decision_before_insert() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_credit_refund_line_before_insert() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_credit_refund_is_whole() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_credit_refund_cancellation_before_insert() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_credit_refund_delivery_before_insert() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_credit_refund_posting_is_delivered() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_credit_refund_out_is_claimed() FROM PUBLIC;

CREATE TRIGGER payments_credit_refund_request_before_insert_trg
    BEFORE INSERT ON payments_credit_refund_request
    FOR EACH ROW EXECUTE FUNCTION payments_credit_refund_request_before_insert();
CREATE TRIGGER payments_credit_refund_request_append_only_trg
    BEFORE UPDATE OR DELETE ON payments_credit_refund_request
    FOR EACH ROW EXECUTE FUNCTION payments_append_only_guard();
CREATE TRIGGER payments_credit_refund_request_truncate_trg
    BEFORE TRUNCATE ON payments_credit_refund_request
    FOR EACH STATEMENT EXECUTE FUNCTION payments_append_only_guard();
CREATE TRIGGER payments_credit_refund_decision_before_insert_trg
    BEFORE INSERT ON payments_credit_refund_decision
    FOR EACH ROW EXECUTE FUNCTION payments_credit_refund_decision_before_insert();
CREATE TRIGGER payments_credit_refund_decision_append_only_trg
    BEFORE UPDATE OR DELETE ON payments_credit_refund_decision
    FOR EACH ROW EXECUTE FUNCTION payments_append_only_guard();
CREATE TRIGGER payments_credit_refund_decision_truncate_trg
    BEFORE TRUNCATE ON payments_credit_refund_decision
    FOR EACH STATEMENT EXECUTE FUNCTION payments_append_only_guard();
CREATE TRIGGER payments_credit_refund_line_before_insert_trg
    BEFORE INSERT ON payments_credit_refund_line
    FOR EACH ROW EXECUTE FUNCTION payments_credit_refund_line_before_insert();
CREATE TRIGGER payments_credit_refund_line_append_only_trg
    BEFORE UPDATE OR DELETE ON payments_credit_refund_line
    FOR EACH ROW EXECUTE FUNCTION payments_append_only_guard();
CREATE TRIGGER payments_credit_refund_line_truncate_trg
    BEFORE TRUNCATE ON payments_credit_refund_line
    FOR EACH STATEMENT EXECUTE FUNCTION payments_append_only_guard();
CREATE TRIGGER payments_credit_refund_cancellation_before_insert_trg
    BEFORE INSERT ON payments_credit_refund_cancellation
    FOR EACH ROW EXECUTE FUNCTION payments_credit_refund_cancellation_before_insert();
CREATE TRIGGER payments_credit_refund_cancellation_append_only_trg
    BEFORE UPDATE OR DELETE ON payments_credit_refund_cancellation
    FOR EACH ROW EXECUTE FUNCTION payments_append_only_guard();
CREATE TRIGGER payments_credit_refund_cancellation_truncate_trg
    BEFORE TRUNCATE ON payments_credit_refund_cancellation
    FOR EACH STATEMENT EXECUTE FUNCTION payments_append_only_guard();
CREATE TRIGGER payments_credit_refund_delivery_before_insert_trg
    BEFORE INSERT ON payments_credit_refund_delivery
    FOR EACH ROW EXECUTE FUNCTION payments_credit_refund_delivery_before_insert();
CREATE TRIGGER payments_credit_refund_delivery_append_only_trg
    BEFORE UPDATE OR DELETE ON payments_credit_refund_delivery
    FOR EACH ROW EXECUTE FUNCTION payments_append_only_guard();
CREATE TRIGGER payments_credit_refund_delivery_truncate_trg
    BEFORE TRUNCATE ON payments_credit_refund_delivery
    FOR EACH STATEMENT EXECUTE FUNCTION payments_append_only_guard();
CREATE CONSTRAINT TRIGGER payments_credit_refund_is_whole_trg
    AFTER INSERT ON payments_credit_refund_decision
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW WHEN (NEW.decision = 'APPROVED')
    EXECUTE FUNCTION payments_credit_refund_is_whole();
CREATE CONSTRAINT TRIGGER payments_credit_refund_delivered_trg
    AFTER INSERT ON ledger_transaction
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW WHEN (NEW.kind = 'REFUND')
    EXECUTE FUNCTION payments_credit_refund_posting_is_delivered();
CREATE CONSTRAINT TRIGGER payments_credit_refund_out_claimed_trg
    AFTER INSERT ON cashbox_movement
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW WHEN (NEW.type = 'refund_out')
    EXECUTE FUNCTION payments_credit_refund_out_is_claimed();

-- ---------------------------------------------------------------------------------------------------------------------
-- Row-level security and privileges
-- ---------------------------------------------------------------------------------------------------------------------
ALTER TABLE payments_credit_refund_request      ENABLE ROW LEVEL SECURITY;
ALTER TABLE payments_credit_refund_request      FORCE  ROW LEVEL SECURITY;
ALTER TABLE payments_credit_refund_decision     ENABLE ROW LEVEL SECURITY;
ALTER TABLE payments_credit_refund_decision     FORCE  ROW LEVEL SECURITY;
ALTER TABLE payments_credit_refund_line         ENABLE ROW LEVEL SECURITY;
ALTER TABLE payments_credit_refund_line         FORCE  ROW LEVEL SECURITY;
ALTER TABLE payments_credit_refund_cancellation ENABLE ROW LEVEL SECURITY;
ALTER TABLE payments_credit_refund_cancellation FORCE  ROW LEVEL SECURITY;
ALTER TABLE payments_credit_refund_delivery     ENABLE ROW LEVEL SECURITY;
ALTER TABLE payments_credit_refund_delivery     FORCE  ROW LEVEL SECURITY;

CREATE POLICY payments_credit_refund_request_institution_isolation ON payments_credit_refund_request
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);
CREATE POLICY payments_credit_refund_decision_institution_isolation ON payments_credit_refund_decision
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);
CREATE POLICY payments_credit_refund_line_institution_isolation ON payments_credit_refund_line
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);
CREATE POLICY payments_credit_refund_cancellation_institution_isolation ON payments_credit_refund_cancellation
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);
CREATE POLICY payments_credit_refund_delivery_institution_isolation ON payments_credit_refund_delivery
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);

REVOKE ALL ON payments_credit_refund_request      FROM PUBLIC;
REVOKE ALL ON payments_credit_refund_decision     FROM PUBLIC;
REVOKE ALL ON payments_credit_refund_line         FROM PUBLIC;
REVOKE ALL ON payments_credit_refund_cancellation FROM PUBLIC;
REVOKE ALL ON payments_credit_refund_delivery     FROM PUBLIC;

GRANT SELECT, INSERT ON payments_credit_refund_request      TO confia_admin_app;
GRANT SELECT, INSERT ON payments_credit_refund_decision     TO confia_admin_app;
GRANT SELECT, INSERT ON payments_credit_refund_line         TO confia_admin_app;
GRANT SELECT, INSERT ON payments_credit_refund_cancellation TO confia_admin_app;
GRANT SELECT, INSERT ON payments_credit_refund_delivery     TO confia_admin_app;
GRANT SELECT ON payments_credit_refund_request      TO confia_readonly;
GRANT SELECT ON payments_credit_refund_decision     TO confia_readonly;
GRANT SELECT ON payments_credit_refund_line         TO confia_readonly;
GRANT SELECT ON payments_credit_refund_cancellation TO confia_readonly;
GRANT SELECT ON payments_credit_refund_delivery     TO confia_readonly;
-- confia_portal_app: no grant, staff data. confia_owner: schema owner, without BYPASSRLS, and bound by every trigger above.
