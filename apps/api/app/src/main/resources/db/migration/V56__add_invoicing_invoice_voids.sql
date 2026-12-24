-- Fifty-sixth migration (F5, deliverable 5; docs/cortes/invoicing-invoice-voids.md). The voiding of an invoice: a request with its reason
-- and an insert-only decision that, when it approves, is the record that justifies the status of the invoice moving issued -> voided.
-- Nothing is edited and nothing is deleted: the state of a request (PENDING, APPROVED, REJECTED, EXPIRED after 72 hours) is DERIVED from
-- the decision and from the clock, never stored (the shape of the payment reversal, V46). Voiding posts NOTHING to the ledger: issuing
-- an invoice posted nothing (the tax was recognized when the charge accrued), so there is nothing to undo.
--
-- PROVISIONAL VALUES (PENDING VALIDATION WITH THE ACCOUNTANT, docs/04-cumplimiento-fiscal-sar.md, risk R02): the catalog of reasons
-- (receiver_data_error, payment_registered_in_error, issued_in_error, other), the limit of the same calendar day in Honduras, that an
-- invoice with credit notes is corrected with a credit note and not voided, the 72 hours and the two people. No real invoice is voided
-- until the accountant validates them.
--
-- THE DATABASE REFUSES, to every role including the owner:
--   * an UPDATE, a DELETE or a TRUNCATE of a request or of a decision;
--   * a request or a decision written by an account other than the one of the session;
--   * a request for a document that is not an invoice of the institution, or an invoice that is not issued, or that has credit notes,
--     or on a Honduras calendar day other than the one of its issuance, or while another request of the invoice is pending;
--   * a second decision on a request, and a second use of a key (a key is permanent);
--   * a decision by the one who issued the invoice or by the one who made the request (segregation of duties, docs/03-seguridad.md 5.3);
--   * a decision more than 72 hours after the request, or before it;
--   * an APPROVAL of an invoice that is not issued, that has credit notes, or on another Honduras day than the one it was issued (both
--     the day of the decision and the day of the transaction itself, so a back-dated decision cannot reach past the limit);
--   * an approval that does not leave the invoice voided by the end of the transaction, and an invoice that moves to voided without an
--     APPROVED decision of its own void request written by this same transaction (the guard of the document of V52/V53 is replaced);
--   * a credit note of a voided invoice (gap A6);
--   * a second invoice for a payment whose invoice is not voided (the unique index of V52 now leaves out voided invoices).
-- Every other column of a document stays immutable (INV-25); credited -> voided and voided -> anything stay refused.
--
-- ONE PENDING REQUEST PER INVOICE. A partial unique index cannot say it: the expiry (72 hours) depends on the clock and on the decision,
-- which live in other rows, so an index would either stop a new request after an expiry or let two through. The guard of the request
-- locks the row of the invoice FOR UPDATE and looks for a request of that invoice that has no decision and is at most 72 hours old
-- (the same shape as the one pending reversal per payment of V46, with one correction: the boundary is inclusive, because a
-- request is decidable up to and including its 72nd hour, and the domain says the same). Two requests of one invoice take turns on
-- the lock, and the second one sees the first one's committed row because the statement runs under READ COMMITTED or SERIALIZABLE (REPEATABLE READ is refused).
--
-- THE LOCK ORDER. Request, decision and credit note all lock the row of the INVOICE, in this order and nothing else: a request or an
-- approval racing a credit note takes turns, and the one that waits reads the status the other left (voided or credited), so the outcome
-- is always one of the two. Two approvals of one request take turns on the same lock, and the second finds the invoice voided; the unique
-- constraint on the request of the decision is the backstop.
--
-- "SAME TRANSACTION". The decision records the transaction that wrote it (posting_xid, the shape of V40 and V41) and the guard of the
-- document reads it: the status cannot move on the strength of a decision that an earlier transaction wrote.
--
-- The text of the reason is free text that may name a person: it lives in the request only and the read-only role does not see it. It
-- never reaches the audit trail (the code of the reason does). Besides the length, the database refuses the control characters and
-- the usual invisible format characters; the domain refuses the complete Unicode classes Cc, Cf and Cs.
--
-- Trigger functions are SECURITY INVOKER with a fixed search_path and no PUBLIC execute. The institution comes from the session, never
-- from a request: forced row-level security keeps one institution from reading or writing another.

