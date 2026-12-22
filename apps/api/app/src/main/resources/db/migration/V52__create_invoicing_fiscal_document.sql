-- Fifty-second migration (F5, deliverables 2, 3 and 4; docs/cortes/invoicing-invoice-issuance.md). Creates the fiscal document
-- (the invoice of a confirmed payment) and its lines, and lets the application role move the counter of a CAI range forward.
--
-- PROVISIONAL VALUES (PENDING VALIDATION WITH THE ACCOUNTANT, docs/04-cumplimiento-fiscal-sar.md sections 2, 7 and 9, risk R02):
-- the type code and the lengths of the number segments (they are kept as separate columns and the display format lives in the
-- domain), the rule that prorates the tax and the discount of a charge paid in part, who the receiver is and whether an RTN
-- is mandatory, and the legends (not stored here: the document reserves no text it was not given). No real fiscal document is
-- issued until they are validated.
--
-- INV-25 (an issued document is never modified nor deleted): both tables are INSERT-ONLY. A trigger refuses every DELETE and
-- TRUNCATE (also to the schema owner) and every UPDATE of the lines; on the document it refuses every UPDATE except the
-- forward move of its status (issued -> voided | credited, credited -> credited), which the cuts of the voiding and of the
-- credit note will use; no role holds an UPDATE grant now. The content hash (SHA-256 of the structured content, computed by the
-- domain) is stored at issuance.
--
-- INV-26 (one number is never issued twice): unique (institution, range, correlative). INV-27 (issued under an active range,
-- within its numbers and before its deadline): the insert trigger reads the range row and refuses a document whose copy of
-- the CAI, the type, the codes, the authorized numbers and the deadline differs from the range, a range that is neither active
-- nor exhausted, a correlative that is not the counter of the range (so the counter moves FIRST, in the same transaction, with
-- the row of the range locked) and not the previous correlative of the range plus one (no gap), and an issuance after the
-- deadline day in Honduras. INV-30: the totals are the exact sums of the lines, proven by a deferred constraint trigger on the
-- document and on every line, so it holds whatever the order of the inserts of one transaction and a line added later breaks
-- it (every line is above zero).
--
-- The receiver's RTN is a fiscal datum (docs/08-datos-privacidad-y-retencion.md, "RTN del encargado"): it is stored ONLY
-- ENCRYPTED BY COLUMN (receiver_rtn_encrypted, the v1:<dek>:<iv>:<ciphertext>:<tag> format of ColumnEncryptionService, as
-- guardians_guardian.rtn_encrypted) and the read-only role does not see the column. The hash covers the plain RTN, so it is
-- verified after decrypting. The issuer's RTN is the institution's own and is public on the document.
--
-- The payment and the charges of a document are references to the payments and charges modules, validated by the issuance use
-- through their public API: there is no foreign key to their tables, so the document stays an autonomous snapshot and the
-- invoicing module does not depend on their schema. One invoice per payment is guaranteed here by a partial unique index.
--
-- The institution comes from the session, never from a request: forced row-level security keeps one institution from reading or
-- writing the rows of another.

