-- Forty-third migration (docs/cortes/enrollments-booklet-number.md). Adds the number of the paper payment booklet that the
-- institution hands to each enrolled student. It lives on the enrollment, one per academic year, so the number of an earlier
-- year stays in the history. It is informational: no rule of money reads it.
--
-- It only ADDS a nullable column with a CHECK: no existing row is updated, and every existing enrollment stays valid with no
-- number. The format is the one the domain enforces (Enrollment.withBookletNumber): stripped, 1 to 30 characters, a letter or
-- a digit first, then letters, digits, spaces, hyphens and slashes. The restricted format keeps free text out of the column.
-- The grants of V20 (SELECT, INSERT, UPDATE to confia_admin_app) and its row-level security already cover the new column.

ALTER TABLE students_enrollment
    ADD COLUMN booklet_number VARCHAR(30),
    ADD CONSTRAINT students_enrollment_booklet_number_chk CHECK (
        booklet_number IS NULL
        OR (booklet_number ~ '^[A-Za-z0-9][A-Za-z0-9 /-]{0,29}$' AND booklet_number = btrim(booklet_number)));

COMMENT ON COLUMN students_enrollment.booklet_number IS
    'Number of the paper payment booklet of this enrollment; informational, NULL when none.';
