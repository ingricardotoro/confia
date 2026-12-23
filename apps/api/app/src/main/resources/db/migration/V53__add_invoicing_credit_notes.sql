-- Fifty-third migration (F5, deliverable 6; docs/cortes/invoicing-credit-notes.md). A credit note is a fiscal document of type
-- credit_note that corrects an issued invoice, whole or in part, line by line. It lives in the tables of V52: the document gains the
-- reference to its invoice and the reason, the line gains the reference to the line it credits, and the guards of V52 learn what
-- a note must agree with in its invoice.
--
-- PROVISIONAL VALUES (PENDING VALIDATION WITH THE ACCOUNTANT, docs/04-cumplimiento-fiscal-sar.md, risk R02): the catalog of reasons
-- (amount_error, concept_error, later_scholarship_or_discount, payment_refund, other with text), the rule that credits by line and
-- prorates the tax and the discount, and the type code of the note (03; the database copies the type code from the range and does
-- not fix it). No real credit note is issued until the accountant validates them.
--
-- INV-25 (an issued document is never modified nor deleted) holds for the note exactly as for the invoice: the same triggers refuse
-- every UPDATE, DELETE and TRUNCATE. The one thing that moves is the status of the INVOICE, issued -> credited, and only together
-- with a credit note of it (V52 allowed issued -> voided | credited with nothing to prove it; the voiding cut will bring the record
-- that justifies voided, so it is closed here, for every role, until then). The application role gets UPDATE on that one column.
--
-- INV-29 IN THE DATABASE: for each line of an invoice, what the credit notes credit of it (the line total, and the tax, the discount
-- and the base inside it) never exceeds the line. It is proven at COMMIT by a deferred constraint trigger on every line of a note, so
-- it holds for one note, for several notes of one transaction and for notes of different transactions. Two notes of the same invoice
-- that race take turns: the guard of the document and of the line lock the row of the invoice FOR UPDATE, the second waits for the
-- first and, when it resumes, the check reads the first one's committed lines. That reading needs a fresh snapshot per statement,
-- which only READ COMMITTED and SERIALIZABLE give (the use case runs under READ COMMITTED, ADR-0010 note of 2026-12-21), so the check
-- refuses to guess under REPEATABLE READ.
--
-- WHAT A NOTE MUST AGREE WITH IN ITS INVOICE (the insert guard): the invoice exists in the institution and is an invoice, the note
-- carries the payment and the currency of the invoice and is issued at its establishment and emission point (payment_id stays NOT NULL and the one-invoice-per-payment index is only for
-- invoices, so no column is relaxed and no second invoice of a payment appears), it is written by someone other than the one who
-- issued the invoice (segregation of duties, docs/03-seguridad.md 5.3) and it is not dated before it. Its lines name lines of that
-- invoice and repeat their charge and their rate. The number comes from a range of type credit_note: the guard of V52 already
-- compares the type of the document with the type of the range, and every other rule of V52 (the counter, no gap, the deadline day in
-- Honduras, the totals as the sums of the lines) holds for notes unchanged.
--
-- The actor of the note is issued_by (as in the invoice). The reason text is free text that may name a person: it is stored here
-- only, the read-only role does not see it, and it never reaches the ledger or the audit trail (the code of the reason does).
--
-- NOT HERE (the use case, T2, and V54): that the ledger posting and the credit of the student exist for every note (V54 makes the
-- ledger transaction and the credit row refuse to exist without each other and without the note), and the rule that a voided invoice
-- is not credited (the invoice cannot be voided yet; the voiding cut adds it to the guard).
--
-- Trigger functions are SECURITY INVOKER with a fixed search_path and no PUBLIC execute. The institution comes from the session,
-- never from a request: forced row-level security keeps one institution from reading or writing another.

-- ---------------------------------------------------------------------------------------------------------------------
-- The reference to the invoice, the reason and the line that is credited
-- ---------------------------------------------------------------------------------------------------------------------
ALTER TABLE invoicing_fiscal_document
    ADD COLUMN original_document_id UUID,
    ADD COLUMN credit_reason_code   VARCHAR(40),
    ADD COLUMN credit_reason_text   VARCHAR(500);

