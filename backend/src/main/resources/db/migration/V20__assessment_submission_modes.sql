ALTER TABLE assignments
    ADD assessment_kind VARCHAR(12) NOT NULL DEFAULT 'ASSIGNMENT',
    ADD form_url VARCHAR(2048) NULL,
    ADD attachment_key VARCHAR(120) NULL,
    ADD CONSTRAINT ck_assignment_kind CHECK (assessment_kind IN ('ASSIGNMENT','QUIZ'));

ALTER TABLE assignment_submissions MODIFY object_key VARCHAR(120) NULL;

ALTER TABLE quizzes ADD max_points INT NULL;
