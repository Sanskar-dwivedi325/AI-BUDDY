ALTER TABLE users
    ADD COLUMN contact_phone VARCHAR(32) NULL,
    ADD COLUMN contact_email VARCHAR(254) NULL,
    ADD COLUMN profile_photo MEDIUMBLOB NULL;
