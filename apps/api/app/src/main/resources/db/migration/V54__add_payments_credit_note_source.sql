-- Fifty-fourth migration (F5, deliverable 6; docs/cortes/invoicing-credit-notes.md). The credit that a credit note leaves for the
-- student is a row of payments_payment of source credit_note: the existing flows apply, transfer and refund a credit by reading the
-- rows of payments_payment (the credit of a student is what its confirmed rows hold that no allocation or refund took), and an
-- allocation needs a row of that table to point at. Nothing is stored as a balance: the credit is still derived.
--
-- PROVISIONAL (risk R02): the credit note and its fiscal values are provisional, see V53; this migration adds no fiscal value.
--
-- THE ROW. payments_payment gains source_kind (payment for every row that exists and for every row the existing flows write;
-- credit_note for the new kind) and credit_note_id (the note, only for the new kind, one row per note). A credit row is born
-- confirmed, its method is the new value CREDIT_NOTE (the method column stays NOT NULL, so no reader meets a null; a reader that
-- does not know the value is a reader that must be taught in the cut of the use case), and it is never cash: no session, no
-- movement, no reference, no bank, no guardian. So no total of a cash session or of a closing can count it (those read the
-- movements of the session, and the row has none) and there is no bank reconciliation of payments in the schema to leave it out of.
--
-- THE DATABASE REFUSES, to every role including the owner:
--   * a credit row whose shape is not the one above, or an existing kind of payment that names a note;
--   * a credit row whose note does not exist in the institution, is not a credit note, has another amount or currency, or another
--     day (in America/Tegucigalpa) than the row;
--   * a credit row that is not posted by a CREDIT_NOTE transaction of the ledger, from the module invoicing, that names the note, is
--     dated the day of the row, credits the receivable sub-account of the student of the row for the whole amount and debits no
--     student sub-account (payments_require_posting of V35 asks for a PAYMENT transaction of the module payments and for debits
--     equal to the amount, and its caller reads the row before it exists, so the credit has a function of its own);
--   * a second credit row for the same note;
--   * a request to reverse a credit row, a decision on it (only a declared transfer is decided: V35), any UPDATE of it (its status
--     never moves: it is never reversed, V46) and any change of the source of a payment; a DELETE (V35);
--   * an invoice of a credit row (the invoice insert checks the payment it names; one invoice per payment holds as in V52);
--   * a CREDIT_NOTE transaction of the ledger written by another module than invoicing, and one that no credit row claims by the end
--     of the database transaction (deferred constraint trigger: a posting never commits without the credit it leaves);
--   * a REVERSAL of a CREDIT_NOTE transaction, from any module (V30 only asks that the module is the original's and V46 guards the
--     reversals of payments): reversing the posting would leave the credit row confirmed and spendable. A note is corrected by
--     applying, transferring or refunding its credit, never by reversing it.
-- The guards on the tables of other modules (the reversal request, the invoice, the ledger transaction) live here, as the guards of
-- V35 on the charge void and the cash movement do: they protect the payments.
--
-- NOT HERE: that every credit note has its ledger posting and its credit row. A note is written before its posting in the use case
-- and the ITs of the use case prove it; a deferred check on the document can be added then (see the note of the cut).
--
-- Trigger functions are SECURITY INVOKER with a fixed search_path and no PUBLIC execute. The institution comes from the session,
-- never from a request: forced row-level security keeps one institution from reading or writing another.

-- ---------------------------------------------------------------------------------------------------------------------
-- The columns and the shape
-- ---------------------------------------------------------------------------------------------------------------------
ALTER TABLE payments_payment
    ADD COLUMN source_kind    TEXT NOT NULL DEFAULT 'payment',
    ADD COLUMN credit_note_id UUID;

ALTER TABLE payments_payment DROP CONSTRAINT payments_payment_method_chk;
ALTER TABLE payments_payment ADD CONSTRAINT payments_payment_method_chk
    CHECK (method IN ('CASH', 'BANK_TRANSFER', 'CREDIT_NOTE'));
ALTER TABLE payments_payment ADD CONSTRAINT payments_payment_source_kind_chk
    CHECK (source_kind IN ('payment', 'credit_note'));

