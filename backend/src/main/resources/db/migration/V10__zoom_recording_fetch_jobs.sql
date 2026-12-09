CREATE TABLE zoom_recording_jobs (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    lecture_id BIGINT NOT NULL,
    meeting_instance VARCHAR(200) COLLATE utf8mb4_bin NOT NULL,
    state VARCHAR(16) NOT NULL DEFAULT 'QUEUED',
    attempts INT NOT NULL DEFAULT 0,
    next_attempt TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    started_at TIMESTAMP(6) NULL,
    lesson_id BIGINT NULL,
    UNIQUE KEY uq_zoom_recording_instance(lecture_id,meeting_instance),
    KEY ix_zoom_recording_jobs(state,next_attempt,id),
    FOREIGN KEY (lecture_id) REFERENCES live_lectures(id),
    FOREIGN KEY (lesson_id) REFERENCES lessons(id),
    CHECK (state IN ('QUEUED','FETCHING','IMPORTED','FAILED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