CREATE TABLE invoicing_fiscal_document (
    institution_id         UUID          NOT NULL,
    id                     UUID          NOT NULL,
    document_type          VARCHAR(20)   NOT NULL,
    cai_range_id           UUID          NOT NULL,
    -- The number, in the four segments the range gives (docs/04, section 2). PROVISIONAL: type_code of the invoice.
    establishment_code     VARCHAR(10)   NOT NULL,
    emission_point_code    VARCHAR(10)   NOT NULL,
    type_code              CHAR(2)       NOT NULL,
    sequence_number        BIGINT        NOT NULL,
    -- What the SAR authorized, as it was when the document was issued.
    cai                    VARCHAR(50)   NOT NULL,
    authorized_from        BIGINT        NOT NULL,
    authorized_to          BIGINT        NOT NULL,
    issuance_deadline      DATE          NOT NULL,
    issued_at              TIMESTAMPTZ   NOT NULL DEFAULT clock_timestamp(),
    -- The issuer as it was (docs/04, section 9).
    issuer_name            VARCHAR(200)  NOT NULL,
    issuer_rtn             VARCHAR(20)   NOT NULL,
    issuer_address         VARCHAR(500)  NOT NULL,
    -- The receiver. PROVISIONAL (see above). The RTN is optional and encrypted by column.
    receiver_name          VARCHAR(200)  NOT NULL,
    receiver_rtn_encrypted TEXT,
    subtotal               NUMERIC(14,4) NOT NULL,
    discount_total         NUMERIC(14,4) NOT NULL,
    tax_total              NUMERIC(14,4) NOT NULL,
    grand_total            NUMERIC(14,4) NOT NULL,
    currency               CHAR(3)       NOT NULL,
    status                 VARCHAR(20)   NOT NULL DEFAULT 'issued',
    -- The confirmed payment this invoices (a reference to payments_payment, validated by the use case).
    payment_id             UUID          NOT NULL,
    -- SHA-256 of the structured content, lowercase hexadecimal.
    content_hash           CHAR(64)      NOT NULL,
    issued_by              UUID          NOT NULL,
    -- The Idempotency-Key of the request that issued it, PERMANENT, with the hash of what it asked (as payments_payment).
    request_key            VARCHAR(128)  NOT NULL,
    request_hash           CHAR(64)      NOT NULL,
    CONSTRAINT invoicing_fiscal_document_pk PRIMARY KEY (institution_id, id),
    CONSTRAINT invoicing_fiscal_document_range_fk FOREIGN KEY (institution_id, cai_range_id)
        REFERENCES invoicing_cai_range (institution_id, id),
    -- INV-26: a number of a range is issued once.
    CONSTRAINT invoicing_fiscal_document_number_uq UNIQUE (institution_id, cai_range_id, sequence_number),
    -- The target of the foreign key of the lines, which carries the currency so that a line cannot be in another one.
    CONSTRAINT invoicing_fiscal_document_currency_uq UNIQUE (institution_id, id, currency),
    CONSTRAINT invoicing_fiscal_document_key_uq UNIQUE (institution_id, request_key),
    CONSTRAINT invoicing_fiscal_document_type_chk CHECK (document_type IN ('invoice', 'credit_note', 'debit_note', 'receipt')),
    CONSTRAINT invoicing_fiscal_document_status_chk CHECK (status IN ('issued', 'voided', 'credited')),
    CONSTRAINT invoicing_fiscal_document_codes_chk CHECK (
        establishment_code ~ '^[A-Za-z0-9]{1,10}$' AND emission_point_code ~ '^[A-Za-z0-9]{1,10}$'
        AND type_code ~ '^[0-9]{2}$'),
    CONSTRAINT invoicing_fiscal_document_cai_chk CHECK (cai ~ '^[A-Za-z0-9-]{1,50}$'),
    CONSTRAINT invoicing_fiscal_document_numbers_chk CHECK (
        authorized_from > 0 AND authorized_to >= authorized_from AND authorized_to <= 9007199254740991
        AND sequence_number BETWEEN authorized_from AND authorized_to),
    CONSTRAINT invoicing_fiscal_document_issuer_chk CHECK (
        issuer_rtn ~ '^[0-9]{1,20}$' AND char_length(btrim(issuer_name)) >= 1 AND char_length(btrim(issuer_address)) >= 1),
    CONSTRAINT invoicing_fiscal_document_receiver_chk CHECK (
        char_length(btrim(receiver_name)) >= 1
        AND (receiver_rtn_encrypted IS NULL
             OR receiver_rtn_encrypted ~ '^v1:[^:]+:[A-Za-z0-9+/=]+:[A-Za-z0-9+/=]+:[A-Za-z0-9+/=]+$')),
    CONSTRAINT invoicing_fiscal_document_currency_chk CHECK (currency IN ('HNL', 'USD')),
    -- Every amount of the ledger is in the minor unit of its currency (INV-40).
    CONSTRAINT invoicing_fiscal_document_amounts_chk CHECK (
        subtotal > 0 AND discount_total >= 0 AND tax_total >= 0 AND grand_total > 0
        AND subtotal = round(subtotal, 2) AND discount_total = round(discount_total, 2)
        AND tax_total = round(tax_total, 2) AND grand_total = round(grand_total, 2)),
    CONSTRAINT invoicing_fiscal_document_balance_chk CHECK (grand_total = subtotal - discount_total + tax_total),
    CONSTRAINT invoicing_fiscal_document_hash_chk CHECK (content_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT invoicing_fiscal_document_key_chk CHECK (request_key ~ '^[!-~]{1,128}$'),
    CONSTRAINT invoicing_fiscal_document_request_hash_chk CHECK (request_hash ~ '^[0-9a-f]{64}$')
);

-- One invoice per payment. A later cut that voids an invoice decides whether the payment can be invoiced again.
CREATE UNIQUE INDEX invoicing_fiscal_document_payment_uq
    ON invoicing_fiscal_document (institution_id, payment_id)
    WHERE document_type = 'invoice';

-- The list of the documents, newest first.
CREATE INDEX invoicing_fiscal_document_issued_idx ON invoicing_fiscal_document (institution_id, issued_at DESC, id);

CREATE TABLE invoicing_fiscal_document_line (
    institution_id   UUID          NOT NULL,
    id               UUID          NOT NULL,
    document_id      UUID          NOT NULL,
    line_number      INTEGER       NOT NULL,
    -- The charge this line invoices (a reference to charges_charge, validated by the use case).
    charge_id        UUID          NOT NULL,
    description      VARCHAR(300)  NOT NULL,
    quantity         INTEGER       NOT NULL,
    -- The price before discount and without tax: line_total - tax_amount + discount_amount (per unit).
    unit_price       NUMERIC(14,4) NOT NULL,
    discount_amount  NUMERIC(14,4) NOT NULL,
    -- NULL for an exempt line. PROVISIONAL: the tax and the discount are prorated to the amount applied (domain).
    tax_rate_percent NUMERIC(7,4),
    tax_amount       NUMERIC(14,4) NOT NULL,
    line_total       NUMERIC(14,4) NOT NULL,
    currency         CHAR(3)       NOT NULL,
    CONSTRAINT invoicing_fiscal_document_line_pk PRIMARY KEY (institution_id, id),
    CONSTRAINT invoicing_fiscal_document_line_document_fk FOREIGN KEY (institution_id, document_id, currency)
        REFERENCES invoicing_fiscal_document (institution_id, id, currency),
    CONSTRAINT invoicing_fiscal_document_line_position_uq UNIQUE (institution_id, document_id, line_number),
    -- A charge is invoiced once per document.
    CONSTRAINT invoicing_fiscal_document_line_charge_uq UNIQUE (institution_id, document_id, charge_id),
    CONSTRAINT invoicing_fiscal_document_line_shape_chk CHECK (
        line_number >= 1 AND quantity >= 1 AND char_length(btrim(description)) >= 1),
    CONSTRAINT invoicing_fiscal_document_line_amounts_chk CHECK (
        unit_price > 0 AND discount_amount >= 0 AND tax_amount >= 0 AND line_total > 0
        AND unit_price = round(unit_price, 2) AND discount_amount = round(discount_amount, 2)
        AND tax_amount = round(tax_amount, 2) AND line_total = round(line_total, 2)),
    CONSTRAINT invoicing_fiscal_document_line_rate_chk CHECK (
        -- IS NOT NULL is explicit: a comparison with NULL is unknown, and a CHECK passes on unknown.
        (tax_rate_percent IS NULL AND tax_amount = 0)
        OR (tax_rate_percent IS NOT NULL AND tax_rate_percent > 0 AND tax_rate_percent <= 100)),
    -- The identity of the line.
    CONSTRAINT invoicing_fiscal_document_line_identity_chk CHECK (
        quantity * unit_price - discount_amount + tax_amount = line_total)
);

-- ---------------------------------------------------------------------------------------------------------------------
-- INV-25, INV-26, INV-27: the guard of the document.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE FUNCTION invoicing_fiscal_document_guard() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    r        invoicing_cai_range%ROWTYPE;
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
        RETURN NEW;
    END IF;
    -- UPDATE: nothing but the forward move of the status.
    IF (to_jsonb(NEW) - 'status') IS DISTINCT FROM (to_jsonb(OLD) - 'status') THEN
        RAISE EXCEPTION 'an issued fiscal document never changes' USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.status <> OLD.status AND NOT (
            OLD.status = 'issued' AND NEW.status IN ('voided', 'credited')) THEN
        RAISE EXCEPTION 'that change of status of a fiscal document is not allowed' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION invoicing_fiscal_document_guard() FROM PUBLIC;

CREATE TRIGGER invoicing_fiscal_document_guard_trg
    BEFORE INSERT OR UPDATE OR DELETE ON invoicing_fiscal_document
    FOR EACH ROW EXECUTE FUNCTION invoicing_fiscal_document_guard();
-- TRUNCATE skips the row triggers, so a statement trigger refuses it as well, also to the schema owner.
CREATE TRIGGER invoicing_fiscal_document_truncate_trg
    BEFORE TRUNCATE ON invoicing_fiscal_document
    FOR EACH STATEMENT EXECUTE FUNCTION invoicing_fiscal_document_guard();

-- A line is never updated nor deleted; it is inserted with its document.
CREATE FUNCTION invoicing_fiscal_document_line_guard() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
BEGIN
    RAISE EXCEPTION 'a line of a fiscal document never changes' USING ERRCODE = 'restrict_violation';
END;
$$;

REVOKE ALL ON FUNCTION invoicing_fiscal_document_line_guard() FROM PUBLIC;

CREATE TRIGGER invoicing_fiscal_document_line_guard_trg
    BEFORE UPDATE OR DELETE ON invoicing_fiscal_document_line
    FOR EACH ROW EXECUTE FUNCTION invoicing_fiscal_document_line_guard();
CREATE TRIGGER invoicing_fiscal_document_line_truncate_trg
    BEFORE TRUNCATE ON invoicing_fiscal_document_line
    FOR EACH STATEMENT EXECUTE FUNCTION invoicing_fiscal_document_line_guard();

-- ---------------------------------------------------------------------------------------------------------------------
-- INV-30: the totals of a document are the exact sums of its lines, and it has at least one.
-- ---------------------------------------------------------------------------------------------------------------------
-- One trigger function for the document and for its lines: it finds the document of the row and compares. It calls nothing else,
-- so the application role needs no privilege on any helper.
CREATE FUNCTION invoicing_fiscal_document_keeps_whole() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    document uuid;
    n        bigint;
    gross    numeric;
    discount numeric;
    tax      numeric;
    total    numeric;
    d        invoicing_fiscal_document%ROWTYPE;
BEGIN
    IF TG_TABLE_NAME = 'invoicing_fiscal_document' THEN
        document := NEW.id;
    ELSE
        document := NEW.document_id;
    END IF;
    SELECT count(*), COALESCE(sum(quantity * unit_price), 0), COALESCE(sum(discount_amount), 0),
           COALESCE(sum(tax_amount), 0), COALESCE(sum(line_total), 0)
      INTO n, gross, discount, tax, total
      FROM invoicing_fiscal_document_line WHERE institution_id = NEW.institution_id AND document_id = document;
    SELECT * INTO d FROM invoicing_fiscal_document WHERE institution_id = NEW.institution_id AND id = document;
    IF n = 0 OR (d.subtotal, d.discount_total, d.tax_total, d.grand_total) IS DISTINCT FROM (gross, discount, tax, total) THEN
        RAISE EXCEPTION 'the totals of a fiscal document are the sums of its lines'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'invoicing_fiscal_document_total_chk';
    END IF;
    RETURN NULL;
END;
$$;

REVOKE ALL ON FUNCTION invoicing_fiscal_document_keeps_whole() FROM PUBLIC;

CREATE CONSTRAINT TRIGGER invoicing_fiscal_document_keeps_whole_doc_trg
    AFTER INSERT ON invoicing_fiscal_document
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION invoicing_fiscal_document_keeps_whole();
CREATE CONSTRAINT TRIGGER invoicing_fiscal_document_keeps_whole_line_trg
    AFTER INSERT ON invoicing_fiscal_document_line
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION invoicing_fiscal_document_keeps_whole();

-- ---------------------------------------------------------------------------------------------------------------------
-- Row-level security and privileges
-- ---------------------------------------------------------------------------------------------------------------------
ALTER TABLE invoicing_fiscal_document ENABLE ROW LEVEL SECURITY;
ALTER TABLE invoicing_fiscal_document FORCE  ROW LEVEL SECURITY;
CREATE POLICY invoicing_fiscal_document_institution_isolation ON invoicing_fiscal_document
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);