-- The shape of V46 for the payments that exist, and the shape of the credit. A credit note has no foreign key (the module
-- invoicing is not a dependency of the schema of payments): the trigger below reads the note.
ALTER TABLE payments_payment DROP CONSTRAINT payments_payment_shape_chk;
ALTER TABLE payments_payment ADD CONSTRAINT payments_payment_shape_chk CHECK (
    (source_kind = 'payment' AND credit_note_id IS NULL AND (
        (method = 'CASH' AND status IN ('confirmed', 'reversed') AND cash_session_id IS NOT NULL
            AND cash_movement_id IS NOT NULL AND ledger_transaction_id IS NOT NULL AND reference IS NULL AND bank_name IS NULL)
        OR (method = 'BANK_TRANSFER' AND cash_session_id IS NULL AND cash_movement_id IS NULL
            AND ledger_transaction_id IS NULL AND reference IS NOT NULL AND bank_name IS NOT NULL
            AND char_length(btrim(reference)) BETWEEN 4 AND 40 AND char_length(reference) <= 40
            AND char_length(btrim(bank_name)) BETWEEN 1 AND 80 AND char_length(bank_name) <= 80)))
    OR (source_kind = 'credit_note' AND method = 'CREDIT_NOTE' AND status = 'confirmed' AND credit_note_id IS NOT NULL
        AND ledger_transaction_id IS NOT NULL AND cash_session_id IS NULL AND cash_movement_id IS NULL
        AND reference IS NULL AND bank_name IS NULL AND guardian_id IS NULL));

-- One credit row per note.
ALTER TABLE payments_payment ADD CONSTRAINT payments_payment_credit_note_uq UNIQUE (institution_id, credit_note_id);

-- ---------------------------------------------------------------------------------------------------------------------
-- The note and the posting of a credit row
-- ---------------------------------------------------------------------------------------------------------------------
CREATE FUNCTION payments_require_credit_note_source(p_institution uuid, p_credit_note uuid, p_transaction uuid, p_amount numeric,
        p_currency char(3), p_received date, p_student uuid) RETURNS void
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    note   invoicing_fiscal_document%ROWTYPE;
    posted ledger_transaction%ROWTYPE;
    credits numeric;
    debits  numeric;
BEGIN
    SELECT * INTO note FROM invoicing_fiscal_document WHERE institution_id = p_institution AND id = p_credit_note;
    IF NOT FOUND OR note.document_type <> 'credit_note' THEN
        RAISE EXCEPTION 'a credit row names a credit note of the institution' USING ERRCODE = 'check_violation';
    END IF;
    IF note.grand_total <> p_amount OR note.currency <> p_currency THEN
        RAISE EXCEPTION 'a credit row is for the amount of its credit note' USING ERRCODE = 'check_violation';
    END IF;
    IF p_received <> (note.issued_at AT TIME ZONE 'America/Tegucigalpa')::date THEN
        RAISE EXCEPTION 'a credit row is dated the day of its credit note' USING ERRCODE = 'check_violation';
    END IF;
    SELECT * INTO posted FROM ledger_transaction WHERE institution_id = p_institution AND id = p_transaction;
    IF NOT FOUND OR posted.kind <> 'CREDIT_NOTE' OR posted.source_module <> 'invoicing'
            OR posted.source_ref_id IS DISTINCT FROM p_credit_note OR posted.effective_on <> p_received THEN
        RAISE EXCEPTION 'a credit row is posted by a CREDIT_NOTE transaction of invoicing that names its credit note'
            USING ERRCODE = 'check_violation';
    END IF;
    SELECT COALESCE(sum(e.amount) FILTER (WHERE e.side = 'CREDIT' AND s.student_id = p_student), 0),
           COALESCE(sum(e.amount) FILTER (WHERE e.side = 'DEBIT'), 0)
      INTO credits, debits
      FROM ledger_entry e
      JOIN ledger_student_account s ON s.institution_id = e.institution_id AND s.id = e.student_account_id
     WHERE e.institution_id = p_institution AND e.transaction_id = p_transaction;
    IF credits <> p_amount OR debits <> 0 THEN
        RAISE EXCEPTION 'the CREDIT_NOTE transaction of a credit row credits the sub-account of its student for the whole amount'
            USING ERRCODE = 'check_violation';
    END IF;