-- ---------------------------------------------------------------------------------------------------------------------
-- Requests to void an invoice: INSERT-ONLY
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE invoicing_invoice_void_request (
    institution_id UUID         NOT NULL,
    id             UUID         NOT NULL,
    document_id    UUID         NOT NULL,
    reason_code    VARCHAR(40)  NOT NULL,
    -- Free text that may name a person: it lives only here, never in the audit trail.
    reason_text    VARCHAR(500) NOT NULL,
    requested_by   UUID         NOT NULL,
    requested_at   TIMESTAMPTZ  NOT NULL DEFAULT clock_timestamp(),
    -- The Idempotency-Key of the request, PERMANENT, with the hash of what it asked.
    request_key    VARCHAR(128) NOT NULL,
    request_hash   CHAR(64)     NOT NULL,
    CONSTRAINT invoicing_invoice_void_request_pk PRIMARY KEY (institution_id, id),
    CONSTRAINT invoicing_invoice_void_request_document_fk FOREIGN KEY (institution_id, document_id)
        REFERENCES invoicing_fiscal_document (institution_id, id),
    CONSTRAINT invoicing_invoice_void_request_key_uq UNIQUE (institution_id, request_key),
    CONSTRAINT invoicing_invoice_void_request_reason_chk CHECK (
        reason_code IN ('receiver_data_error', 'payment_registered_in_error', 'issued_in_error', 'other')),
    CONSTRAINT invoicing_invoice_void_request_text_chk CHECK (
        char_length(btrim(reason_text)) BETWEEN 20 AND 500 AND char_length(reason_text) <= 500
        AND reason_text !~ '[\u0001-\u001f\u007f-\u009f\u00ad\u061c\u180e\u200b-\u200f\u202a-\u202e\u2060-\u2064\u2066-\u206f\ufeff]'),
    CONSTRAINT invoicing_invoice_void_request_key_chk CHECK (request_key ~ '^[!-~]{1,128}$'),
    CONSTRAINT invoicing_invoice_void_request_hash_chk CHECK (request_hash ~ '^[0-9a-f]{64}$')
);

-- The requests of an invoice (the pending check and its detail), and the inbox.
CREATE INDEX invoicing_invoice_void_request_document_idx
    ON invoicing_invoice_void_request (institution_id, document_id, requested_at DESC);
CREATE INDEX invoicing_invoice_void_request_listing_idx
    ON invoicing_invoice_void_request (institution_id, requested_at DESC, id);

-- ---------------------------------------------------------------------------------------------------------------------
-- Decisions on a request: INSERT-ONLY. One approval or rejection per request, forever.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE invoicing_invoice_void_decision (
    institution_id UUID         NOT NULL,
    id             UUID         NOT NULL,
    request_id     UUID         NOT NULL,
    decision       TEXT         NOT NULL,
    decided_by     UUID         NOT NULL,
    decided_at     TIMESTAMPTZ  NOT NULL DEFAULT clock_timestamp(),
    -- The Idempotency-Key of the decision, PERMANENT, with the hash of what it asked.
    request_key    VARCHAR(128) NOT NULL,
    request_hash   CHAR(64)     NOT NULL,
    -- The database transaction that wrote the decision: the guard of the document accepts the move to voided only with it.
    posting_xid    BIGINT       NOT NULL DEFAULT (pg_current_xact_id()::text::bigint),
    CONSTRAINT invoicing_invoice_void_decision_pk PRIMARY KEY (institution_id, id),
    CONSTRAINT invoicing_invoice_void_decision_request_fk FOREIGN KEY (institution_id, request_id)
        REFERENCES invoicing_invoice_void_request (institution_id, id),
    -- A request is decided once, and a key is used once.
    CONSTRAINT invoicing_invoice_void_decision_request_uq UNIQUE (institution_id, request_id),
    CONSTRAINT invoicing_invoice_void_decision_key_uq UNIQUE (institution_id, request_key),
    CONSTRAINT invoicing_invoice_void_decision_kind_chk CHECK (decision IN ('APPROVED', 'REJECTED')),
    CONSTRAINT invoicing_invoice_void_decision_key_chk CHECK (request_key ~ '^[!-~]{1,128}$'),
    CONSTRAINT invoicing_invoice_void_decision_hash_chk CHECK (request_hash ~ '^[0-9a-f]{64}$')
);

