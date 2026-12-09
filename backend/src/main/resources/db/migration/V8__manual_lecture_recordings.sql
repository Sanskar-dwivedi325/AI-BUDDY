ALTER TABLE lessons ADD kind VARCHAR(12) NOT NULL DEFAULT 'LESSON';
ALTER TABLE lessons ADD CONSTRAINT chk_lesson_kind CHECK (kind IN ('LESSON','RECORDING'));

CREATE TABLE live_recordings (
    lecture_id BIGINT NOT NULL,
    lesson_id BIGINT NOT NULL UNIQUE,
    PRIMARY KEY (lecture_id,lesson_id),
    FOREIGN KEY (lecture_id) REFERENCES live_lectures(id),
    FOREIGN KEY (lesson_id) REFERENCES lessons(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
