-- Forty-eighth migration (F4, payments cut 5; docs/cortes/payments-credit-transfer.md). Adds to the payments module the transfer of
-- the credit balance of a student to a sibling, by request and approval of ANOTHER person: a request that touches no account and no
-- charge, and an insert-only decision that, when it approves, names the CREDIT_TRANSFER transaction of the ledger that was posted in
-- the same database transaction (it debits the receivable sub-account of the source student and credits the one of the sibling for
-- the same amount) and, through the lines, the allocations of payments of the source student to charges of the sibling that were
-- created in that same database transaction. Nothing is edited and nothing is deleted: the state of a request (PENDING, APPROVED,
-- REJECTED, EXPIRED after 72 hours) is DERIVED from the decision and from the clock, never stored.
--
-- THE DATABASE REFUSES, to every role including the owner:
--   * an UPDATE, a DELETE or a TRUNCATE of a request, of a decision or of the link of an allocation to its decision;
--   * a request or a decision written by an account other than the one of the session (a record is its author's);
--   * a request that names the same student twice, a second decision on a request, and a second use of a key (a key is permanent);
--   * an approval or a rejection by the account that made the request (segregation of duties, docs/03-seguridad.md 5.3);
--   * a decision more than 72 hours after the request, or before it;
--   * an approval without the CREDIT_TRANSFER this database transaction posted for it (kind, source, request, author, day in
--     America/Tegucigalpa) with exactly two entries: a debit of the amount to the sub-account of the source student and a credit of
--     the same amount to the one of the sibling, in the currency of the request;
--   * a CREDIT_TRANSFER that no approval names by the end of the database transaction (deferred constraint trigger): the credit of
--     a student never moves to another without a second person;
--   * an allocation of a payment to a charge of ANOTHER student unless this very database transaction approved a transfer between
--     exactly those two students, in that currency, and unless the allocation is linked to that approval by the end of the
--     transaction (a deferred constraint trigger): with no approved transfer a payment still pays only a charge of its own student;
--   * a line that links an allocation that was not created in this database transaction, one that is not of a payment of the source
--     student to a charge of the sibling in the currency of the request, or one that names a rejection;
--   * an approval that, by the end of the database transaction, is not the exact sum of the allocations linked to it;
--   * the reversal of a payment (confirmed to reversed) while an allocation of it is linked to a transfer: the credit that already
--     paid the debt of a sibling is not given back by reversing the payment (the status guard of V46 is replaced).
-- The limits of an allocation (INV-17, INV-18: a charge never exceeds its total, a payment never applies more than its amount, only
-- a confirmed payment, currency of the payment and of the charge, no voided charge) are those of V35 and V46, whoever writes it.
-- The sub-accounts of BOTH students are locked, in the order of the student, before anything is summed.
--
-- Trigger functions are SECURITY INVOKER with a fixed search_path and no PUBLIC execute. The institution comes from the session,
-- never from a request: forced row-level security keeps one institution from reading or writing another.

-- ---------------------------------------------------------------------------------------------------------------------
-- ledger: the kind of the transaction that moves credit from one student to another
-- ---------------------------------------------------------------------------------------------------------------------
ALTER TABLE ledger_transaction DROP CONSTRAINT ledger_transaction_kind_chk;
ALTER TABLE ledger_transaction ADD CONSTRAINT ledger_transaction_kind_chk CHECK (kind IN ('CHARGE', 'DISCOUNT', 'PAYMENT',
    'LATE_FEE', 'CREDIT_NOTE', 'REVERSAL', 'ADJUSTMENT', 'WRITE_OFF', 'CREDIT_TRANSFER'));

-- ---------------------------------------------------------------------------------------------------------------------
-- Requests for the transfer of a credit balance: INSERT-ONLY
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE payments_credit_transfer_request (
    institution_id  UUID          NOT NULL,
    id              UUID          NOT NULL,
    from_student_id UUID          NOT NULL,
    to_student_id   UUID          NOT NULL,
    currency        CHAR(3)       NOT NULL,
    amount          NUMERIC(14,4) NOT NULL,
    -- Free text that may name a person: it lives only here and in the rejection, never in the ledger or the audit trail (only its
    -- SHA-256 does).
    reason          TEXT          NOT NULL,
    requested_by    UUID          NOT NULL,
    requested_at    TIMESTAMPTZ   NOT NULL DEFAULT clock_timestamp(),
    -- The Idempotency-Key of the request, PERMANENT, with the hash of what it asked.
    request_key     VARCHAR(128)  NOT NULL,
    request_hash    CHAR(64)      NOT NULL,
    CONSTRAINT payments_credit_transfer_request_pk PRIMARY KEY (institution_id, id),
    CONSTRAINT payments_credit_transfer_request_from_fk FOREIGN KEY (institution_id, from_student_id)
        REFERENCES students_student (institution_id, id),
    CONSTRAINT payments_credit_transfer_request_to_fk FOREIGN KEY (institution_id, to_student_id)
        REFERENCES students_student (institution_id, id),
    CONSTRAINT payments_credit_transfer_request_key_uq UNIQUE (institution_id, request_key),
    CONSTRAINT payments_credit_transfer_request_currency_chk CHECK (currency IN ('HNL', 'USD')),
    CONSTRAINT payments_credit_transfer_request_amount_chk CHECK (amount > 0 AND amount = round(amount, 2)),
    CONSTRAINT payments_credit_transfer_request_students_chk CHECK (from_student_id <> to_student_id),
    CONSTRAINT payments_credit_transfer_request_reason_chk CHECK (char_length(btrim(reason)) BETWEEN 20 AND 500
        AND char_length(reason) <= 500),
    CONSTRAINT payments_credit_transfer_request_key_chk CHECK (request_key ~ '^[!-~]{1,128}$'),
    CONSTRAINT payments_credit_transfer_request_hash_chk CHECK (request_hash ~ '^[0-9a-f]{64}$')
);

CREATE INDEX payments_credit_transfer_request_from_idx
    ON payments_credit_transfer_request (institution_id, from_student_id, requested_at DESC, id);
CREATE INDEX payments_credit_transfer_request_to_idx
    ON payments_credit_transfer_request (institution_id, to_student_id, requested_at DESC, id);
CREATE INDEX payments_credit_transfer_request_listing_idx
    ON payments_credit_transfer_request (institution_id, requested_at DESC, id);

-- ---------------------------------------------------------------------------------------------------------------------
-- Decisions on a request: INSERT-ONLY. One approval or rejection per request, forever.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE payments_credit_transfer_decision (
    institution_id        UUID         NOT NULL,
    id                    UUID         NOT NULL,
    request_id            UUID         NOT NULL,
    decision              TEXT         NOT NULL,
    -- Only a rejection carries a reason; it is free text that may name a person and is never copied to the audit trail.
    reason                TEXT,
    -- Only an approval names the CREDIT_TRANSFER transaction it posted.
    ledger_transaction_id UUID,
    decided_by            UUID         NOT NULL,
    decided_at            TIMESTAMPTZ  NOT NULL DEFAULT clock_timestamp(),
    request_key           VARCHAR(128) NOT NULL,
    request_hash          CHAR(64)     NOT NULL,
    CONSTRAINT payments_credit_transfer_decision_pk PRIMARY KEY (institution_id, id),
    CONSTRAINT payments_credit_transfer_decision_request_fk FOREIGN KEY (institution_id, request_id)
        REFERENCES payments_credit_transfer_request (institution_id, id),
    CONSTRAINT payments_credit_transfer_decision_ledger_fk FOREIGN KEY (institution_id, ledger_transaction_id)
        REFERENCES ledger_transaction (institution_id, id),
    -- A request is decided once, a transaction is the result of one approval, and a key is used once.
    CONSTRAINT payments_credit_transfer_decision_request_uq UNIQUE (institution_id, request_id),
    CONSTRAINT payments_credit_transfer_decision_ledger_uq UNIQUE (institution_id, ledger_transaction_id),
    CONSTRAINT payments_credit_transfer_decision_key_uq UNIQUE (institution_id, request_key),
    CONSTRAINT payments_credit_transfer_decision_kind_chk CHECK (decision IN ('APPROVED', 'REJECTED')),
    CONSTRAINT payments_credit_transfer_decision_shape_chk CHECK (
        (decision = 'APPROVED' AND reason IS NULL AND ledger_transaction_id IS NOT NULL)
        OR (decision = 'REJECTED' AND ledger_transaction_id IS NULL AND reason IS NOT NULL
            AND char_length(btrim(reason)) BETWEEN 20 AND 500 AND char_length(reason) <= 500)),
    CONSTRAINT payments_credit_transfer_decision_key_chk CHECK (request_key ~ '^[!-~]{1,128}$'),
    CONSTRAINT payments_credit_transfer_decision_hash_chk CHECK (request_hash ~ '^[0-9a-f]{64}$')
);

-- ---------------------------------------------------------------------------------------------------------------------
-- The link of each allocation an approval created to that approval: INSERT-ONLY. The allocation table keeps its columns.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE payments_credit_transfer_line (
    institution_id UUID    NOT NULL,
    decision_id    UUID    NOT NULL,
    allocation_id  UUID    NOT NULL,
    -- The place of the line in the approval, from 1, in the order the plan wrote them: the answer to a replay lists them as the first one did.
    position       INTEGER NOT NULL,
    CONSTRAINT payments_credit_transfer_line_pk PRIMARY KEY (institution_id, allocation_id),
    CONSTRAINT payments_credit_transfer_line_position_uq UNIQUE (institution_id, decision_id, position),
    CONSTRAINT payments_credit_transfer_line_position_chk CHECK (position >= 1),
    CONSTRAINT payments_credit_transfer_line_decision_fk FOREIGN KEY (institution_id, decision_id)
        REFERENCES payments_credit_transfer_decision (institution_id, id),
    CONSTRAINT payments_credit_transfer_line_allocation_fk FOREIGN KEY (institution_id, allocation_id)
        REFERENCES payments_payment_allocation (institution_id, id)
);

CREATE INDEX payments_credit_transfer_line_decision_idx
    ON payments_credit_transfer_line (institution_id, decision_id);

-- ---------------------------------------------------------------------------------------------------------------------
-- Guards
-- ---------------------------------------------------------------------------------------------------------------------

-- A request: written by the account of the session. The students are proven to exist in the institution by their keys.
CREATE FUNCTION payments_credit_transfer_request_before_insert() RETURNS trigger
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

-- A decision: the author is the one of the session, it is not the author of the request, it comes within 72 hours, and an approval
-- names the CREDIT_TRANSFER this database transaction posted for the request: two entries, the debit to the sub-account of the
-- source student and the credit to the one of the sibling, both for the amount of the request.
CREATE FUNCTION payments_credit_transfer_decision_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    actor   uuid := NULLIF(current_setting('app.actor_id', true), '')::uuid;
    asked   payments_credit_transfer_request%ROWTYPE;
    posting ledger_transaction%ROWTYPE;
    entries integer;
    matched integer;
BEGIN
    SELECT * INTO asked FROM payments_credit_transfer_request
        WHERE institution_id = NEW.institution_id AND id = NEW.request_id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a decision names a request of the institution' USING ERRCODE = 'check_violation';
    END IF;
    IF actor IS NULL OR NEW.decided_by <> actor THEN
        RAISE EXCEPTION 'a decision is written by its author' USING ERRCODE = 'check_violation';
    END IF;
    IF asked.requested_by = NEW.decided_by THEN
        RAISE EXCEPTION 'the one who requests a transfer never approves or rejects it'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_transfer_decision_self_chk';
    END IF;
    IF NEW.decided_at < asked.requested_at OR NEW.decided_at > asked.requested_at + interval '72 hours' THEN
        RAISE EXCEPTION 'a request is decided within 72 hours of its request'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_transfer_decision_window_chk';
    END IF;
    IF NEW.decision = 'APPROVED' THEN
        SELECT * INTO posting FROM ledger_transaction
            WHERE institution_id = NEW.institution_id AND id = NEW.ledger_transaction_id;
        IF NOT FOUND
                OR posting.kind <> 'CREDIT_TRANSFER'
                OR posting.source_module <> 'payments'
                OR posting.source_ref_id IS DISTINCT FROM asked.id
                OR posting.created_by <> NEW.decided_by
                OR posting.posting_xid <> pg_current_xact_id()::text::bigint
                OR posting.effective_on <> (NEW.decided_at AT TIME ZONE 'America/Tegucigalpa')::date THEN
            RAISE EXCEPTION 'an approval names the CREDIT_TRANSFER that this database transaction posted for the request, dated the day of the approval'
                USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_transfer_decision_posting_chk';
        END IF;
        SELECT count(*) INTO entries FROM ledger_entry
            WHERE institution_id = NEW.institution_id AND transaction_id = NEW.ledger_transaction_id;
        SELECT count(*) INTO matched FROM ledger_entry e
            JOIN ledger_student_account s ON s.institution_id = e.institution_id AND s.id = e.student_account_id
            WHERE e.institution_id = NEW.institution_id AND e.transaction_id = NEW.ledger_transaction_id
              AND e.amount = asked.amount AND e.currency = asked.currency
              AND ((e.side = 'DEBIT' AND s.student_id = asked.from_student_id)
                   OR (e.side = 'CREDIT' AND s.student_id = asked.to_student_id));
        IF entries <> 2 OR matched <> 2 THEN
            RAISE EXCEPTION 'a credit transfer debits the source student and credits the sibling for the whole amount of the request'
                USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_transfer_decision_entries_chk';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

-- A line: of an approval, for an allocation of a payment of the source student to a charge of the sibling in the currency of the
-- request, created by this very database transaction (xmin), under a decision of this very transaction: an allocation that a
-- registration or a credit application made is never claimed by a transfer afterwards, and a line added later would never be counted
-- by the deferred sum check.
CREATE FUNCTION payments_credit_transfer_line_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    decided    payments_credit_transfer_decision%ROWTYPE;
    asked      payments_credit_transfer_request%ROWTYPE;
    allocation payments_payment_allocation%ROWTYPE;
    owner      payments_payment%ROWTYPE;
    target     charges_charge%ROWTYPE;
BEGIN
    SELECT * INTO decided FROM payments_credit_transfer_decision
        WHERE institution_id = NEW.institution_id AND id = NEW.decision_id;
    SELECT * INTO allocation FROM payments_payment_allocation
        WHERE institution_id = NEW.institution_id AND id = NEW.allocation_id;
    IF decided.id IS NULL OR allocation.id IS NULL THEN
        RAISE EXCEPTION 'a line names a decision and an allocation of the institution' USING ERRCODE = 'check_violation';
    END IF;
    IF decided.decision <> 'APPROVED' THEN
        RAISE EXCEPTION 'only an approval has lines'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_transfer_line_kind_chk';
    END IF;
    SELECT * INTO asked FROM payments_credit_transfer_request
        WHERE institution_id = NEW.institution_id AND id = decided.request_id;
    SELECT * INTO owner FROM payments_payment
        WHERE institution_id = NEW.institution_id AND id = allocation.payment_id;
    SELECT * INTO target FROM charges_charge
        WHERE institution_id = NEW.institution_id AND id = allocation.charge_id;
    IF owner.student_id <> asked.from_student_id OR target.student_id <> asked.to_student_id
            OR allocation.currency <> asked.currency THEN
        RAISE EXCEPTION 'a transfer links only allocations of payments of the source student to charges of the sibling, in its currency'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_transfer_line_owner_chk';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM payments_payment_allocation a
                    WHERE a.institution_id = NEW.institution_id AND a.id = NEW.allocation_id
                      AND a.xmin = pg_current_xact_id()::xid) THEN
        RAISE EXCEPTION 'a transfer links only allocations created in its own transaction'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_transfer_line_xact_chk';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM payments_credit_transfer_decision d
                    WHERE d.institution_id = NEW.institution_id AND d.id = NEW.decision_id
                      AND d.xmin = pg_current_xact_id()::xid) THEN
        RAISE EXCEPTION 'a line is added only in the transaction of its approval'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_transfer_line_decision_xact_chk';
    END IF;
    RETURN NEW;