-- ---------------------------------------------------------------------------------------------------------------------
-- Guards
-- ---------------------------------------------------------------------------------------------------------------------
CREATE FUNCTION invoicing_void_append_only_guard() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
BEGIN
    RAISE EXCEPTION 'invoicing void records are append-only: % on % is refused', TG_OP, TG_TABLE_NAME
        USING ERRCODE = 'restrict_violation';
END;
$$;

-- A request: written by the account of the session, for an issued invoice of the institution without credit notes, on the Honduras day
-- of its issuance, and while no other request of the invoice is pending. The row of the invoice is locked.
CREATE FUNCTION invoicing_void_request_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    actor  uuid := NULLIF(current_setting('app.actor_id', true), '')::uuid;
    target invoicing_fiscal_document%ROWTYPE;
BEGIN
    -- The pending check below must see a request that committed while this transaction waited for the lock of the invoice: a
    -- snapshot per statement (READ COMMITTED) or detection of the conflict (SERIALIZABLE). Under REPEATABLE READ two requests of one
    -- invoice would both pass, so refuse it, as V53 does for credit notes.
    IF current_setting('transaction_isolation') = 'repeatable read' THEN
        RAISE EXCEPTION 'void requests are written under READ COMMITTED or SERIALIZABLE' USING ERRCODE = 'check_violation';
    END IF;
    IF actor IS NULL OR NEW.requested_by <> actor THEN
        RAISE EXCEPTION 'a void request is written by its author' USING ERRCODE = 'check_violation';
    END IF;
    SELECT * INTO target FROM invoicing_fiscal_document
        WHERE institution_id = NEW.institution_id AND id = NEW.document_id FOR UPDATE;
    IF NOT FOUND OR target.document_type <> 'invoice' THEN
        RAISE EXCEPTION 'a void is requested for an invoice of the institution'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'invoicing_invoice_void_request_document_chk';
    END IF;
    IF target.status <> 'issued' OR EXISTS (SELECT 1 FROM invoicing_fiscal_document n
                                             WHERE n.institution_id = target.institution_id AND n.original_document_id = target.id) THEN
        RAISE EXCEPTION 'only an issued invoice without credit notes is voided'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'invoicing_invoice_void_request_status_chk';
    END IF;
    IF NEW.requested_at < target.issued_at
       OR (NEW.requested_at AT TIME ZONE 'America/Tegucigalpa')::date <> (target.issued_at AT TIME ZONE 'America/Tegucigalpa')::date THEN
        RAISE EXCEPTION 'an invoice is voided on the day it was issued, in Honduras'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'invoicing_invoice_void_request_day_chk';
    END IF;
    IF EXISTS (SELECT 1 FROM invoicing_invoice_void_request r
                WHERE r.institution_id = NEW.institution_id AND r.document_id = NEW.document_id
                  AND r.requested_at >= NEW.requested_at - interval '72 hours'
                  AND NOT EXISTS (SELECT 1 FROM invoicing_invoice_void_decision d
                                   WHERE d.institution_id = r.institution_id AND d.request_id = r.id)) THEN
        RAISE EXCEPTION 'an invoice has one pending void request at a time'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'invoicing_invoice_void_request_pending_chk';
    END IF;
    RETURN NEW;
