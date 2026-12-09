CREATE TABLE quizzes (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    course_id BIGINT NOT NULL,
    title VARCHAR(160) NOT NULL,
    duration_minutes INT NOT NULL,
    max_attempts INT NOT NULL,
    opens_at TIMESTAMP(6) NOT NULL,
    closes_at TIMESTAMP(6) NOT NULL,
    questions JSON NOT NULL,
    published_at TIMESTAMP(6) NULL,
    version BIGINT NOT NULL DEFAULT 0,
    KEY ix_quizzes_course(course_id,id),
    FOREIGN KEY (course_id) REFERENCES courses(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE quiz_attempts (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    quiz_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    number INT NOT NULL,
    deadline TIMESTAMP(6) NOT NULL,
    submitted_at TIMESTAMP(6) NULL,
    score INT NULL,
    UNIQUE KEY uq_quiz_attempt (quiz_id,student_id,number),
    KEY ix_attempt_deadline (submitted_at,deadline),
    FOREIGN KEY (quiz_id) REFERENCES quizzes(id),
    FOREIGN KEY (student_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE quiz_answers (
    attempt_id BIGINT NOT NULL,
    question_index INT NOT NULL,
    option_index INT NOT NULL,
    PRIMARY KEY (attempt_id,question_index),
    FOREIGN KEY (attempt_id) REFERENCES quiz_attempts(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE assignments (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    course_id BIGINT NOT NULL,
    title VARCHAR(160) NOT NULL,
    instructions TEXT NOT NULL,
    due_at TIMESTAMP(6) NOT NULL,
    max_marks INT NOT NULL,
    allow_resubmission BOOLEAN NOT NULL,
    published_at TIMESTAMP(6) NULL,
    KEY ix_assignments_course(course_id,id),
    FOREIGN KEY (course_id) REFERENCES courses(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE assignment_submissions (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    assignment_id BIGINT NOT NULL,
    student_id BIGINT NOT NULL,
    number INT NOT NULL,
    object_key VARCHAR(120) NOT NULL UNIQUE,
    submitted_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    marks INT NULL,
    feedback TEXT NULL,
    released_at TIMESTAMP(6) NULL,
    UNIQUE KEY uq_submission_version (assignment_id,student_id,number),
    FOREIGN KEY (assignment_id) REFERENCES assignments(id),
    FOREIGN KEY (student_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
