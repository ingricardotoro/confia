-- Fifty-seventh migration (F6, deliverables 1 and 3, first cut; docs/cortes/collections-dunning-rules.md). Creates the
-- late-fee rules of an institution (docs/02-modelo-de-dominio.md calls them DunningRule) and the scholarships each one
-- exempts. This cut configures the rule and simulates its calculation; nothing is applied to the ledger.
--
-- The terms of a rule never change after it is registered (INV-49 and INV-50 rest on it): a trigger refuses to change the
-- grace days, the type and the amounts of the fee, the cap, the currency, the start, the registrant and the institution,
-- and refuses every DELETE, even to the owner of the schema. A row is born pending, at version zero and with no end, so not
-- even an INSERT skips the dual control. The one thing a row accepts afterwards is its life cycle: pending -> active |
-- discarded, active -> closed, with a version and an updated_at that never go back. The application role holds UPDATE on
-- the life-cycle columns only. The exempt scholarships of a rule are insert-only.
--
-- Dual control (docs/03-seguridad.md, section 5.3): the person who activates a rule is never the one who registered it,
-- and the database says so with a CHECK, not only the application.
--
-- At most one rule is active per institution (S5), by a partial unique index, so two concurrent activations cannot both
-- win. A rule carries one currency: the fixed fee and the cap are whole cents of it, so a fee rounded to cents never exceeds
-- the cap. The percentage has up to four decimals. Every amount is NUMERIC(14,4) with the currency next to it.
--
-- The institution comes from the session, never from a request: forced row-level security keeps one institution from
-- reading or writing the rows of another.

