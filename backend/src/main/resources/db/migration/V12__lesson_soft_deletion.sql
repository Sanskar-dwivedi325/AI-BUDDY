ALTER TABLE lessons
    ADD COLUMN deleted_at TIMESTAMP(6) NULL,
    ADD COLUMN deleted_by BIGINT NULL,
    ADD CONSTRAINT fk_lesson_deleted_by FOREIGN KEY (deleted_by) REFERENCES users(id);
