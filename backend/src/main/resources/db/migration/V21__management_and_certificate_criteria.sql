ALTER TABLE users ADD COLUMN deleted_at TIMESTAMP(6) NULL;

ALTER TABLE courses
    ADD COLUMN deleted_at TIMESTAMP(6) NULL,
    ADD COLUMN thumbnail MEDIUMBLOB NULL,
    ADD COLUMN archived_from VARCHAR(16) NULL,
    ADD COLUMN archived_enrollment_open BOOLEAN NULL,
    ADD COLUMN assignment_completion TINYINT UNSIGNED NULL CHECK (assignment_completion <= 100),
    ADD COLUMN quiz_completion TINYINT UNSIGNED NULL CHECK (quiz_completion <= 100),
    ADD COLUMN video_completion TINYINT UNSIGNED NULL CHECK (video_completion <= 100),
    ADD COLUMN live_attendance TINYINT UNSIGNED NULL CHECK (live_attendance <= 100),
    ADD COLUMN criteria_configured BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE assignments ADD COLUMN deleted_at TIMESTAMP(6) NULL;
ALTER TABLE quizzes ADD COLUMN deleted_at TIMESTAMP(6) NULL;

-- Unknown provenance remains distinct from certificates issued under the new workflow.
ALTER TABLE certificates ADD COLUMN issuance_mode VARCHAR(20) NOT NULL DEFAULT 'LEGACY'
    CHECK (issuance_mode IN ('LEGACY', 'ELIGIBILITY', 'ADMIN_OVERRIDE'));