END;
$$;

-- By the end of the transaction an approval is exactly the sum of the allocations linked to it, which is the amount of its request.
CREATE FUNCTION payments_credit_transfer_is_whole() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    linked numeric;
    wanted numeric;
BEGIN
    SELECT COALESCE(sum(a.amount), 0) INTO linked
      FROM payments_credit_transfer_line l
      JOIN payments_payment_allocation a ON a.institution_id = l.institution_id AND a.id = l.allocation_id
     WHERE l.institution_id = NEW.institution_id AND l.decision_id = NEW.id;
    SELECT amount INTO wanted FROM payments_credit_transfer_request
        WHERE institution_id = NEW.institution_id AND id = NEW.request_id;
    IF linked <> wanted THEN
        RAISE EXCEPTION 'a credit transfer is the sum of the allocations linked to it'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_transfer_total_chk';
    END IF;
    RETURN NULL;
END;
$$;

-- By the end of the transaction every CREDIT_TRANSFER is the one an approval names: no credit moves to another student without a
-- second person.
CREATE FUNCTION payments_credit_transfer_posting_is_approved() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM payments_credit_transfer_decision d
                    WHERE d.institution_id = NEW.institution_id AND d.ledger_transaction_id = NEW.id
                      AND d.decision = 'APPROVED') THEN
        RAISE EXCEPTION 'a credit transfer of the ledger is the result of an approved request'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_transfer_approved_chk';
    END IF;
    RETURN NULL;
