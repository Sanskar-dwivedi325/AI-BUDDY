CREATE TABLE live_lectures (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    course_id BIGINT NOT NULL,
    teacher_id BIGINT NOT NULL,
    title VARCHAR(160) NOT NULL,
    description TEXT NOT NULL,
    begins_at TIMESTAMP(6) NOT NULL,
    duration_minutes INT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'SCHEDULED',
    zoom_meeting_id VARCHAR(64) NULL UNIQUE,
    join_url VARCHAR(2048) NULL,
    provider_event_at BIGINT NOT NULL DEFAULT 0,
    KEY ix_live_course_time (course_id,begins_at,id),
    FOREIGN KEY (course_id) REFERENCES courses(id),
    FOREIGN KEY (teacher_id) REFERENCES users(id),
    CHECK (status IN ('SCHEDULED','ACTIVE','ENDED','CANCELLED')),
    CHECK (duration_minutes BETWEEN 5 AND 480)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE zoom_hosts (
    teacher_id BIGINT NOT NULL PRIMARY KEY,
    zoom_user VARCHAR(254) NOT NULL UNIQUE,
    FOREIGN KEY (teacher_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE zoom_event_inbox (
    event_key CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    event_type VARCHAR(80) NOT NULL,
    meeting_id VARCHAR(64) NOT NULL,
    meeting_uuid VARCHAR(200) NULL,
    provider_timestamp BIGINT NOT NULL,
    received_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    KEY ix_zoom_inbox_meeting (meeting_id,provider_timestamp)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
