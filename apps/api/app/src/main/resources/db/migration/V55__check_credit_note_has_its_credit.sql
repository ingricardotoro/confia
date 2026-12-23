-- Fifty-fifth migration (F5, deliverable 6; docs/cortes/invoicing-credit-notes.md). The document side of V54: V54 makes a CREDIT_NOTE
-- transaction of the ledger refuse to commit without the credit row that claims it, and a credit row refuse to exist without its note
-- and its transaction. What no trigger yet proved is the other direction: that a credit note never commits WITHOUT them. A note written
-- by a bug of the application (or by hand) with no ledger transaction would be a fiscal document that corrects an invoice and moves no
-- money, and nothing would say so.
--
-- PROVISIONAL (risk R02): the credit note and its fiscal values are provisional, see V53; this migration adds no fiscal value.
--
-- THE CHECK. A deferred constraint trigger on the document, proven at COMMIT (after the use case wrote the note, then its ledger
-- transaction, then the credit row, in this order), for every credit note:
--   * a credit row of source credit note names it (payments_payment, one per note: V54);
--   * the ledger transaction of that row is a CREDIT_NOTE transaction of the module invoicing that names the note as its source (V54
--     proved its entries and amounts when the row was written; here the link is proven from the note);
--   * the credit is the student's of the payment the invoice was issued for (docs/cortes/invoicing-credit-notes.md, A5). A note credits
--     ONE student. The payment is read when it is in the institution: an invoice always names a confirmed payment because the
--     application issues invoices from payments only, but the document keeps no foreign key to the table of another module, so a
--     payment that is not there is not a reason to refuse here.
-- The two directions together mean: no CREDIT_NOTE transaction without its credit and its note (V54, claimed at commit), and no note
-- without its transaction and its credit (this migration).
--
-- Trigger functions are SECURITY INVOKER with a fixed search_path and no PUBLIC execute. The institution comes from the session,
-- never from a request: forced row-level security keeps one institution from reading the rows of another.

CREATE FUNCTION invoicing_credit_note_has_its_credit() RETURNS trigger
    LANGUAGE plpgsql
    SECURITY INVOKER
    SET search_path = pg_catalog, public
AS $$
DECLARE
    credit          payments_payment%ROWTYPE;
    payment_student uuid;
BEGIN
    SELECT * INTO credit FROM payments_payment p
        WHERE p.institution_id = NEW.institution_id AND p.source_kind = 'credit_note' AND p.credit_note_id = NEW.id;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'a credit note leaves its credit: no credit row names it' USING ERRCODE = 'check_violation';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM ledger_transaction t
                    WHERE t.institution_id = NEW.institution_id AND t.id = credit.ledger_transaction_id
                      AND t.kind = 'CREDIT_NOTE' AND t.source_module = 'invoicing' AND t.source_ref_id = NEW.id) THEN
        RAISE EXCEPTION 'a credit note leaves its credit: its CREDIT_NOTE ledger transaction does not name it'
            USING ERRCODE = 'check_violation';
    END IF;
    SELECT p.student_id INTO payment_student FROM payments_payment p
        WHERE p.institution_id = NEW.institution_id AND p.id = NEW.payment_id;
    IF FOUND AND payment_student <> credit.student_id THEN
        RAISE EXCEPTION 'the credit of a credit note is of the student of the payment of its invoice'
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$;

REVOKE ALL ON FUNCTION invoicing_credit_note_has_its_credit() FROM PUBLIC;

CREATE CONSTRAINT TRIGGER invoicing_credit_note_has_its_credit_trg
    AFTER INSERT ON invoicing_fiscal_document
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW WHEN (NEW.document_type = 'credit_note')
    EXECUTE FUNCTION invoicing_credit_note_has_its_credit();