END;
$$;

-- By the end of the transaction an allocation of a payment to a charge of another student is linked to the approval that allowed it.
CREATE FUNCTION payments_allocation_cross_student_is_linked() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    payer uuid;
    owner uuid;
BEGIN
    SELECT student_id INTO payer FROM payments_payment WHERE institution_id = NEW.institution_id AND id = NEW.payment_id;
    SELECT student_id INTO owner FROM charges_charge WHERE institution_id = NEW.institution_id AND id = NEW.charge_id;
    IF payer IS DISTINCT FROM owner AND NOT EXISTS (SELECT 1 FROM payments_credit_transfer_line l
            WHERE l.institution_id = NEW.institution_id AND l.allocation_id = NEW.id) THEN
        RAISE EXCEPTION 'an allocation to a charge of another student is the result of an approved transfer'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_payment_allocation_cross_student_chk';
    END IF;
    RETURN NULL;
END;
$$;

-- INV-17 and INV-18 as in V46, with one difference: a payment may be allocated to a charge of ANOTHER student of the institution
-- only when this very database transaction approved a transfer between exactly those two students, in that currency (the link of
-- the allocation to that approval is proven at the end of the transaction by payments_allocation_cross_student_is_linked). The
-- sub-accounts of the one and of the other are locked in the order of the student, before anything is summed.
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
    IF paid_so_far + NEW.amount > paid.amount THEN
        RAISE EXCEPTION 'the allocations of a payment never exceed its amount' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

