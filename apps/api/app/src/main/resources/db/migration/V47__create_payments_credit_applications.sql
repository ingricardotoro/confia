-- Forty-seventh migration (F4, payments cut 4; docs/cortes/payments-credit-apply.md). Adds to the payments module the application
-- of the credit balance of a student: the part of a CONFIRMED payment that no allocation covered (the remainder, derived, never
-- stored) is applied by a person to the open charges of the SAME student, oldest first. Nothing is posted in the ledger, because the
-- remainder of a payment is already the negative balance of the student receivable (the PAYMENT entry was for the whole amount): an
-- application only creates rows of payments_payment_allocation, the same insert-only rows a registration creates, and records WHO
-- asked and WHY each of them exists. Nothing is edited and nothing is deleted; reversing the payment that was applied makes its
-- allocations stop counting (V46), so the charges are open again.
--
-- THE DATABASE REFUSES, to every role including the owner:
--   * an UPDATE, a DELETE or a TRUNCATE of an application or of the link of an allocation to its application;
--   * an application written by an account other than the one of the session (the application is its author's);
--   * a second use of an application key (a key is permanent);
--   * a link that names an allocation of another institution, of a payment of another student or in another currency than the
--     application, or an allocation that was not created in this very database transaction (an old allocation of a registration is
--     never claimed afterwards);
--   * an application that, by the end of the database transaction, is not the exact sum of the allocations linked to it, or that
--     has none.
-- The limits of an allocation (INV-17, INV-18: a charge never exceeds its total, a payment never applies more than its amount, only
-- a confirmed payment to a charge of its own student and currency, no voided charge) are those of V35 and V46, whoever writes it.
--
-- Trigger functions are SECURITY INVOKER with a fixed search_path and no PUBLIC execute. The institution comes from the session,
-- never from a request: forced row-level security keeps one institution from reading or writing another.

-- ---------------------------------------------------------------------------------------------------------------------
-- Applications of a credit balance: INSERT-ONLY
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE payments_credit_application (
    institution_id UUID          NOT NULL,
    id             UUID          NOT NULL,
    student_id     UUID          NOT NULL,
    currency       CHAR(3)       NOT NULL,
    -- The total applied: the sum of the allocations linked to this application (the deferred guard below proves it).
    amount         NUMERIC(14,4) NOT NULL,
    applied_by     UUID          NOT NULL,
    applied_at     TIMESTAMPTZ   NOT NULL DEFAULT clock_timestamp(),
    -- The Idempotency-Key of the request, PERMANENT, with the hash of what it asked.
    request_key    VARCHAR(128)  NOT NULL,
    request_hash   CHAR(64)      NOT NULL,
    CONSTRAINT payments_credit_application_pk PRIMARY KEY (institution_id, id),
    CONSTRAINT payments_credit_application_student_fk FOREIGN KEY (institution_id, student_id)
        REFERENCES students_student (institution_id, id),
    CONSTRAINT payments_credit_application_key_uq UNIQUE (institution_id, request_key),
    CONSTRAINT payments_credit_application_currency_chk CHECK (currency IN ('HNL', 'USD')),
    CONSTRAINT payments_credit_application_amount_chk CHECK (amount > 0 AND amount = round(amount, 2)),
    CONSTRAINT payments_credit_application_key_chk CHECK (request_key ~ '^[!-~]{1,128}$'),
    CONSTRAINT payments_credit_application_hash_chk CHECK (request_hash ~ '^[0-9a-f]{64}$')
);

CREATE INDEX payments_credit_application_student_idx
    ON payments_credit_application (institution_id, student_id, applied_at DESC, id);

-- ---------------------------------------------------------------------------------------------------------------------
-- The link of each allocation an application created to that application: INSERT-ONLY. The allocation table is not touched, so
-- the guarantees of V35 and V46 stay exactly as they were.
-- ---------------------------------------------------------------------------------------------------------------------
CREATE TABLE payments_credit_application_line (
    institution_id  UUID NOT NULL,
    application_id  UUID NOT NULL,
    allocation_id   UUID NOT NULL,
    -- The place of the line in the application, from 1, in the order the plan wrote them: the answer to a replay lists them as the first one did.
    position        INTEGER NOT NULL,
    CONSTRAINT payments_credit_application_line_pk PRIMARY KEY (institution_id, allocation_id),
    CONSTRAINT payments_credit_application_line_position_uq UNIQUE (institution_id, application_id, position),
    CONSTRAINT payments_credit_application_line_position_chk CHECK (position >= 1),
    CONSTRAINT payments_credit_application_line_application_fk FOREIGN KEY (institution_id, application_id)
        REFERENCES payments_credit_application (institution_id, id),
    CONSTRAINT payments_credit_application_line_allocation_fk FOREIGN KEY (institution_id, allocation_id)
        REFERENCES payments_payment_allocation (institution_id, id)
);

CREATE INDEX payments_credit_application_line_application_idx
    ON payments_credit_application_line (institution_id, application_id);

-- ---------------------------------------------------------------------------------------------------------------------
-- Guards
-- ---------------------------------------------------------------------------------------------------------------------

-- An application: written by the account of the session.
CREATE FUNCTION payments_credit_application_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    actor uuid := NULLIF(current_setting('app.actor_id', true), '')::uuid;
BEGIN
    IF actor IS NULL OR NEW.applied_by <> actor THEN
        RAISE EXCEPTION 'a credit application is written by its author' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

-- A link: the allocation belongs to a payment of the student of the application, in its currency, and was created by this very
-- database transaction (xmin), so an allocation that a registration made is never claimed by an application afterwards.
CREATE FUNCTION payments_credit_application_line_before_insert() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    applied     payments_credit_application%ROWTYPE;
    allocation  payments_payment_allocation%ROWTYPE;
    owner       payments_payment%ROWTYPE;
BEGIN
    SELECT * INTO applied FROM payments_credit_application
        WHERE institution_id = NEW.institution_id AND id = NEW.application_id;
    SELECT * INTO allocation FROM payments_payment_allocation
        WHERE institution_id = NEW.institution_id AND id = NEW.allocation_id;
    IF applied.id IS NULL OR allocation.id IS NULL THEN
        RAISE EXCEPTION 'a link names an application and an allocation of the institution' USING ERRCODE = 'check_violation';
    END IF;
    SELECT * INTO owner FROM payments_payment
        WHERE institution_id = NEW.institution_id AND id = allocation.payment_id;
    IF owner.student_id <> applied.student_id OR allocation.currency <> applied.currency THEN
        RAISE EXCEPTION 'an application links only allocations of payments of its student, in its currency'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_application_line_owner_chk';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM payments_payment_allocation a
                    WHERE a.institution_id = NEW.institution_id AND a.id = NEW.allocation_id
                      AND a.xmin = pg_current_xact_id()::xid) THEN
        RAISE EXCEPTION 'an application links only allocations created in its own transaction'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_application_line_xact_chk';
    END IF;
    -- The application is also of this transaction: its deferred sum check runs only at the commit of the transaction that inserted
    -- it, so a line added later would never be counted against its amount.
    IF NOT EXISTS (SELECT 1 FROM payments_credit_application c
                    WHERE c.institution_id = NEW.institution_id AND c.id = NEW.application_id
                      AND c.xmin = pg_current_xact_id()::xid) THEN
        RAISE EXCEPTION 'a line is added only in the transaction of its application'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_application_line_app_xact_chk';
    END IF;
    RETURN NEW;
