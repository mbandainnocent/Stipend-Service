-- Students deleted in the attendance service arrive as status DELETED.
--
-- Run once against the stipend database BEFORE deploying the attendance service version
-- that sends deletions (an older stipend service cannot read status DELETED):
--   psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -f 008_deleted_student_status.sql
-- Safe to re-run.
BEGIN;

-- A database whose stipend_students table was created by Hibernate may carry a check
-- constraint listing only ACTIVE and DROPPED_OUT; replace it with one that allows DELETED.
ALTER TABLE stipend_students DROP CONSTRAINT IF EXISTS stipend_students_status_check;
ALTER TABLE stipend_students
    ADD CONSTRAINT stipend_students_status_check CHECK (status IN ('ACTIVE', 'DROPPED_OUT', 'DELETED'));

COMMIT;