ALTER TABLE invoicing_fiscal_document
    ADD CONSTRAINT invoicing_fiscal_document_original_fk FOREIGN KEY (institution_id, original_document_id)
        REFERENCES invoicing_fiscal_document (institution_id, id),
    -- A credit note names its invoice and a reason of the catalog (the text is required for «other» and optional for the rest);
    -- nothing else carries them. IS NOT NULL is explicit: a CHECK passes on unknown.
    ADD CONSTRAINT invoicing_fiscal_document_credit_shape_chk CHECK (
        (document_type = 'credit_note'
            AND original_document_id IS NOT NULL AND original_document_id <> id
            AND credit_reason_code IS NOT NULL
            AND credit_reason_code IN ('amount_error', 'concept_error', 'later_scholarship_or_discount', 'payment_refund',
                                       'other')
            AND (credit_reason_code <> 'other' OR credit_reason_text IS NOT NULL)
            AND (credit_reason_text IS NULL OR char_length(btrim(credit_reason_text)) BETWEEN 1 AND 500))
        OR (document_type <> 'credit_note'
            AND original_document_id IS NULL AND credit_reason_code IS NULL AND credit_reason_text IS NULL));

-- The notes of an invoice, for its detail.
CREATE INDEX invoicing_fiscal_document_original_idx ON invoicing_fiscal_document (institution_id, original_document_id)
    WHERE original_document_id IS NOT NULL;

ALTER TABLE invoicing_fiscal_document_line
    ADD COLUMN original_line_id UUID;

ALTER TABLE invoicing_fiscal_document_line
    ADD CONSTRAINT invoicing_fiscal_document_line_original_fk FOREIGN KEY (institution_id, original_line_id)
        REFERENCES invoicing_fiscal_document_line (institution_id, id);

-- What the notes credited of a line, for the sums of INV-29.
CREATE INDEX invoicing_fiscal_document_line_original_idx
    ON invoicing_fiscal_document_line (institution_id, original_line_id) WHERE original_line_id IS NOT NULL;

-- ---------------------------------------------------------------------------------------------------------------------
-- The guard of the document (V52) with what a credit note must agree with in its invoice, and the status of the invoice that
-- moves forward only together with a note of it. Every rule of V52 stays as it was.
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
        -- V52 let issued move to voided or credited. Voided has no record to justify it yet (the voiding cut will add it), so
        -- it is refused to every role until then; credited needs a credit note of the invoice, and only an invoice is credited.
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

-- At COMMIT the invoice of a note is credited (the use case moves it with the first note; a note that leaves its invoice issued
-- would be a document the status does not know about).
CREATE FUNCTION invoicing_credit_note_credits_invoice() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM invoicing_fiscal_document o
                    WHERE o.institution_id = NEW.institution_id AND o.id = NEW.original_document_id AND o.status = 'credited') THEN
        RAISE EXCEPTION 'an invoice with a credit note is credited' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$;

REVOKE ALL ON FUNCTION invoicing_credit_note_credits_invoice() FROM PUBLIC;

CREATE CONSTRAINT TRIGGER invoicing_credit_note_credits_invoice_trg
    AFTER INSERT ON invoicing_fiscal_document
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW WHEN (NEW.document_type = 'credit_note')
    EXECUTE FUNCTION invoicing_credit_note_credits_invoice();

-- ---------------------------------------------------------------------------------------------------------------------
-- The line of a document: a line of a note credits a line of its invoice (the document of the line is read here, so the row of
-- the document is already there when its lines come)
-- ---------------------------------------------------------------------------------------------------------------------
CREATE FUNCTION invoicing_fiscal_document_line_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    d invoicing_fiscal_document%ROWTYPE;
    o invoicing_fiscal_document_line%ROWTYPE;