-- The status moves forward, once, with the record that justifies it, as in V46, and a payment whose credit was transferred to a
-- sibling is never reversed: an allocation of it is linked to a transfer.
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
    ELSE
        RAISE EXCEPTION 'a payment status moves forward only: % to % is refused', OLD.status, NEW.status
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION payments_credit_transfer_request_before_insert() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_credit_transfer_decision_before_insert() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_credit_transfer_line_before_insert() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_credit_transfer_is_whole() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_credit_transfer_posting_is_approved() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_allocation_cross_student_is_linked() FROM PUBLIC;

CREATE TRIGGER payments_credit_transfer_request_before_insert_trg
    BEFORE INSERT ON payments_credit_transfer_request
    FOR EACH ROW EXECUTE FUNCTION payments_credit_transfer_request_before_insert();
CREATE TRIGGER payments_credit_transfer_request_append_only_trg
    BEFORE UPDATE OR DELETE ON payments_credit_transfer_request
    FOR EACH ROW EXECUTE FUNCTION payments_append_only_guard();
CREATE TRIGGER payments_credit_transfer_request_truncate_trg
    BEFORE TRUNCATE ON payments_credit_transfer_request
    FOR EACH STATEMENT EXECUTE FUNCTION payments_append_only_guard();
CREATE TRIGGER payments_credit_transfer_decision_before_insert_trg
    BEFORE INSERT ON payments_credit_transfer_decision
    FOR EACH ROW EXECUTE FUNCTION payments_credit_transfer_decision_before_insert();
