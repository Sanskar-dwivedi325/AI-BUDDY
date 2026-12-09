CREATE TABLE discussion_threads (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    course_id BIGINT NOT NULL,
    author_id BIGINT NOT NULL,
    title VARCHAR(160) NOT NULL,
    body TEXT NOT NULL,
    hidden_at TIMESTAMP(6) NULL,
    hidden_by BIGINT NULL,
    moderation_note VARCHAR(1000) NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    KEY ix_discussion_course (course_id,id),
    FOREIGN KEY (course_id) REFERENCES courses(id),
    FOREIGN KEY (author_id) REFERENCES users(id),
    FOREIGN KEY (hidden_by) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE discussion_replies (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    thread_id BIGINT NOT NULL,
    author_id BIGINT NOT NULL,
    body TEXT NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    KEY ix_reply_thread (thread_id,id),
    FOREIGN KEY (thread_id) REFERENCES discussion_threads(id),
    FOREIGN KEY (author_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE discussion_reports (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    thread_id BIGINT NOT NULL,
    reporter_id BIGINT NOT NULL,
    reason VARCHAR(1000) NOT NULL,
    decision VARCHAR(12) NULL,
    moderator_id BIGINT NULL,
    moderator_note VARCHAR(1000) NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    resolved_at TIMESTAMP(6) NULL,
    UNIQUE KEY uq_discussion_report (thread_id,reporter_id),
    FOREIGN KEY (thread_id) REFERENCES discussion_threads(id),
    FOREIGN KEY (reporter_id) REFERENCES users(id),
    FOREIGN KEY (moderator_id) REFERENCES users(id),
    CHECK (decision IN ('KEEP','HIDE'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE course_messages (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    course_id BIGINT NOT NULL,
    sender_id BIGINT NOT NULL,
    recipient_id BIGINT NOT NULL,
    body TEXT NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    KEY ix_message_sender (course_id,sender_id,id),
    KEY ix_message_recipient (course_id,recipient_id,id),
    FOREIGN KEY (course_id) REFERENCES courses(id),
    FOREIGN KEY (sender_id) REFERENCES users(id),
    FOREIGN KEY (recipient_id) REFERENCES users(id),
    CHECK (sender_id<>recipient_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE user_notifications (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    course_id BIGINT NULL,
    kind VARCHAR(32) NOT NULL,
    label VARCHAR(180) NOT NULL,
    target VARCHAR(220) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    read_at TIMESTAMP(6) NULL,
    email_sent_at TIMESTAMP(6) NULL,
    KEY ix_notification_user (user_id,id),
    KEY ix_notification_unread (user_id,read_at),
    FOREIGN KEY (user_id) REFERENCES users(id),
    FOREIGN KEY (course_id) REFERENCES courses(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE assistant_turns (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    student_id BIGINT NOT NULL,
    course_id BIGINT NULL,
    mode VARCHAR(12) NOT NULL,
    question TEXT NOT NULL,
    answer TEXT NOT NULL,
    citations JSON NOT NULL,
    provider VARCHAR(16) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    escalated_at TIMESTAMP(6) NULL,
    escalated_teacher_count INT NULL,
    KEY ix_assistant_student (student_id,id),
    FOREIGN KEY (student_id) REFERENCES users(id),
    FOREIGN KEY (course_id) REFERENCES courses(id),
    CHECK (mode IN ('COURSE','HELP'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE community_rate_limits (
    user_id BIGINT NOT NULL,
    bucket_start BIGINT NOT NULL,
    kind VARCHAR(16) NOT NULL,
    attempts INT NOT NULL,
    PRIMARY KEY (user_id,kind,bucket_start),
    KEY ix_community_rate_expiry (bucket_start),
    FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

ALTER TABLE lessons ADD FULLTEXT INDEX ft_lesson_study (title,description);
