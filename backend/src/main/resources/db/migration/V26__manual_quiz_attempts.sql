ALTER TABLE assignments
    MODIFY due_at TIMESTAMP(6) NULL,
    ADD COLUMN duration_minutes INT NULL;

ALTER TABLE assignment_submissions ADD COLUMN timed_out BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE manual_quiz_attempts (
    assignment_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    number INT NOT NULL,
    started_at TIMESTAMP(6) NOT NULL,
    deadline TIMESTAMP(6) NOT NULL,
    submitted_at TIMESTAMP(6) NULL,
    timed_out BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (assignment_id,student_id,number),
    KEY ix_manual_quiz_expiry (submitted_at,deadline),
    FOREIGN KEY (assignment_id) REFERENCES assignments(id),
    FOREIGN KEY (student_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