CREATE TRIGGER payments_credit_transfer_decision_append_only_trg
    BEFORE UPDATE OR DELETE ON payments_credit_transfer_decision
    FOR EACH ROW EXECUTE FUNCTION payments_append_only_guard();
CREATE TRIGGER payments_credit_transfer_decision_truncate_trg
    BEFORE TRUNCATE ON payments_credit_transfer_decision
    FOR EACH STATEMENT EXECUTE FUNCTION payments_append_only_guard();
CREATE TRIGGER payments_credit_transfer_line_before_insert_trg
    BEFORE INSERT ON payments_credit_transfer_line
    FOR EACH ROW EXECUTE FUNCTION payments_credit_transfer_line_before_insert();
CREATE TRIGGER payments_credit_transfer_line_append_only_trg
    BEFORE UPDATE OR DELETE ON payments_credit_transfer_line
    FOR EACH ROW EXECUTE FUNCTION payments_append_only_guard();
CREATE TRIGGER payments_credit_transfer_line_truncate_trg
    BEFORE TRUNCATE ON payments_credit_transfer_line
    FOR EACH STATEMENT EXECUTE FUNCTION payments_append_only_guard();
CREATE CONSTRAINT TRIGGER payments_credit_transfer_is_whole_trg
    AFTER INSERT ON payments_credit_transfer_decision
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW WHEN (NEW.decision = 'APPROVED')
    EXECUTE FUNCTION payments_credit_transfer_is_whole();
