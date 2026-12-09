ALTER TABLE media_uploads ADD thumbnail_key VARCHAR(120) NULL UNIQUE;

CREATE TABLE attendance_corrections (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    lecture_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    old_status VARCHAR(12) NOT NULL,
    requested_status VARCHAR(12) NOT NULL,
    base_version BIGINT NOT NULL,
    reason VARCHAR(1000) NOT NULL,
    state VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    reviewer_id BIGINT NULL,
    reviewer_note VARCHAR(1000) NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    resolved_at TIMESTAMP(6) NULL,
    KEY ix_correction_lecture_state (lecture_id,state,id),
    FOREIGN KEY (lecture_id) REFERENCES live_lectures(id),
    FOREIGN KEY (student_id) REFERENCES users(id),
    FOREIGN KEY (reviewer_id) REFERENCES users(id),
    CHECK (state IN ('PENDING','APPROVED','REJECTED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
