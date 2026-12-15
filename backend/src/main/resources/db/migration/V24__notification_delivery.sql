ALTER TABLE user_notifications
    MODIFY detail TEXT NULL,
    ADD COLUMN event_key VARCHAR(120) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN email_available_at TIMESTAMP(6) NULL,
    ADD COLUMN email_attempts INT NOT NULL DEFAULT 0,
    ADD COLUMN email_override VARCHAR(254) NULL,
    ADD UNIQUE KEY uq_notice_event (user_id,event_key),
    ADD KEY ix_notice_event (event_key),
    ADD KEY ix_notice_email_due (email_available_at,id);

UPDATE user_notifications n
JOIN outbox_events e ON e.event_type='COMMUNITY_NOTIFICATION' AND e.aggregate_id=CAST(n.id AS CHAR)
SET n.email_available_at=e.available_at,n.email_attempts=e.attempts
WHERE e.published_at IS NULL AND e.attempts<10 AND n.email_sent_at IS NULL;