END;
$$;

-- A decision: the author is the one of the session, it is neither the issuer of the invoice nor the author of the request, it comes
-- within 72 hours, and an approval is of an issued invoice without credit notes, on the day of its issuance.
CREATE FUNCTION invoicing_void_decision_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    actor  uuid := NULLIF(current_setting('app.actor_id', true), '')::uuid;
    asked  invoicing_invoice_void_request%ROWTYPE;
    target invoicing_fiscal_document%ROWTYPE;
BEGIN
    SELECT * INTO asked FROM invoicing_invoice_void_request
        WHERE institution_id = NEW.institution_id AND id = NEW.request_id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a decision names a void request of the institution' USING ERRCODE = 'check_violation';
    END IF;
    IF actor IS NULL OR NEW.decided_by <> actor THEN
        RAISE EXCEPTION 'a decision is written by its author' USING ERRCODE = 'check_violation';
    END IF;
    -- The invoice is locked for a rejection too, so every writer of the invoice takes turns in the same order.
    SELECT * INTO target FROM invoicing_fiscal_document
        WHERE institution_id = NEW.institution_id AND id = asked.document_id FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a void request names an invoice of the institution' USING ERRCODE = 'check_violation';
    END IF;
    IF target.issued_by = NEW.decided_by THEN
        RAISE EXCEPTION 'the one who issued an invoice never decides its void'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'invoicing_invoice_void_decision_issuer_chk';
    END IF;
    IF asked.requested_by = NEW.decided_by THEN
        RAISE EXCEPTION 'the one who requests a void never approves or rejects it'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'invoicing_invoice_void_decision_self_chk';
    END IF;
    IF NEW.decided_at < asked.requested_at OR NEW.decided_at > asked.requested_at + interval '72 hours' THEN
        RAISE EXCEPTION 'a void request is decided within 72 hours of its request'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'invoicing_invoice_void_decision_window_chk';
    END IF;
    IF NEW.decision = 'APPROVED' THEN
        IF target.status <> 'issued' OR EXISTS (SELECT 1 FROM invoicing_fiscal_document n
                                                 WHERE n.institution_id = target.institution_id
                                                   AND n.original_document_id = target.id) THEN
            RAISE EXCEPTION 'only an issued invoice without credit notes is voided'
                USING ERRCODE = 'check_violation', CONSTRAINT = 'invoicing_invoice_void_decision_status_chk';
        END IF;
        IF (NEW.decided_at AT TIME ZONE 'America/Tegucigalpa')::date <> (target.issued_at AT TIME ZONE 'America/Tegucigalpa')::date
           OR (clock_timestamp() AT TIME ZONE 'America/Tegucigalpa')::date
              <> (target.issued_at AT TIME ZONE 'America/Tegucigalpa')::date THEN
            RAISE EXCEPTION 'an invoice is voided on the day it was issued, in Honduras'
                USING ERRCODE = 'check_violation', CONSTRAINT = 'invoicing_invoice_void_decision_day_chk';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

-- At COMMIT an approved invoice is voided (the use case moves it with the decision; an approval that leaves its invoice issued would
-- be a record the status does not know about).
CREATE FUNCTION invoicing_void_decision_voids_invoice() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM invoicing_invoice_void_request q
                     JOIN invoicing_fiscal_document o ON o.institution_id = q.institution_id AND o.id = q.document_id
                    WHERE q.institution_id = NEW.institution_id AND q.id = NEW.request_id AND o.status = 'voided') THEN
        RAISE EXCEPTION 'an approved void leaves its invoice voided' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$;

REVOKE ALL ON FUNCTION invoicing_void_append_only_guard() FROM PUBLIC;
REVOKE ALL ON FUNCTION invoicing_void_request_before_insert() FROM PUBLIC;
REVOKE ALL ON FUNCTION invoicing_void_decision_before_insert() FROM PUBLIC;
REVOKE ALL ON FUNCTION invoicing_void_decision_voids_invoice() FROM PUBLIC;

