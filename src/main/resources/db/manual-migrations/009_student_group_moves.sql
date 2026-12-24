-- Groups a student was in before the current one, so a move no longer turns the new group's
-- earlier class days into unmarked absences.
--
-- Run once against the stipend database BEFORE deploying the attendance version that sends moves:
--   psql "$DATABASE_URL" -v ON_ERROR_STOP=1 -f 009_student_group_moves.sql
-- Safe to re-run. The rows arrive with the student events (POST /api/v1/admin/stipend-sync/students
-- on the attendance service re-sends them all).
BEGIN;

CREATE TABLE IF NOT EXISTS stipend_student_group_moves (
    student_id UUID NOT NULL REFERENCES stipend_students (student_id),
    from_group_id UUID NOT NULL,
    moved_on DATE NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_stipend_student_group_moves_student ON stipend_student_group_moves (student_id);

COMMIT;
