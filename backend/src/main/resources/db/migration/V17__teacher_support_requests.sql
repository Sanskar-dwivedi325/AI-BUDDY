CREATE TABLE teacher_support_requests (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    teacher_id BIGINT NOT NULL,
    subject VARCHAR(160) NOT NULL,
    body TEXT NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    reply TEXT NULL,
    replied_by BIGINT NULL,
    replied_at TIMESTAMP(6) NULL,
    KEY ix_support_teacher (teacher_id, id),
    FOREIGN KEY (teacher_id) REFERENCES users(id),
    FOREIGN KEY (replied_by) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