CREATE CONSTRAINT TRIGGER payments_credit_transfer_approved_trg
    AFTER INSERT ON ledger_transaction
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW WHEN (NEW.kind = 'CREDIT_TRANSFER')
    EXECUTE FUNCTION payments_credit_transfer_posting_is_approved();
CREATE CONSTRAINT TRIGGER payments_allocation_cross_student_linked_trg
    AFTER INSERT ON payments_payment_allocation
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION payments_allocation_cross_student_is_linked();

-- ---------------------------------------------------------------------------------------------------------------------
-- Row-level security and privileges
-- ---------------------------------------------------------------------------------------------------------------------
ALTER TABLE payments_credit_transfer_request  ENABLE ROW LEVEL SECURITY;
ALTER TABLE payments_credit_transfer_request  FORCE  ROW LEVEL SECURITY;
ALTER TABLE payments_credit_transfer_decision ENABLE ROW LEVEL SECURITY;
ALTER TABLE payments_credit_transfer_decision FORCE  ROW LEVEL SECURITY;
ALTER TABLE payments_credit_transfer_line     ENABLE ROW LEVEL SECURITY;
ALTER TABLE payments_credit_transfer_line     FORCE  ROW LEVEL SECURITY;

CREATE POLICY payments_credit_transfer_request_institution_isolation ON payments_credit_transfer_request
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);
CREATE POLICY payments_credit_transfer_decision_institution_isolation ON payments_credit_transfer_decision
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);
CREATE POLICY payments_credit_transfer_line_institution_isolation ON payments_credit_transfer_line
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);

REVOKE ALL ON payments_credit_transfer_request  FROM PUBLIC;
REVOKE ALL ON payments_credit_transfer_decision FROM PUBLIC;
REVOKE ALL ON payments_credit_transfer_line     FROM PUBLIC;

GRANT SELECT, INSERT ON payments_credit_transfer_request  TO confia_admin_app;
GRANT SELECT, INSERT ON payments_credit_transfer_decision TO confia_admin_app;
GRANT SELECT, INSERT ON payments_credit_transfer_line     TO confia_admin_app;
GRANT SELECT ON payments_credit_transfer_request  TO confia_readonly;
GRANT SELECT ON payments_credit_transfer_decision TO confia_readonly;
GRANT SELECT ON payments_credit_transfer_line     TO confia_readonly;
-- confia_portal_app: no grant, staff data. confia_owner: schema owner, without BYPASSRLS, and bound by every trigger above.