CREATE TABLE collections_dunning_rule (
    institution_id   UUID          NOT NULL,
    id               UUID          NOT NULL,
    -- Calendar days after the due date in which no fee is charged; the fee starts the day after.
    grace_days       INTEGER       NOT NULL,
    fee_type         VARCHAR(10)   NOT NULL,
    -- The fee of one charge, for the fixed type. Null for a percentage.
    fixed_fee_amount NUMERIC(14,4),
    -- Percentage points of what is pending on the charge, for the percentage type. Null for a fixed fee.
    percentage       NUMERIC(7,4),
    -- The most one charge pays in late fee.
    cap_amount       NUMERIC(14,4) NOT NULL,
    currency         CHAR(3)       NOT NULL,
    valid_from       DATE          NOT NULL,
    -- Only a closed rule has an end: the day before the rule that replaced it starts.
    valid_to         DATE,
    status           VARCHAR(10)   NOT NULL DEFAULT 'pending',
    registered_by    UUID          NOT NULL,
    activated_by     UUID,
    activated_at     TIMESTAMPTZ,
    closed_at        TIMESTAMPTZ,
    discarded_by     UUID,
    discarded_at     TIMESTAMPTZ,
    version          BIGINT        NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT clock_timestamp(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT collections_dunning_rule_pk PRIMARY KEY (institution_id, id),
    CONSTRAINT collections_dunning_rule_status_chk CHECK (status IN ('pending', 'active', 'closed', 'discarded')),
    CONSTRAINT collections_dunning_rule_grace_chk CHECK (grace_days BETWEEN 0 AND 365),
    CONSTRAINT collections_dunning_rule_currency_chk CHECK (currency IN ('HNL', 'USD')),
    CONSTRAINT collections_dunning_rule_fee_chk CHECK (
        (fee_type = 'fixed' AND fixed_fee_amount IS NOT NULL AND fixed_fee_amount > 0
            AND fixed_fee_amount = round(fixed_fee_amount, 2) AND percentage IS NULL)
        OR (fee_type = 'percentage' AND percentage IS NOT NULL AND percentage > 0 AND percentage <= 100
            AND fixed_fee_amount IS NULL)),
    CONSTRAINT collections_dunning_rule_cap_chk CHECK (cap_amount > 0 AND cap_amount = round(cap_amount, 2)),
    CONSTRAINT collections_dunning_rule_dates_chk CHECK (
        valid_from BETWEEN date '2000-01-01' AND date '2100-12-31'
        AND (valid_to IS NULL OR (valid_to BETWEEN date '2000-01-01' AND date '2100-12-31' AND valid_to >= valid_from))),
    CONSTRAINT collections_dunning_rule_version_chk CHECK (version >= 0),
    -- Dual control: whoever activates is not whoever registered.
    CONSTRAINT collections_dunning_rule_dual_control_chk CHECK (activated_by IS NULL OR activated_by <> registered_by),
    CONSTRAINT collections_dunning_rule_activation_chk CHECK ((activated_by IS NULL) = (activated_at IS NULL)),
    CONSTRAINT collections_dunning_rule_discard_chk CHECK ((discarded_by IS NULL) = (discarded_at IS NULL)),
    -- What each status says about who did what, and when it ended.
    CONSTRAINT collections_dunning_rule_life_chk CHECK (
        (status = 'pending' AND activated_by IS NULL AND discarded_by IS NULL AND closed_at IS NULL AND valid_to IS NULL)
        OR (status = 'active' AND activated_by IS NOT NULL AND discarded_by IS NULL AND closed_at IS NULL AND valid_to IS NULL)
        OR (status = 'closed' AND activated_by IS NOT NULL AND discarded_by IS NULL AND closed_at IS NOT NULL
            AND valid_to IS NOT NULL)
        OR (status = 'discarded' AND activated_by IS NULL AND discarded_by IS NOT NULL AND closed_at IS NULL
            AND valid_to IS NULL))
);

-- At most one rule in force per institution. The name ends in _uq so the adapter translates a violation of it into the
-- active-rule-exists answer.
CREATE UNIQUE INDEX collections_dunning_rule_one_active_uq
    ON collections_dunning_rule (institution_id)
    WHERE status = 'active';

CREATE INDEX collections_dunning_rule_start_idx ON collections_dunning_rule (institution_id, valid_from DESC, id);
CREATE INDEX collections_dunning_rule_status_idx ON collections_dunning_rule (institution_id, status);

-- The scholarships whose holders pay no late fee under a rule. Insert-only, written with the rule.
CREATE TABLE collections_dunning_rule_exemption (
    institution_id UUID NOT NULL,
    rule_id        UUID NOT NULL,
    scholarship_id UUID NOT NULL,
    CONSTRAINT collections_dunning_rule_exemption_pk PRIMARY KEY (institution_id, rule_id, scholarship_id),
    CONSTRAINT collections_dunning_rule_exemption_rule_fk FOREIGN KEY (institution_id, rule_id)
        REFERENCES collections_dunning_rule (institution_id, id),
    CONSTRAINT collections_dunning_rule_exemption_scholarship_fk FOREIGN KEY (institution_id, scholarship_id)
        REFERENCES scholarships_scholarship (institution_id, id)
);

-- The scholarship side of the foreign key.
CREATE INDEX collections_dunning_rule_exemption_scholarship_idx
    ON collections_dunning_rule_exemption (institution_id, scholarship_id);

CREATE FUNCTION collections_dunning_rule_guard() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP IN ('DELETE', 'TRUNCATE') THEN
        RAISE EXCEPTION 'a late-fee rule is never deleted' USING ERRCODE = 'restrict_violation';
    END IF;
    IF TG_OP = 'INSERT' THEN
        -- Activation is a separate step by another person; an INSERT never lands a rule past it.
        IF NEW.status <> 'pending' THEN
            RAISE EXCEPTION 'a late-fee rule is born pending' USING ERRCODE = 'check_violation';
        END IF;
        IF NEW.version <> 0 THEN
            RAISE EXCEPTION 'a late-fee rule is born at version zero' USING ERRCODE = 'check_violation';
        END IF;
        RETURN NEW;
    END IF;
    IF (NEW.institution_id, NEW.id, NEW.grace_days, NEW.fee_type, NEW.fixed_fee_amount, NEW.percentage, NEW.cap_amount,
        NEW.currency, NEW.valid_from, NEW.registered_by, NEW.created_at)
            IS DISTINCT FROM
       (OLD.institution_id, OLD.id, OLD.grace_days, OLD.fee_type, OLD.fixed_fee_amount, OLD.percentage, OLD.cap_amount,
        OLD.currency, OLD.valid_from, OLD.registered_by, OLD.created_at) THEN
        RAISE EXCEPTION 'the terms of a late-fee rule never change' USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.version < OLD.version OR NEW.updated_at < OLD.updated_at THEN
        RAISE EXCEPTION 'the version and the last change of a late-fee rule never go back' USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.status = OLD.status THEN
        -- A rule that does not change status changes nothing of its life cycle either.
        IF (NEW.activated_by, NEW.activated_at, NEW.closed_at, NEW.valid_to, NEW.discarded_by, NEW.discarded_at)
                IS DISTINCT FROM
           (OLD.activated_by, OLD.activated_at, OLD.closed_at, OLD.valid_to, OLD.discarded_by, OLD.discarded_at) THEN
            RAISE EXCEPTION 'the life cycle of a late-fee rule moves only with its status' USING ERRCODE = 'restrict_violation';
        END IF;
    ELSIF NOT (
            (OLD.status = 'pending' AND NEW.status IN ('active', 'discarded'))
            OR (OLD.status = 'active' AND NEW.status = 'closed')) THEN
        RAISE EXCEPTION 'that change of status of a late-fee rule is not allowed' USING ERRCODE = 'restrict_violation';
    END IF;
    -- A rule that has already been decided keeps who decided and when.
    IF OLD.activated_by IS NOT NULL AND (NEW.activated_by, NEW.activated_at) IS DISTINCT FROM (OLD.activated_by, OLD.activated_at) THEN
        RAISE EXCEPTION 'who activated a late-fee rule never changes' USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION collections_dunning_rule_guard() FROM PUBLIC;

CREATE TRIGGER collections_dunning_rule_guard_trg
    BEFORE INSERT OR UPDATE OR DELETE ON collections_dunning_rule
    FOR EACH ROW EXECUTE FUNCTION collections_dunning_rule_guard();

-- TRUNCATE skips the row triggers, so a statement trigger refuses it as well, also to the schema owner.
CREATE TRIGGER collections_dunning_rule_truncate_trg
    BEFORE TRUNCATE ON collections_dunning_rule
    FOR EACH STATEMENT EXECUTE FUNCTION collections_dunning_rule_guard();

CREATE FUNCTION collections_dunning_rule_exemption_guard() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'the exempt scholarships of a late-fee rule are insert-only' USING ERRCODE = 'restrict_violation';
END;
$$;

REVOKE ALL ON FUNCTION collections_dunning_rule_exemption_guard() FROM PUBLIC;

CREATE TRIGGER collections_dunning_rule_exemption_no_change_trg
    BEFORE UPDATE OR DELETE ON collections_dunning_rule_exemption
    FOR EACH ROW EXECUTE FUNCTION collections_dunning_rule_exemption_guard();

CREATE TRIGGER collections_dunning_rule_exemption_truncate_trg
    BEFORE TRUNCATE ON collections_dunning_rule_exemption
    FOR EACH STATEMENT EXECUTE FUNCTION collections_dunning_rule_exemption_guard();

ALTER TABLE collections_dunning_rule ENABLE ROW LEVEL SECURITY;
ALTER TABLE collections_dunning_rule FORCE  ROW LEVEL SECURITY;

CREATE POLICY collections_dunning_rule_institution_isolation ON collections_dunning_rule
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);

ALTER TABLE collections_dunning_rule_exemption ENABLE ROW LEVEL SECURITY;
ALTER TABLE collections_dunning_rule_exemption FORCE  ROW LEVEL SECURITY;

CREATE POLICY collections_dunning_rule_exemption_institution_isolation ON collections_dunning_rule_exemption
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);

REVOKE ALL ON collections_dunning_rule FROM PUBLIC;
REVOKE ALL ON collections_dunning_rule_exemption FROM PUBLIC;

-- No DELETE for anybody. The application role registers a rule and moves it through its life cycle; it cannot touch its terms.
GRANT SELECT, INSERT ON collections_dunning_rule TO confia_admin_app;
GRANT UPDATE (status, activated_by, activated_at, closed_at, valid_to, discarded_by, discarded_at, version, updated_at)
    ON collections_dunning_rule TO confia_admin_app;
GRANT SELECT, INSERT ON collections_dunning_rule_exemption TO confia_admin_app;
GRANT SELECT ON collections_dunning_rule TO confia_readonly;
GRANT SELECT ON collections_dunning_rule_exemption TO confia_readonly;
-- confia_portal_app: no grant, staff data. confia_owner: schema owner, without BYPASSRLS.