CREATE TRIGGER invoicing_invoice_void_request_before_insert_trg
    BEFORE INSERT ON invoicing_invoice_void_request
    FOR EACH ROW EXECUTE FUNCTION invoicing_void_request_before_insert();
CREATE TRIGGER invoicing_invoice_void_request_append_only_trg
    BEFORE UPDATE OR DELETE ON invoicing_invoice_void_request
    FOR EACH ROW EXECUTE FUNCTION invoicing_void_append_only_guard();
CREATE TRIGGER invoicing_invoice_void_request_truncate_trg
    BEFORE TRUNCATE ON invoicing_invoice_void_request
    FOR EACH STATEMENT EXECUTE FUNCTION invoicing_void_append_only_guard();
CREATE TRIGGER invoicing_invoice_void_decision_before_insert_trg
    BEFORE INSERT ON invoicing_invoice_void_decision
    FOR EACH ROW EXECUTE FUNCTION invoicing_void_decision_before_insert();
CREATE TRIGGER invoicing_invoice_void_decision_append_only_trg
    BEFORE UPDATE OR DELETE ON invoicing_invoice_void_decision
    FOR EACH ROW EXECUTE FUNCTION invoicing_void_append_only_guard();
CREATE TRIGGER invoicing_invoice_void_decision_truncate_trg
    BEFORE TRUNCATE ON invoicing_invoice_void_decision
    FOR EACH STATEMENT EXECUTE FUNCTION invoicing_void_append_only_guard();
CREATE CONSTRAINT TRIGGER invoicing_invoice_void_decision_voids_invoice_trg
    AFTER INSERT ON invoicing_invoice_void_decision
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW WHEN (NEW.decision = 'APPROVED')
    EXECUTE FUNCTION invoicing_void_decision_voids_invoice();

-- ---------------------------------------------------------------------------------------------------------------------
-- The guard of the document (V52, V53) with the move issued -> voided, and a credit note refused on a voided invoice. Every other rule
-- stays as it was.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE OR REPLACE FUNCTION invoicing_fiscal_document_guard() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    r        invoicing_cai_range%ROWTYPE;
    original invoicing_fiscal_document%ROWTYPE;
    previous bigint;
