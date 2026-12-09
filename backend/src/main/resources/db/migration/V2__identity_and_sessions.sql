CREATE TABLE users (
    id BIGINT NOT NULL AUTO_INCREMENT,
    email VARCHAR(254) COLLATE utf8mb4_bin NOT NULL,
    full_name VARCHAR(120) NOT NULL,
    password_hash VARCHAR(100) NULL,
    role VARCHAR(16) NOT NULL,
    status VARCHAR(16) NOT NULL,
    auth_version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    verified_at TIMESTAMP(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_users_email (email),
    CHECK (role IN ('STUDENT', 'TEACHER', 'ADMIN')),
    CHECK (status IN ('PENDING', 'ACTIVE', 'DISABLED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE identity_tokens (
    token_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id BIGINT NOT NULL,
    purpose VARCHAR(20) NOT NULL,
    expires_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (token_hash),
    UNIQUE KEY uq_identity_token_purpose (user_id, purpose),
    KEY ix_identity_token_expiry (expires_at),
    CONSTRAINT fk_identity_token_user FOREIGN KEY (user_id) REFERENCES users (id),
    CHECK (purpose IN ('VERIFY', 'INVITE', 'RESET'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE identity_rate_limits (
    bucket_key CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    window_start BIGINT NOT NULL,
    attempts INT NOT NULL,
    PRIMARY KEY (bucket_key, window_start),
    KEY ix_identity_rate_window (window_start)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE identity_bootstrap (
    id TINYINT NOT NULL,
    completed BOOLEAN NOT NULL,
    PRIMARY KEY (id),
    CHECK (id = 1)
) ENGINE=InnoDB;
INSERT INTO identity_bootstrap (id, completed) VALUES (1, FALSE);

CREATE TABLE identity_audit (
    id BIGINT NOT NULL AUTO_INCREMENT,
    actor_id BIGINT NULL,
    subject_id BIGINT NOT NULL,
    event_type VARCHAR(32) NOT NULL,
    occurred_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY ix_identity_audit_subject (subject_id, occurred_at),
    CONSTRAINT fk_identity_audit_actor FOREIGN KEY (actor_id) REFERENCES users (id),
    CONSTRAINT fk_identity_audit_subject FOREIGN KEY (subject_id) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- Spring Session JDBC MySQL schema; maintained by Flyway rather than Boot initialization.
CREATE TABLE SPRING_SESSION (
    PRIMARY_ID CHAR(36) NOT NULL,
    SESSION_ID CHAR(36) NOT NULL,
    CREATION_TIME BIGINT NOT NULL,
    LAST_ACCESS_TIME BIGINT NOT NULL,
    MAX_INACTIVE_INTERVAL INT NOT NULL,
    EXPIRY_TIME BIGINT NOT NULL,
    PRINCIPAL_NAME VARCHAR(254),
    PRIMARY KEY (PRIMARY_ID),
    UNIQUE KEY SPRING_SESSION_IX1 (SESSION_ID),
    KEY SPRING_SESSION_IX2 (EXPIRY_TIME),
    KEY SPRING_SESSION_IX3 (PRINCIPAL_NAME)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 ROW_FORMAT=DYNAMIC;

CREATE TABLE SPRING_SESSION_ATTRIBUTES (
    SESSION_PRIMARY_ID CHAR(36) NOT NULL,
    ATTRIBUTE_NAME VARCHAR(200) NOT NULL,
    ATTRIBUTE_BYTES BLOB NOT NULL,
    PRIMARY KEY (SESSION_PRIMARY_ID, ATTRIBUTE_NAME),
    CONSTRAINT SPRING_SESSION_ATTRIBUTES_FK FOREIGN KEY (SESSION_PRIMARY_ID)
        REFERENCES SPRING_SESSION (PRIMARY_ID) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 ROW_FORMAT=DYNAMIC;
