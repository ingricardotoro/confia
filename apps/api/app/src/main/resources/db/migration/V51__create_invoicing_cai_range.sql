-- Fifty-first migration (F5, deliverable 1; docs/cortes/invoicing-cai-ranges.md). Creates the CAI ranges that the SAR
-- authorizes (docs/04-cumplimiento-fiscal-sar.md, section 3): one row per authorization for a combination of
-- establishment, emission point and document type. The correlative that a document takes is NOT assigned here: this cut
-- registers, activates and suspends ranges and shows their consumption; the issuance cut will advance current_number.
--
-- PROVISIONAL VALUES (PENDING VALIDATION WITH THE ACCOUNTANT, docs/04 sections 2 and 3, risk R02): the length of the CAI
-- (50), the length and alphabet of the establishment and emission point codes, and the document type names. No real fiscal
-- document is issued until they are validated.
--
-- What the SAR authorized is immutable (INV-26 and INV-27 rest on it): a trigger refuses to change the CAI, the document
-- type, the codes, the bounds, the dates, the person who registered the range and the institution, and refuses every
-- DELETE, even to the owner of the schema. A row is born pending, unused (current_number = range_from - 1) and at version
-- zero, so not even an INSERT skips the dual control. The one thing a row accepts afterwards is its life cycle: pending ->
-- active | suspended, active -> suspended | exhausted | expired, and a current_number, a version and an updated_at that
-- never go back. The application role holds UPDATE on the life-cycle columns only, and not even on current_number: the
-- issuance cut grants it.
--
-- Dual control (docs/03-seguridad.md, section 5.3): the person who activates a range is never the one who registered it,
-- and the database says so with a CHECK, not only the application.
--
-- Two rules are guaranteed by the database so that two concurrent requests cannot both win: at most one active range per
-- (institution, establishment, emission point, document type), by a partial unique index, and no two ranges of the same
-- combination overlap in their numbers (an assumption of the slice, pending validation), by an exclusion constraint over
-- an integer range (btree_gist already lives in the schema "extensions").
--
-- The institution comes from the session, never from a request: forced row-level security keeps one institution from
-- reading or writing the rows of another.