BEGIN
    IF TG_OP IN ('DELETE', 'TRUNCATE') THEN
        RAISE EXCEPTION 'a fiscal document is never deleted' USING ERRCODE = 'restrict_violation';
    END IF;
    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'issued' THEN
            RAISE EXCEPTION 'a fiscal document is born issued' USING ERRCODE = 'check_violation';
        END IF;
        SELECT * INTO r FROM invoicing_cai_range WHERE institution_id = NEW.institution_id AND id = NEW.cai_range_id;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'the CAI range of a fiscal document must exist' USING ERRCODE = 'foreign_key_violation';
        END IF;
        IF (NEW.cai, NEW.document_type, NEW.establishment_code, NEW.emission_point_code, NEW.authorized_from,
            NEW.authorized_to, NEW.issuance_deadline)
                IS DISTINCT FROM
           (r.cai, r.document_type, r.establishment_code, r.emission_point_code, r.range_from, r.range_to,
            r.issuance_deadline) THEN
            RAISE EXCEPTION 'a fiscal document copies what its CAI range authorized' USING ERRCODE = 'check_violation';
        END IF;
        IF r.status NOT IN ('active', 'exhausted') THEN
            RAISE EXCEPTION 'a fiscal document is issued under an active range' USING ERRCODE = 'check_violation';
        END IF;
        -- An exhausted range issues only the document that took its last number (V51 lets the application move a range to
        -- exhausted at any counter, so the status alone is not proof).
        IF r.status = 'exhausted' AND NEW.sequence_number <> r.range_to THEN
            RAISE EXCEPTION 'an exhausted range issues only its last number' USING ERRCODE = 'check_violation';
        END IF;
        -- The counter of the range moves first, in this same transaction; the document takes the number it reached.
        IF NEW.sequence_number <> r.current_number THEN
            RAISE EXCEPTION 'the correlative of a fiscal document is the current number of its range'
                USING ERRCODE = 'check_violation';
        END IF;
        -- No gap: this is a check of the number that the counter gave, not a way of choosing it.
        SELECT COALESCE(max(sequence_number), r.range_from - 1) INTO previous FROM invoicing_fiscal_document
            WHERE institution_id = NEW.institution_id AND cai_range_id = NEW.cai_range_id;
        IF NEW.sequence_number <> previous + 1 THEN
            RAISE EXCEPTION 'the correlatives of a range are issued without gaps' USING ERRCODE = 'check_violation';
        END IF;
        -- The day of the deadline is the day in Honduras, both of the stated issuance and of the transaction itself, so a
        -- back-dated issued_at cannot carry a document past an expired deadline.
        IF (NEW.issued_at AT TIME ZONE 'America/Tegucigalpa')::date > r.issuance_deadline
           OR (clock_timestamp() AT TIME ZONE 'America/Tegucigalpa')::date > r.issuance_deadline THEN
            RAISE EXCEPTION 'a fiscal document is issued by the deadline of its range' USING ERRCODE = 'check_violation';
        END IF;
        IF NEW.document_type = 'credit_note' THEN
            -- The invoice is locked: two notes of it take turns (INV-29), and the one that waits reads the first one's lines.
            SELECT * INTO original FROM invoicing_fiscal_document
                WHERE institution_id = NEW.institution_id AND id = NEW.original_document_id FOR UPDATE;
            IF NOT FOUND OR original.document_type <> 'invoice' THEN
                RAISE EXCEPTION 'a credit note corrects an invoice of the institution' USING ERRCODE = 'check_violation';
            END IF;
            -- The invoice is locked, so this reads the status of the invoice after a void that was racing it has committed.
            IF original.status = 'voided' THEN
                RAISE EXCEPTION 'a voided invoice is not credited' USING ERRCODE = 'check_violation';
            END IF;
            IF (NEW.payment_id, NEW.currency) IS DISTINCT FROM (original.payment_id, original.currency) THEN
                RAISE EXCEPTION 'a credit note carries the payment and the currency of its invoice'
                    USING ERRCODE = 'check_violation';
            END IF;
            IF (NEW.establishment_code, NEW.emission_point_code)
                    IS DISTINCT FROM (original.establishment_code, original.emission_point_code) THEN
                RAISE EXCEPTION 'a credit note is issued at the establishment and emission point of its invoice'
                    USING ERRCODE = 'check_violation';
            END IF;
            IF NEW.issued_by = original.issued_by THEN
                RAISE EXCEPTION 'the one who issued an invoice never credits it' USING ERRCODE = 'check_violation';
            END IF;
            IF NEW.issued_at < original.issued_at THEN
                RAISE EXCEPTION 'a credit note is not dated before its invoice' USING ERRCODE = 'check_violation';
            END IF;
        END IF;
        RETURN NEW;
    END IF;
    -- UPDATE: nothing but the forward move of the status.
    IF (to_jsonb(NEW) - 'status') IS DISTINCT FROM (to_jsonb(OLD) - 'status') THEN
        RAISE EXCEPTION 'an issued fiscal document never changes' USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.status <> OLD.status THEN
        -- issued -> voided needs the APPROVED decision of a void request of this invoice that this same database transaction
        -- wrote (V56), and an invoice with credit notes is never voided. voided -> anything and credited -> voided stay refused.
        IF OLD.status = 'issued' AND NEW.status = 'voided' THEN
            IF OLD.document_type <> 'invoice' THEN
                RAISE EXCEPTION 'only an invoice is voided, together with the approval of its void request'
                    USING ERRCODE = 'restrict_violation';
            END IF;
            IF NOT EXISTS (SELECT 1 FROM invoicing_invoice_void_decision d
                             JOIN invoicing_invoice_void_request q ON q.institution_id = d.institution_id AND q.id = d.request_id
                            WHERE q.institution_id = OLD.institution_id AND q.document_id = OLD.id AND d.decision = 'APPROVED'
                              AND d.posting_xid = pg_current_xact_id()::text::bigint) THEN
                RAISE EXCEPTION 'an invoice is voided together with the approval of its void request'
                    USING ERRCODE = 'restrict_violation';
            END IF;
            IF EXISTS (SELECT 1 FROM invoicing_fiscal_document n
                        WHERE n.institution_id = OLD.institution_id AND n.original_document_id = OLD.id) THEN
                RAISE EXCEPTION 'an invoice with credit notes is not voided' USING ERRCODE = 'restrict_violation';
            END IF;
            RETURN NEW;
        END IF;
        -- credited needs a credit note of the invoice, and only an invoice is credited.
        IF NOT (OLD.status = 'issued' AND NEW.status = 'credited') THEN
            RAISE EXCEPTION 'that change of status of a fiscal document is not allowed' USING ERRCODE = 'restrict_violation';
        END IF;
        IF OLD.document_type <> 'invoice' THEN
            RAISE EXCEPTION 'only an invoice becomes credited, together with a credit note of it'
                USING ERRCODE = 'restrict_violation';
        END IF;
        IF NOT EXISTS (SELECT 1 FROM invoicing_fiscal_document n
                        WHERE n.institution_id = OLD.institution_id AND n.original_document_id = OLD.id) THEN
            RAISE EXCEPTION 'an invoice becomes credited together with a credit note of it' USING ERRCODE = 'restrict_violation';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