END;
$$;

-- By the end of the transaction an application is exactly the sum of the allocations linked to it, and has at least one.
CREATE FUNCTION payments_credit_application_is_whole() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    linked numeric;
BEGIN
    SELECT COALESCE(sum(a.amount), 0) INTO linked
      FROM payments_credit_application_line l
      JOIN payments_payment_allocation a ON a.institution_id = l.institution_id AND a.id = l.allocation_id
     WHERE l.institution_id = NEW.institution_id AND l.application_id = NEW.id;
    IF linked <> NEW.amount THEN
        RAISE EXCEPTION 'a credit application is the sum of the allocations linked to it'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_application_total_chk';
    END IF;
    RETURN NULL;
END;
$$;

REVOKE ALL ON FUNCTION payments_credit_application_before_insert() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_credit_application_line_before_insert() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_credit_application_is_whole() FROM PUBLIC;

CREATE TRIGGER payments_credit_application_before_insert_trg
    BEFORE INSERT ON payments_credit_application
    FOR EACH ROW EXECUTE FUNCTION payments_credit_application_before_insert();
CREATE TRIGGER payments_credit_application_append_only_trg
    BEFORE UPDATE OR DELETE ON payments_credit_application
    FOR EACH ROW EXECUTE FUNCTION payments_append_only_guard();
CREATE TRIGGER payments_credit_application_truncate_trg
    BEFORE TRUNCATE ON payments_credit_application
    FOR EACH STATEMENT EXECUTE FUNCTION payments_append_only_guard();
CREATE TRIGGER payments_credit_application_line_before_insert_trg
    BEFORE INSERT ON payments_credit_application_line
    FOR EACH ROW EXECUTE FUNCTION payments_credit_application_line_before_insert();
CREATE TRIGGER payments_credit_application_line_append_only_trg
    BEFORE UPDATE OR DELETE ON payments_credit_application_line
    FOR EACH ROW EXECUTE FUNCTION payments_append_only_guard();
CREATE TRIGGER payments_credit_application_line_truncate_trg
    BEFORE TRUNCATE ON payments_credit_application_line
    FOR EACH STATEMENT EXECUTE FUNCTION payments_append_only_guard();
CREATE CONSTRAINT TRIGGER payments_credit_application_is_whole_trg
    AFTER INSERT ON payments_credit_application
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION payments_credit_application_is_whole();

-- ---------------------------------------------------------------------------------------------------------------------
-- Row-level security and privileges
-- ---------------------------------------------------------------------------------------------------------------------
ALTER TABLE payments_credit_application      ENABLE ROW LEVEL SECURITY;
ALTER TABLE payments_credit_application      FORCE  ROW LEVEL SECURITY;
ALTER TABLE payments_credit_application_line ENABLE ROW LEVEL SECURITY;
ALTER TABLE payments_credit_application_line FORCE  ROW LEVEL SECURITY;

CREATE POLICY payments_credit_application_institution_isolation ON payments_credit_application
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);
CREATE POLICY payments_credit_application_line_institution_isolation ON payments_credit_application_line
    USING      (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid)
    WITH CHECK (institution_id = NULLIF(current_setting('app.institution_id', true), '')::uuid);

REVOKE ALL ON payments_credit_application      FROM PUBLIC;
REVOKE ALL ON payments_credit_application_line FROM PUBLIC;

GRANT SELECT, INSERT ON payments_credit_application      TO confia_admin_app;
GRANT SELECT, INSERT ON payments_credit_application_line TO confia_admin_app;
GRANT SELECT ON payments_credit_application      TO confia_readonly;
GRANT SELECT ON payments_credit_application_line TO confia_readonly;
-- confia_portal_app: no grant, staff data. confia_owner: schema owner, without BYPASSRLS, and bound by every trigger above.
