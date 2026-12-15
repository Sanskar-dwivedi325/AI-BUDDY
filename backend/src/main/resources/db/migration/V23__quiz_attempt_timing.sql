ALTER TABLE quizzes
    MODIFY opens_at TIMESTAMP(6) NULL,
    MODIFY closes_at TIMESTAMP(6) NULL;

ALTER TABLE quiz_attempts
    ADD COLUMN started_at TIMESTAMP(6) NULL,
    ADD COLUMN timed_out BOOLEAN NOT NULL DEFAULT FALSE;

-- Old attempts have no exact start time and may have been clipped by a schedule.
-- Keep their original deadlines and leave the unknown start times unset.
UPDATE quiz_attempts SET timed_out=TRUE WHERE submitted_at >= deadline;
