-- Fiftieth migration (F4, payments; follow-up of docs/cortes/payments-credit-transfer.md). Closes a gap shared by V47, V48 and V49:
-- the check that an application of credit, an approved transfer of credit or an approved refund of credit is EXACTLY the sum of its
-- lines is a deferred constraint trigger that fires once, on the insert of the application or of the approval. Code with direct
-- access to the database could run that check early (SET CONSTRAINTS ... IMMEDIATE) and then add another line, which nothing checked
-- again: the commit kept an approval of 100 with 150 linked, while the ledger said 100. The application never does this.
--
-- THE DATABASE NOW ALSO CHECKS THE SUM for every line inserted, by a deferred constraint trigger on each line table that runs the same
-- comparison against the parent of the line. A line added after an early check queues a check of its own, which runs at the latest at
-- the commit, so the sum is proven after the last line whatever the order of the statements. The messages and the constraint names
-- are the ones of V47, V48 and V49: whoever reads a refusal sees the same rule. Nothing stored changes; the lines already committed
-- were proven whole by the original checks.

-- An application of credit is the sum of the allocations linked to it (V47), checked again for each line.
CREATE FUNCTION payments_credit_application_line_keeps_whole() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    linked numeric;
    wanted numeric;
BEGIN
    SELECT COALESCE(sum(a.amount), 0) INTO linked
      FROM payments_credit_application_line l
      JOIN payments_payment_allocation a ON a.institution_id = l.institution_id AND a.id = l.allocation_id
     WHERE l.institution_id = NEW.institution_id AND l.application_id = NEW.application_id;
    SELECT amount INTO wanted FROM payments_credit_application
        WHERE institution_id = NEW.institution_id AND id = NEW.application_id;
    IF linked IS DISTINCT FROM wanted THEN
        RAISE EXCEPTION 'a credit application is the sum of the allocations linked to it'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_application_total_chk';
    END IF;
    RETURN NULL;
END;
$$;

-- An approved transfer of credit is the sum of the allocations linked to it, which is the amount of its request (V48), checked again
-- for each line.
CREATE FUNCTION payments_credit_transfer_line_keeps_whole() RETURNS trigger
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
     WHERE l.institution_id = NEW.institution_id AND l.decision_id = NEW.decision_id;
    SELECT r.amount INTO wanted
      FROM payments_credit_transfer_decision d
      JOIN payments_credit_transfer_request r ON r.institution_id = d.institution_id AND r.id = d.request_id
     WHERE d.institution_id = NEW.institution_id AND d.id = NEW.decision_id;
    IF linked IS DISTINCT FROM wanted THEN
        RAISE EXCEPTION 'a credit transfer is the sum of the allocations linked to it'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_transfer_total_chk';
    END IF;
    RETURN NULL;
END;
$$;

-- An approved refund of credit is the sum of the lines that reserve it, which is the amount of its request (V49), checked again for
-- each line.
CREATE FUNCTION payments_credit_refund_line_keeps_whole() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    held   numeric;
    wanted numeric;
BEGIN
    SELECT COALESCE(sum(amount), 0) INTO held FROM payments_credit_refund_line
        WHERE institution_id = NEW.institution_id AND decision_id = NEW.decision_id;
    SELECT r.amount INTO wanted
      FROM payments_credit_refund_decision d
      JOIN payments_credit_refund_request r ON r.institution_id = d.institution_id AND r.id = d.request_id
     WHERE d.institution_id = NEW.institution_id AND d.id = NEW.decision_id;
    IF held IS DISTINCT FROM wanted THEN
        RAISE EXCEPTION 'an approved refund is the sum of the lines that reserve it'
            USING ERRCODE = 'check_violation', CONSTRAINT = 'payments_credit_refund_total_chk';
    END IF;
    RETURN NULL;
END;
$$;

REVOKE ALL ON FUNCTION payments_credit_application_line_keeps_whole() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_credit_transfer_line_keeps_whole() FROM PUBLIC;
REVOKE ALL ON FUNCTION payments_credit_refund_line_keeps_whole() FROM PUBLIC;

CREATE CONSTRAINT TRIGGER payments_credit_application_line_keeps_whole_trg
    AFTER INSERT ON payments_credit_application_line
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION payments_credit_application_line_keeps_whole();
CREATE CONSTRAINT TRIGGER payments_credit_transfer_line_keeps_whole_trg
    AFTER INSERT ON payments_credit_transfer_line
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION payments_credit_transfer_line_keeps_whole();
CREATE CONSTRAINT TRIGGER payments_credit_refund_line_keeps_whole_trg
    AFTER INSERT ON payments_credit_refund_line
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION payments_credit_refund_line_keeps_whole();