ALTER TABLE invoicing_fiscal_document_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE invoicing_fiscal_document_line FORCE  ROW LEVEL SECURITY;
CREATE POLICY invoicing_fiscal_document_line_institution_isolation ON invoicing_fiscal_document_line
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);

REVOKE ALL ON invoicing_fiscal_document FROM PUBLIC;
REVOKE ALL ON invoicing_fiscal_document_line FROM PUBLIC;

-- INSERT and SELECT only: the status moves forward in the cuts of the voiding and of the credit note, which will grant it.
GRANT SELECT, INSERT ON invoicing_fiscal_document TO confia_admin_app;
GRANT SELECT, INSERT ON invoicing_fiscal_document_line TO confia_admin_app;
-- The read-only role reads everything but the encrypted RTN of the receiver.
GRANT SELECT (institution_id, id, document_type, cai_range_id, establishment_code, emission_point_code, type_code,
              sequence_number, cai, authorized_from, authorized_to, issuance_deadline, issued_at, issuer_name, issuer_rtn,
              issuer_address, receiver_name, subtotal, discount_total, tax_total, grand_total, currency, status, payment_id,
              content_hash, issued_by, request_key, request_hash)
    ON invoicing_fiscal_document TO confia_readonly;
GRANT SELECT ON invoicing_fiscal_document_line TO confia_readonly;
-- confia_portal_app: no grant, staff data. confia_owner: schema owner, without BYPASSRLS.

-- ---------------------------------------------------------------------------------------------------------------------
-- The counter of the CAI ranges. V51 deliberately did not grant it: the issuance use case moves it, one number per issued
-- document, with the row locked, and the trigger of V51 already refuses to take it back, to move the version or the last
-- change back, or to change anything the SAR authorized. The status may move active -> exhausted with the last number
-- (allowed since V51), which is why the grant of the status is the one V51 gave.
-- ---------------------------------------------------------------------------------------------------------------------
GRANT UPDATE (current_number) ON invoicing_cai_range TO confia_admin_app;
