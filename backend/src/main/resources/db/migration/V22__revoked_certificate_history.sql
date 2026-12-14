-- Keep the existing unique current row so the preceding application can still read V22.
CREATE TABLE revoked_certificate_history (
    public_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    course_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    issued_by BIGINT NOT NULL,
    course_title VARCHAR(160) NOT NULL,
    storage_key VARCHAR(120) NOT NULL UNIQUE,
    issued_at TIMESTAMP(6) NOT NULL,
    issuance_mode VARCHAR(20) NOT NULL,
    revoked_at TIMESTAMP(6) NOT NULL,
    revoked_by BIGINT NULL,
    replaces_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    KEY ix_revoked_certificate_course_student (course_id,student_id,issued_at),
    FOREIGN KEY (course_id) REFERENCES courses(id),
    FOREIGN KEY (student_id) REFERENCES users(id),
    FOREIGN KEY (issued_by) REFERENCES users(id),
    FOREIGN KEY (revoked_by) REFERENCES users(id),
    FOREIGN KEY (replaces_id) REFERENCES revoked_certificate_history(public_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

ALTER TABLE certificates
    ADD COLUMN replaces_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD CONSTRAINT fk_certificate_replaces FOREIGN KEY (replaces_id) REFERENCES revoked_certificate_history(public_id);