END;
$$;

-- INV-19, INV-20 and the born state of each method as in V35, with one more branch: the credit row. The registrar is the actor of
-- the transaction, as for every payment.
CREATE OR REPLACE FUNCTION payments_payment_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    actor   uuid := NULLIF(current_setting('app.actor_id', true), '')::uuid;
    owner_session cashbox_session%ROWTYPE;
    moved   cashbox_movement%ROWTYPE;
BEGIN
    IF actor IS NULL OR NEW.registered_by <> actor THEN
        RAISE EXCEPTION 'a payment is registered by the actor of the transaction' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.registered_at NOT BETWEEN clock_timestamp() - interval '1 minute' AND clock_timestamp() + interval '1 minute' THEN
        RAISE EXCEPTION 'a payment is registered now' USING ERRCODE = 'check_violation';
    END IF;
    IF NEW.source_kind = 'credit_note' THEN
        PERFORM payments_require_credit_note_source(NEW.institution_id, NEW.credit_note_id, NEW.ledger_transaction_id,
            NEW.amount, NEW.currency, NEW.received_on, NEW.student_id);
        RETURN NEW;
    END IF;
    IF NEW.method = 'BANK_TRANSFER' THEN
        IF NEW.status <> 'declared' THEN
            RAISE EXCEPTION 'a transfer is born declared' USING ERRCODE = 'check_violation';
        END IF;
        RETURN NEW;
    END IF;
    -- A cash receipt is dated the business day of the session: today in the institution time zone, never back-dated (the same
    -- zone the application uses; a session is of one business day).
    IF NEW.received_on <> (clock_timestamp() AT TIME ZONE 'America/Tegucigalpa')::date THEN
        RAISE EXCEPTION 'a cash payment is received on the business day of the open session' USING ERRCODE = 'check_violation';
    END IF;
    -- CASH (INV-20): the open session of the cashier who registers, and the payment_in movement of that session.
    SELECT * INTO owner_session FROM cashbox_session
        WHERE institution_id = NEW.institution_id AND id = NEW.cash_session_id;
    IF NOT FOUND OR owner_session.status <> 'open' OR owner_session.cashier_id <> NEW.registered_by
            OR owner_session.currency <> NEW.currency THEN
        RAISE EXCEPTION 'cash is collected in the open session of the cashier who registers the payment'
            USING ERRCODE = 'check_violation';
    END IF;
    SELECT * INTO moved FROM cashbox_movement
        WHERE institution_id = NEW.institution_id AND id = NEW.cash_movement_id;
    IF NOT FOUND OR moved.type <> 'payment_in' OR moved.session_id <> NEW.cash_session_id OR moved.amount <> NEW.amount
            OR moved.currency <> NEW.currency OR moved.created_by <> NEW.registered_by THEN
        RAISE EXCEPTION 'a cash payment leaves one payment_in movement of the same amount in its session'
            USING ERRCODE = 'check_violation';
    END IF;
    PERFORM payments_require_posting(NEW.institution_id, NEW.id, NEW.ledger_transaction_id, NEW.amount, NEW.received_on,
        NEW.student_id);
    RETURN NEW;
END;
$$;

-- ---------------------------------------------------------------------------------------------------------------------
-- What a credit is never: changed, reversed, invoiced
-- ---------------------------------------------------------------------------------------------------------------------
-- The source of a payment never changes, and a credit row never changes at all (its status never moves, so it is never reversed).
-- Named to sort before payments_payment_status_guard_trg (V35): triggers of one event fire in name order.
CREATE FUNCTION payments_credit_source_guard() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
BEGIN
    IF (NEW.source_kind, NEW.credit_note_id) IS DISTINCT FROM (OLD.source_kind, OLD.credit_note_id) THEN
        RAISE EXCEPTION 'the source of a payment never changes' USING ERRCODE = 'restrict_violation';
    END IF;
    IF OLD.source_kind = 'credit_note' THEN
        RAISE EXCEPTION 'a credit note credit never changes' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