CREATE TABLE invoicing_cai_range (
    institution_id      UUID         NOT NULL,
    id                  UUID         NOT NULL,
    cai                 VARCHAR(50)  NOT NULL,
    document_type       VARCHAR(20)  NOT NULL,
    establishment_code  VARCHAR(10)  NOT NULL,
    emission_point_code VARCHAR(10)  NOT NULL,
    range_from          BIGINT       NOT NULL,
    range_to            BIGINT       NOT NULL,
    -- The last correlative assigned; range_from - 1 until the first one (a column cannot default to another column).
    current_number      BIGINT       NOT NULL,
    authorized_on       DATE         NOT NULL,
    issuance_deadline   DATE         NOT NULL,
    status              VARCHAR(20)  NOT NULL DEFAULT 'pending',
    registered_by       UUID         NOT NULL,
    activated_by        UUID,
    activated_at        TIMESTAMPTZ,
    suspended_by        UUID,
    suspended_at        TIMESTAMPTZ,
    suspension_reason   VARCHAR(500),
    version             BIGINT       NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT clock_timestamp(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT invoicing_cai_range_pk PRIMARY KEY (institution_id, id),
    CONSTRAINT invoicing_cai_range_status_chk CHECK (status IN ('pending', 'active', 'exhausted', 'expired', 'suspended')),
    CONSTRAINT invoicing_cai_range_type_chk CHECK (document_type IN ('invoice', 'credit_note', 'debit_note', 'receipt')),
    CONSTRAINT invoicing_cai_range_cai_chk CHECK (cai ~ '^[A-Za-z0-9-]{1,50}$'),
    CONSTRAINT invoicing_cai_range_codes_chk CHECK (
        establishment_code ~ '^[A-Za-z0-9]{1,10}$' AND emission_point_code ~ '^[A-Za-z0-9]{1,10}$'),
    -- The upper bound is the largest integer a browser reads without losing a digit: the contract carries these as JSON numbers.
    CONSTRAINT invoicing_cai_range_bounds_chk CHECK (
        range_from > 0 AND range_to >= range_from AND range_to <= 9007199254740991),
    CONSTRAINT invoicing_cai_range_current_chk CHECK (current_number >= range_from - 1 AND current_number <= range_to),
    CONSTRAINT invoicing_cai_range_dates_chk CHECK (
        issuance_deadline > authorized_on
        AND authorized_on BETWEEN date '2000-01-01' AND date '2100-12-31'
        AND issuance_deadline BETWEEN date '2000-01-01' AND date '2100-12-31'),
    CONSTRAINT invoicing_cai_range_version_chk CHECK (version >= 0),
    -- Dual control: whoever activates is not whoever registered.
    CONSTRAINT invoicing_cai_range_dual_control_chk CHECK (activated_by IS NULL OR activated_by <> registered_by),
    CONSTRAINT invoicing_cai_range_activation_chk CHECK ((activated_by IS NULL) = (activated_at IS NULL)),
    CONSTRAINT invoicing_cai_range_pending_chk CHECK (status <> 'pending' OR activated_by IS NULL),
    CONSTRAINT invoicing_cai_range_active_chk CHECK (status <> 'active' OR activated_by IS NOT NULL),
    -- A suspended range says who, when and why; no other range does. There is no reactivation in this cut.
    CONSTRAINT invoicing_cai_range_suspension_chk CHECK (
        (status = 'suspended') = (suspended_by IS NOT NULL)
        AND (suspended_by IS NULL) = (suspended_at IS NULL)
        AND (suspended_by IS NULL) = (suspension_reason IS NULL)
        AND (suspension_reason IS NULL OR length(btrim(suspension_reason)) > 0)),
    -- No two ranges of the same combination share a number, whatever their status (assumption of the slice).
    CONSTRAINT invoicing_cai_range_overlap_excl EXCLUDE USING gist (
        institution_id WITH =, establishment_code WITH =, emission_point_code WITH =, document_type WITH =,
        int8range(range_from, range_to, '[]') WITH &&)
);

-- At most one active range per combination. The name ends in _uq so the adapter translates a violation of it into the
-- active-range-exists answer.
CREATE UNIQUE INDEX invoicing_cai_range_one_active_uq
    ON invoicing_cai_range (institution_id, establishment_code, emission_point_code, document_type)
    WHERE status = 'active';

-- The dashboard of the ranges.
CREATE INDEX invoicing_cai_range_status_idx ON invoicing_cai_range (institution_id, status);

CREATE FUNCTION invoicing_cai_range_guard() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP IN ('DELETE', 'TRUNCATE') THEN
        RAISE EXCEPTION 'a CAI range is never deleted' USING ERRCODE = 'restrict_violation';
    END IF;
    IF TG_OP = 'INSERT' THEN
        -- Activation is a separate step by another person; an INSERT never lands a range past it.
        IF NEW.status <> 'pending' THEN
            RAISE EXCEPTION 'a CAI range is born pending' USING ERRCODE = 'check_violation';
        END IF;
        IF NEW.current_number <> NEW.range_from - 1 THEN
            RAISE EXCEPTION 'a CAI range is born unused' USING ERRCODE = 'check_violation';
        END IF;
        IF NEW.version <> 0 THEN
            RAISE EXCEPTION 'a CAI range is born at version zero' USING ERRCODE = 'check_violation';
        END IF;
        RETURN NEW;
    END IF;
    IF (NEW.institution_id, NEW.id, NEW.cai, NEW.document_type, NEW.establishment_code, NEW.emission_point_code,
        NEW.range_from, NEW.range_to, NEW.authorized_on, NEW.issuance_deadline, NEW.registered_by, NEW.created_at)
            IS DISTINCT FROM
       (OLD.institution_id, OLD.id, OLD.cai, OLD.document_type, OLD.establishment_code, OLD.emission_point_code,
        OLD.range_from, OLD.range_to, OLD.authorized_on, OLD.issuance_deadline, OLD.registered_by, OLD.created_at) THEN
        RAISE EXCEPTION 'what the SAR authorized for a CAI range never changes' USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.current_number < OLD.current_number THEN
        RAISE EXCEPTION 'the current number of a CAI range never goes back' USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.version < OLD.version OR NEW.updated_at < OLD.updated_at THEN
        RAISE EXCEPTION 'the version and the last change of a CAI range never go back' USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.status <> OLD.status AND NOT (
            (OLD.status = 'pending' AND NEW.status IN ('active', 'suspended'))
            OR (OLD.status = 'active' AND NEW.status IN ('suspended', 'exhausted', 'expired'))) THEN
        RAISE EXCEPTION 'that change of status of a CAI range is not allowed' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION invoicing_cai_range_guard() FROM PUBLIC;

CREATE TRIGGER invoicing_cai_range_guard_trg
    BEFORE INSERT OR UPDATE OR DELETE ON invoicing_cai_range
    FOR EACH ROW EXECUTE FUNCTION invoicing_cai_range_guard();

-- TRUNCATE skips the row triggers, so a statement trigger refuses it as well, also to the schema owner.
CREATE TRIGGER invoicing_cai_range_truncate_trg
    BEFORE TRUNCATE ON invoicing_cai_range
    FOR EACH STATEMENT EXECUTE FUNCTION invoicing_cai_range_guard();

ALTER TABLE invoicing_cai_range ENABLE ROW LEVEL SECURITY;
ALTER TABLE invoicing_cai_range FORCE  ROW LEVEL SECURITY;

CREATE POLICY invoicing_cai_range_institution_isolation ON invoicing_cai_range
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);

REVOKE ALL ON invoicing_cai_range FROM PUBLIC;

-- No DELETE for anybody. The application role registers a range and moves it through its life cycle; it cannot touch what
-- the SAR authorized, and it cannot touch current_number until the issuance cut.
GRANT SELECT, INSERT ON invoicing_cai_range TO confia_admin_app;
GRANT UPDATE (status, activated_by, activated_at, suspended_by, suspended_at, suspension_reason, version, updated_at)
    ON invoicing_cai_range TO confia_admin_app;
GRANT SELECT ON invoicing_cai_range TO confia_readonly;
-- confia_portal_app: no grant, staff data. confia_owner: schema owner, without BYPASSRLS.
