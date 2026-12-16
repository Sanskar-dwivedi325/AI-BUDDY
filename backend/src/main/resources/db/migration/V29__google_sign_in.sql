ALTER TABLE users
    ADD COLUMN google_subject VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD UNIQUE KEY uq_users_google_subject (google_subject);
