CREATE TABLE IF NOT EXISTS attendance_imports (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    lecture_id BIGINT NOT NULL,
    teacher_id BIGINT NOT NULL,
    state VARCHAR(16) NOT NULL DEFAULT 'REVIEW',
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    published_at TIMESTAMP(6) NULL,
    FOREIGN KEY (lecture_id) REFERENCES live_lectures(id),
    FOREIGN KEY (teacher_id) REFERENCES users(id),
    CHECK (state IN ('REVIEW','PUBLISHED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS attendance_records (
    lecture_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    status VARCHAR(12) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (lecture_id, student_id),
    FOREIGN KEY (lecture_id) REFERENCES live_lectures(id),
    FOREIGN KEY (student_id) REFERENCES users(id),
    CHECK (status IN ('PRESENT','ABSENT','UNMARKED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE attendance_import_rows (
    import_id BIGINT NOT NULL,
    sheet_row INT NOT NULL,
    identifier VARCHAR(254) NOT NULL,
    student_id BIGINT NULL,
    proposed VARCHAR(12) NULL,
    previous_status VARCHAR(12) NULL,
    expected_version BIGINT NOT NULL DEFAULT -1,
    resolution VARCHAR(16) NOT NULL,
    issue VARCHAR(100) NULL,
    PRIMARY KEY (import_id,sheet_row),
    FOREIGN KEY (import_id) REFERENCES attendance_imports(id),
    FOREIGN KEY (student_id) REFERENCES users(id),
    CHECK (resolution IN ('MATCHED','UNRESOLVED','EXCLUDED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
