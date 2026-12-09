CREATE TABLE certificate_policies (
    course_id BIGINT NOT NULL PRIMARY KEY,
    quiz_pass_percent INT NOT NULL,
    updated_by BIGINT NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    FOREIGN KEY (course_id) REFERENCES courses(id),
    FOREIGN KEY (updated_by) REFERENCES users(id),
    CHECK (quiz_pass_percent BETWEEN 0 AND 100)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE certificates (
    public_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    course_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    issued_by BIGINT NOT NULL,
    course_title VARCHAR(160) NOT NULL,
    storage_key VARCHAR(120) NOT NULL UNIQUE,
    issued_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    revoked_at TIMESTAMP(6) NULL,
    revoked_by BIGINT NULL,
    UNIQUE KEY uq_certificate_course_student (course_id,student_id),
    KEY ix_certificate_student (student_id,issued_at),
    FOREIGN KEY (course_id) REFERENCES courses(id),
    FOREIGN KEY (student_id) REFERENCES users(id),
    FOREIGN KEY (issued_by) REFERENCES users(id),
    FOREIGN KEY (revoked_by) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
