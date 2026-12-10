ALTER TABLE user_notifications
    ADD COLUMN detail VARCHAR(320) NULL,
    ADD COLUMN message_id BIGINT NULL,
    ADD CONSTRAINT fk_notification_message FOREIGN KEY (message_id) REFERENCES course_messages(id);