BEGIN
    SELECT * INTO d FROM invoicing_fiscal_document WHERE institution_id = NEW.institution_id AND id = NEW.document_id;
    IF NOT FOUND THEN
        -- The foreign key of the line refuses it.
        RETURN NEW;
    END IF;
    IF d.document_type <> 'credit_note' THEN
        IF NEW.original_line_id IS NOT NULL THEN
            RAISE EXCEPTION 'only a credit note credits lines' USING ERRCODE = 'check_violation';
        END IF;
        RETURN NEW;
    END IF;
    IF NEW.original_line_id IS NULL THEN
        RAISE EXCEPTION 'a line of a credit note names the line it credits' USING ERRCODE = 'check_violation';
    END IF;
    SELECT * INTO o FROM invoicing_fiscal_document_line WHERE institution_id = NEW.institution_id AND id = NEW.original_line_id;
    IF NOT FOUND OR o.document_id <> d.original_document_id THEN
        RAISE EXCEPTION 'a credit note credits only lines of its own invoice' USING ERRCODE = 'check_violation';
    END IF;
    IF (NEW.charge_id, NEW.tax_rate_percent, NEW.currency) IS DISTINCT FROM (o.charge_id, o.tax_rate_percent, o.currency) THEN
        RAISE EXCEPTION 'a line of a credit note repeats the charge, the rate and the currency of the line it credits'
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION invoicing_fiscal_document_line_before_insert() FROM PUBLIC;

CREATE TRIGGER invoicing_fiscal_document_line_before_insert_trg
    BEFORE INSERT ON invoicing_fiscal_document_line
    FOR EACH ROW EXECUTE FUNCTION invoicing_fiscal_document_line_before_insert();

-- ---------------------------------------------------------------------------------------------------------------------
-- INV-29: what the notes credit of a line never exceeds the line. Proven at COMMIT for every line of a note, so it holds whatever
-- the order of the inserts of a transaction and across transactions.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE FUNCTION invoicing_credit_note_line_within_invoice() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    o        invoicing_fiscal_document_line%ROWTYPE;
    gross    numeric;
    discount numeric;
    tax      numeric;
    total    numeric;
BEGIN
    -- The sums below must see the notes that committed while this transaction waited for the lock of the invoice: a snapshot per
    -- statement (READ COMMITTED) or detection of the conflict (SERIALIZABLE). Under REPEATABLE READ they would not, so refuse.
    IF current_setting('transaction_isolation') = 'repeatable read' THEN
        RAISE EXCEPTION 'credit notes are issued under READ COMMITTED or SERIALIZABLE' USING ERRCODE = 'check_violation';
    END IF;
    SELECT * INTO o FROM invoicing_fiscal_document_line WHERE institution_id = NEW.institution_id AND id = NEW.original_line_id;
    -- The invoice is locked until the end of the transaction (the document guard did it already; this covers a line added later).
    PERFORM 1 FROM invoicing_fiscal_document
        WHERE institution_id = o.institution_id AND id = o.document_id FOR UPDATE;
    SELECT COALESCE(sum(l.quantity * l.unit_price), 0), COALESCE(sum(l.discount_amount), 0), COALESCE(sum(l.tax_amount), 0),
           COALESCE(sum(l.line_total), 0)
      INTO gross, discount, tax, total
      FROM invoicing_fiscal_document_line l
     WHERE l.institution_id = NEW.institution_id AND l.original_line_id = NEW.original_line_id;
    IF total > o.line_total OR tax > o.tax_amount OR discount > o.discount_amount OR gross > o.quantity * o.unit_price THEN
        RAISE EXCEPTION 'the credit notes of a line never credit more than the line'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'invoicing_fiscal_document_line_credit_chk';
    END IF;
    RETURN NULL;
END;
$$;

REVOKE ALL ON FUNCTION invoicing_credit_note_line_within_invoice() FROM PUBLIC;

CREATE CONSTRAINT TRIGGER invoicing_credit_note_line_within_invoice_trg
    AFTER INSERT ON invoicing_fiscal_document_line
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW WHEN (NEW.original_line_id IS NOT NULL)
    EXECUTE FUNCTION invoicing_credit_note_line_within_invoice();

-- ---------------------------------------------------------------------------------------------------------------------
-- Privileges
-- ---------------------------------------------------------------------------------------------------------------------
-- The application role moves the status of an invoice forward with its first credit note, and locks the invoice (SELECT ... FOR
-- UPDATE needs it). It changes nothing else: the grant is on the one column and the trigger above decides the value.
GRANT UPDATE (status) ON invoicing_fiscal_document TO confia_admin_app;
-- The read-only role sees the reference and the code of the reason, not the free text of the reason.
GRANT SELECT (original_document_id, credit_reason_code) ON invoicing_fiscal_document TO confia_readonly;
-- confia_readonly already holds SELECT on the lines (V52), which covers original_line_id.