-- No request to reverse a credit: the money comes back by applying, transferring or refunding it (V47, V48, V49), never by
-- reversing its posting, which would reverse the credit note without the fiscal document.
CREATE FUNCTION payments_credit_source_not_reversed() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM payments_payment p
                WHERE p.institution_id = NEW.institution_id AND p.id = NEW.payment_id AND p.source_kind = 'credit_note') THEN
        RAISE EXCEPTION 'a credit note credit is never reversed' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

-- No invoice of a credit: the credit is not money received, it has no invoice of its own.
CREATE FUNCTION payments_credit_source_not_invoiced() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM payments_payment p
                WHERE p.institution_id = NEW.institution_id AND p.id = NEW.payment_id AND p.source_kind = 'credit_note') THEN
        RAISE EXCEPTION 'a credit note credit is never invoiced' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

-- ---------------------------------------------------------------------------------------------------------------------
-- The CREDIT_NOTE transaction of the ledger: only invoicing posts one, and it never commits without the credit it leaves
-- ---------------------------------------------------------------------------------------------------------------------
CREATE FUNCTION payments_credit_note_posting_source() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
BEGIN
    IF NEW.source_module <> 'invoicing' THEN
        RAISE EXCEPTION 'only invoicing posts a CREDIT_NOTE' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE FUNCTION payments_credit_note_posting_is_claimed() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM payments_payment p
                    WHERE p.institution_id = NEW.institution_id AND p.ledger_transaction_id = NEW.id
                      AND p.source_kind = 'credit_note') THEN
        RAISE EXCEPTION 'a CREDIT_NOTE transaction is claimed by the credit of a credit note' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$;

CREATE FUNCTION payments_credit_note_posting_is_not_reversed() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM ledger_transaction t
                WHERE t.institution_id = NEW.institution_id AND t.id = NEW.reverses_transaction_id AND t.kind = 'CREDIT_NOTE') THEN
        RAISE EXCEPTION 'a CREDIT_NOTE transaction is never reversed' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION payments_credit_note_posting_is_not_reversed() FROM PUBLIC;

CREATE TRIGGER payments_credit_note_posting_is_not_reversed_trg
    BEFORE INSERT ON ledger_transaction
    FOR EACH ROW WHEN (NEW.kind = 'REVERSAL')
    EXECUTE FUNCTION payments_credit_note_posting_is_not_reversed();

REVOKE ALL ON FUNCTION payments_require_credit_note_source(uuid, uuid, uuid, numeric, char, date, uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_credit_source_guard() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_credit_source_not_reversed() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_credit_source_not_invoiced() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_credit_note_posting_source() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_credit_note_posting_is_claimed() FROM PUBLIC;

CREATE TRIGGER payments_payment_a_source_guard_trg
    BEFORE UPDATE ON payments_payment
    FOR EACH ROW EXECUTE FUNCTION payments_credit_source_guard();
CREATE TRIGGER payments_credit_source_not_reversed_trg
    BEFORE INSERT ON payments_payment_reversal_request
    FOR EACH ROW EXECUTE FUNCTION payments_credit_source_not_reversed();
CREATE TRIGGER payments_credit_source_not_invoiced_trg
    BEFORE INSERT ON invoicing_fiscal_document
    FOR EACH ROW WHEN (NEW.document_type = 'invoice')
    EXECUTE FUNCTION payments_credit_source_not_invoiced();
CREATE TRIGGER payments_credit_note_posting_source_trg
    BEFORE INSERT ON ledger_transaction
    FOR EACH ROW WHEN (NEW.kind = 'CREDIT_NOTE')
    EXECUTE FUNCTION payments_credit_note_posting_source();
CREATE CONSTRAINT TRIGGER payments_credit_note_posting_is_claimed_trg
    AFTER INSERT ON ledger_transaction
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW WHEN (NEW.kind = 'CREDIT_NOTE')
    EXECUTE FUNCTION payments_credit_note_posting_is_claimed();

-- The proof of the posting of a credit row is called by the trigger above on behalf of the application role, which therefore
-- needs to execute it (as payments_require_posting in V35).
GRANT EXECUTE ON FUNCTION payments_require_credit_note_source(uuid, uuid, uuid, numeric, char, date, uuid) TO confia_admin_app;
-- confia_readonly holds SELECT on the table (V35), which covers the new columns. No new grant of write: the application role inserts
-- the credit row with the INSERT it already has and never updates it.
