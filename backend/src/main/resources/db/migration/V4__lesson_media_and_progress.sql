CREATE TABLE lessons (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    course_id BIGINT NOT NULL,
    title VARCHAR(160) NOT NULL,
    description TEXT NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    media_id BIGINT NULL,
    published_at TIMESTAMP(6) NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    KEY ix_lessons_course (course_id, id),
    FOREIGN KEY (course_id) REFERENCES courses(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE media_uploads (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    lesson_id BIGINT NOT NULL,
    uploader_id BIGINT NOT NULL,
    source_key VARCHAR(120) NOT NULL UNIQUE,
    playback_key VARCHAR(120) NULL UNIQUE,
    content_type VARCHAR(64) NOT NULL,
    byte_count BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL,
    expires_at TIMESTAMP(6) NOT NULL,
    started_at TIMESTAMP(6) NULL,
    finished_at TIMESTAMP(6) NULL,
    failure_code VARCHAR(64) NULL,
    KEY ix_media_queue (status, id),
    FOREIGN KEY (lesson_id) REFERENCES lessons(id),
    FOREIGN KEY (uploader_id) REFERENCES users(id),
    CHECK (status IN ('UPLOADING','QUEUED','PROCESSING','READY','FAILED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

ALTER TABLE lessons ADD CONSTRAINT fk_lesson_media FOREIGN KEY (media_id) REFERENCES media_uploads(id);

CREATE TABLE lesson_progress (
    lesson_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    position_seconds INT UNSIGNED NOT NULL DEFAULT 0,
    completed_at TIMESTAMP(6) NULL,
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (lesson_id,student_id),
    KEY ix_lesson_progress_student (student_id,lesson_id),
    FOREIGN KEY (lesson_id) REFERENCES lessons(id),
    FOREIGN KEY (student_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