-- ---------------------------------------------------------------------------------------------------------------------
-- One invoice per payment, except the voided ones: a voided invoice frees its payment for a new invoice. A credited invoice still
-- holds it. When the status of a row moves to voided inside a transaction the row leaves the index with its new version, so the new
-- invoice of the same transaction is accepted; a second invoice while the first one is not voided is refused as before.
-- ---------------------------------------------------------------------------------------------------------------------
DROP INDEX invoicing_fiscal_document_payment_uq;
CREATE UNIQUE INDEX invoicing_fiscal_document_payment_uq
    ON invoicing_fiscal_document (institution_id, payment_id)
    WHERE document_type = 'invoice' AND status <> 'voided';

-- ---------------------------------------------------------------------------------------------------------------------
-- Row-level security and privileges
-- ---------------------------------------------------------------------------------------------------------------------
ALTER TABLE invoicing_invoice_void_request  ENABLE ROW LEVEL SECURITY;
ALTER TABLE invoicing_invoice_void_request  FORCE  ROW LEVEL SECURITY;
ALTER TABLE invoicing_invoice_void_decision ENABLE ROW LEVEL SECURITY;
ALTER TABLE invoicing_invoice_void_decision FORCE  ROW LEVEL SECURITY;

CREATE POLICY invoicing_invoice_void_request_institution_isolation ON invoicing_invoice_void_request
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);
CREATE POLICY invoicing_invoice_void_decision_institution_isolation ON invoicing_invoice_void_decision
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);

REVOKE ALL ON invoicing_invoice_void_request  FROM PUBLIC;
REVOKE ALL ON invoicing_invoice_void_decision FROM PUBLIC;

GRANT SELECT, INSERT ON invoicing_invoice_void_request  TO confia_admin_app;
GRANT SELECT, INSERT ON invoicing_invoice_void_decision TO confia_admin_app;
-- The read-only role sees the request and the decision without the free text of the reason (as the credit notes, V53).
GRANT SELECT (institution_id, id, document_id, reason_code, requested_by, requested_at, request_key, request_hash)
    ON invoicing_invoice_void_request TO confia_readonly;
GRANT SELECT ON invoicing_invoice_void_decision TO confia_readonly;
-- confia_portal_app: no grant, staff data. confia_owner: schema owner, without BYPASSRLS, and bound by every trigger above.
-- UPDATE (status) on the invoice was granted in V53 and stays the only column the application role can change.
