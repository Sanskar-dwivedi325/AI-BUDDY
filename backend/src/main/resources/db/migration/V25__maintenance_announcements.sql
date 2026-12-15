CREATE TABLE maintenance_announcements (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    title VARCHAR(160) NOT NULL,
    description TEXT NOT NULL,
    starts_at TIMESTAMP(6) NOT NULL,
    ends_at TIMESTAMP(6) NOT NULL,
    zone_id VARCHAR(64) NOT NULL,
    announce_at TIMESTAMP(6) NOT NULL,
    reminder_at TIMESTAMP(6) NULL,
    published_at TIMESTAMP(6) NULL,
    reminded_at TIMESTAMP(6) NULL,
    cancelled_at TIMESTAMP(6) NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_by BIGINT NOT NULL,
    KEY ix_maintenance_publish (cancelled_at,published_at,announce_at),
    KEY ix_maintenance_remind (cancelled_at,reminded_at,reminder_at),
    FOREIGN KEY (created_by) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE maintenance_audit (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    announcement_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    actor_id BIGINT NULL,
    action VARCHAR(24) NOT NULL,
    occurred_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    FOREIGN KEY (announcement_id) REFERENCES maintenance_announcements(id),
    FOREIGN KEY (actor_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
