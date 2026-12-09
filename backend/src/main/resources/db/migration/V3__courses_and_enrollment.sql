CREATE TABLE courses (
    id BIGINT NOT NULL AUTO_INCREMENT,
    code VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    title VARCHAR(160) NOT NULL,
    description TEXT NOT NULL,
    category VARCHAR(80) NOT NULL,
    cover VARCHAR(16) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    enrollment_open BOOLEAN NOT NULL DEFAULT TRUE,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uq_courses_code (code),
    KEY ix_courses_status_id (status, id),
    CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    CHECK (cover IN ('LEARNING', 'CODE', 'DATABASE')),
    CHECK (status <> 'ARCHIVED' OR enrollment_open = FALSE)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE teacher_courses (
    course_id BIGINT NOT NULL,
    teacher_id BIGINT NOT NULL,
    assigned_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    revoked_at TIMESTAMP(6) NULL,
    PRIMARY KEY (course_id, teacher_id),
    KEY ix_teacher_courses_scope (teacher_id, revoked_at, course_id),
    CONSTRAINT fk_teacher_course FOREIGN KEY (course_id) REFERENCES courses (id),
    CONSTRAINT fk_teacher_course_account FOREIGN KEY (teacher_id) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE enrollments (
    course_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    enrolled_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    revoked_at TIMESTAMP(6) NULL,
    PRIMARY KEY (course_id, student_id),
    KEY ix_enrollments_course_active (course_id, revoked_at, student_id),
    KEY ix_enrollments_student_active (student_id, revoked_at, course_id),
    CONSTRAINT fk_enrollment_course FOREIGN KEY (course_id) REFERENCES courses (id),
    CONSTRAINT fk_enrollment_student FOREIGN KEY (student_id) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE course_activity (
    id BIGINT NOT NULL AUTO_INCREMENT,
    course_id BIGINT NOT NULL,
    actor_id BIGINT NOT NULL,
    subject_id BIGINT NULL,
    action VARCHAR(32) NOT NULL,
    occurred_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_activity_course FOREIGN KEY (course_id) REFERENCES courses (id),
    CONSTRAINT fk_activity_actor FOREIGN KEY (actor_id) REFERENCES users (id),
    CONSTRAINT fk_activity_subject FOREIGN KEY (subject_id) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

ALTER TABLE users ADD KEY ix_users_role_id (role, id);
