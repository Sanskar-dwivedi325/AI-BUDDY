ALTER TABLE identity_bootstrap
    ADD COLUMN owner_id BIGINT NULL,
    ADD CONSTRAINT fk_identity_bootstrap_owner FOREIGN KEY (owner_id) REFERENCES users(id);

UPDATE identity_bootstrap
SET owner_id = (
    SELECT a.subject_id
    FROM identity_audit a JOIN users u ON u.id = a.subject_id
    WHERE a.event_type = 'ADMIN_BOOTSTRAPPED' AND u.role = 'ADMIN' AND u.status = 'ACTIVE'
    ORDER BY a.id LIMIT 1
)
WHERE id = 1 AND completed = TRUE;
