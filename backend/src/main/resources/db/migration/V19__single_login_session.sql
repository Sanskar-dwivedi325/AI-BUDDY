ALTER TABLE users
    ADD COLUMN login_session_id CHAR(36) NULL,
    ADD COLUMN login_device VARCHAR(80) NULL;
