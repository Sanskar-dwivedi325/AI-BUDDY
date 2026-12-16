package com.aibuddy.lms.identity;

import java.sql.Types;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class IdentityStore {
    enum Role { STUDENT, TEACHER, ADMIN }
    enum Status { PENDING, ACTIVE, DISABLED }
    enum Purpose {
        VERIFY(24 * 60, "/verify-email", "Verify your AI Buddy email"),
        INVITE(72 * 60, "/activate-teacher", "Activate your AI Buddy teacher account"),
        RESET(30, "/reset-password", "Reset your AI Buddy password");

        final int minutes;
        final String page;
        final String subject;

        Purpose(int minutes, String page, String subject) {
            this.minutes = minutes;
            this.page = page;
            this.subject = subject;
        }
    }

    record Account(long id, String email, String name, String passwordHash,
                   Role role, Status status, long authVersion, boolean hasPhoto) {}
    record ContactProfile(String name, String email, String phone, String contactEmail, boolean hasPhoto) {}

    private static final String ACCOUNT_FIELDS =
            "id, email, full_name, password_hash, role, status, auth_version, profile_photo IS NOT NULL AS has_photo";
    private static final RowMapper<Account> ACCOUNT = (rs, row) -> new Account(
            rs.getLong("id"), rs.getString("email"), rs.getString("full_name"),
            rs.getString("password_hash"), Role.valueOf(rs.getString("role")),
            Status.valueOf(rs.getString("status")), rs.getLong("auth_version"), rs.getBoolean("has_photo"));

    private final JdbcClient db;

    IdentityStore(JdbcClient db) {
        this.db = db;
    }

    Optional<Account> findByEmail(String email) {
        return db.sql("SELECT " + ACCOUNT_FIELDS + " FROM users WHERE email = ?")
                .param(email).query(ACCOUNT).optional();
    }

    Optional<Account> lockByEmail(String email) {
        return db.sql("SELECT " + ACCOUNT_FIELDS + " FROM users WHERE email = ? FOR UPDATE")
                .param(email).query(ACCOUNT).optional();
    }

    Optional<Account> lockById(long id) {
        return db.sql("SELECT " + ACCOUNT_FIELDS + " FROM users WHERE id = ? AND deleted_at IS NULL FOR UPDATE")
                .param(id).query(ACCOUNT).optional();
    }

    Optional<Account> activeSession(long id, long generation) {
        return db.sql("SELECT " + ACCOUNT_FIELDS
                        + " FROM users WHERE id = ? AND status = 'ACTIVE' AND auth_version = ?")
                .params(id, generation).query(ACCOUNT).optional();
    }

    Optional<ContactProfile> contactProfile(long id, long generation) {
        return db.sql("""
                SELECT full_name, email, contact_phone, contact_email, profile_photo IS NOT NULL AS has_photo
                FROM users WHERE id = ? AND status = 'ACTIVE' AND auth_version = ?
                """).params(id, generation).query((row, index) -> new ContactProfile(row.getString("full_name"),
                row.getString("email"), row.getString("contact_phone"), row.getString("contact_email"),
                row.getBoolean("has_photo"))).optional();
    }

    Optional<byte[]> profilePhoto(long id, long generation) {
        return db.sql("""
                SELECT profile_photo FROM users WHERE id = ? AND status = 'ACTIVE' AND auth_version = ?
                AND profile_photo IS NOT NULL
                """).params(id, generation).query((row, index) -> row.getBytes(1)).optional();
    }

    boolean updateContactProfile(long id, long generation, String name, String phone, String contactEmail,
                                 byte[] photo, boolean removePhoto) {
        return db.sql("""
                UPDATE users SET full_name = :name, contact_phone = :phone, contact_email = :email,
                    profile_photo = CASE WHEN :removePhoto THEN NULL ELSE COALESCE(:photo, profile_photo) END
                WHERE id = :id AND status = 'ACTIVE' AND auth_version = :generation
                """).param("name", name).param("phone", phone, Types.VARCHAR)
                .param("email", contactEmail, Types.VARCHAR).param("photo", photo, Types.BLOB)
                .param("removePhoto", removePhoto).param("id", id).param("generation", generation).update() == 1;
    }

    List<Account> teacherList(long afterId, int limit, String query, String status) {
        return db.sql("SELECT " + ACCOUNT_FIELDS
                        + " FROM users WHERE role = 'TEACHER' AND id > ? AND deleted_at IS NULL"
                        + " AND (? = '' OR status = ?) AND LOCATE(LOWER(?),LOWER(CONCAT_WS(' ',full_name,email,id)))>0 ORDER BY id LIMIT ?")
                .params(afterId, status, status, query.strip(), limit).query(ACCOUNT).list();
    }

    List<Account> adminList(long afterId, int limit) {
        return db.sql("SELECT " + ACCOUNT_FIELDS
                + " FROM users WHERE role = 'ADMIN' AND deleted_at IS NULL AND id > ? ORDER BY id LIMIT ?")
                .params(afterId, limit).query(ACCOUNT).list();
    }

    Account create(String name, String email, String passwordHash, Role role, Status status) {
        db.sql("""
                INSERT INTO users (full_name, email, password_hash, role, status, verified_at)
                VALUES (:name, :email, :password, :role, :status,
                        IF(:status = 'ACTIVE', CURRENT_TIMESTAMP(6), NULL))
                """)
                .param("name", name.strip()).param("email", email)
                .param("password", passwordHash, Types.VARCHAR)
                .param("role", role.name()).param("status", status.name()).update();
        return lockByEmail(email).orElseThrow();
    }

    void replaceToken(long userId, Purpose purpose, String digest) {
        revokeToken(userId, purpose);
        db.sql("""
                INSERT INTO identity_tokens (token_hash, user_id, purpose, expires_at)
                VALUES (?, ?, ?, TIMESTAMPADD(MINUTE, ?, CURRENT_TIMESTAMP(6)))
                """).params(digest, userId, purpose.name(), purpose.minutes).update();
    }

    Optional<Long> tokenOwner(String digest, Purpose purpose) {
        return db.sql("SELECT user_id FROM identity_tokens WHERE token_hash = ? AND purpose = ?")
                .params(digest, purpose.name()).query(Long.class).optional();
    }

    boolean consumeToken(long id, Purpose purpose, String digest) {
        return db.sql("""
                DELETE FROM identity_tokens WHERE user_id = ? AND purpose = ? AND token_hash = ?
                AND expires_at > CURRENT_TIMESTAMP(6)
                """).params(id, purpose.name(), digest).update() == 1;
    }

    void revokeToken(long id, Purpose purpose) {
        db.sql("DELETE FROM identity_tokens WHERE user_id = ? AND purpose = ?")
                .params(id, purpose.name()).update();
    }

    void activate(long id, String passwordHash) {
        db.sql("""
                UPDATE users SET status = 'ACTIVE', verified_at = CURRENT_TIMESTAMP(6),
                    password_hash = COALESCE(:password, password_hash) WHERE id = :id
                """).param("password", passwordHash, Types.VARCHAR).param("id", id).update();
    }

    void updatePassword(long id, String hash) {
        db.sql("""
                UPDATE users SET password_hash=?,auth_version=auth_version+1,login_session_id=NULL,login_device=NULL
                WHERE id=?
                """)
                .params(hash, id).update();
        revokeToken(id, Purpose.RESET);
    }

    Optional<String> previousDevice(long id, String currentSession) {
        return db.sql("""
                SELECT u.login_device FROM users u JOIN SPRING_SESSION s ON s.SESSION_ID=u.login_session_id
                WHERE u.id=:id AND u.login_device IS NOT NULL AND s.EXPIRY_TIME>:now
                    AND (:currentSession IS NULL OR s.SESSION_ID<>:currentSession)
                """).param("id", id).param("now", System.currentTimeMillis())
                .param("currentSession", currentSession, Types.CHAR).query(String.class).optional();
    }

    void assignLoginSession(long id, String session, String device) {
        db.sql("UPDATE users SET auth_version=auth_version+1,login_session_id=?,login_device=? WHERE id=?")
                .params(session, device, id).update();
    }

    boolean bindGoogleSubject(long userId, String subject) {
        return db.sql("""
                UPDATE users SET google_subject = ?
                WHERE id = ? AND status = 'ACTIVE' AND verified_at IS NOT NULL AND deleted_at IS NULL
                    AND (google_subject IS NULL OR google_subject = ?)
                """).params(subject, userId, subject).update() == 1;
    }

    void replacePendingPassword(long id, String hash) {
        db.sql("UPDATE users SET password_hash = ? WHERE id = ? AND status = 'PENDING'").params(hash, id).update();
    }

    void disable(long id) {
        db.sql("""
                DELETE s FROM SPRING_SESSION s JOIN users u
                    ON s.PRINCIPAL_NAME=u.email OR s.SESSION_ID=u.login_session_id WHERE u.id=?
                """).param(id).update();
        db.sql("""
                UPDATE users SET status='DISABLED',auth_version=auth_version+1,login_session_id=NULL,login_device=NULL
                WHERE id=?
                """)
                .param(id).update();
        db.sql("DELETE FROM identity_tokens WHERE user_id = ?").param(id).update();
    }

    Status enable(long id) {
        db.sql("""
                UPDATE users SET status=IF(verified_at IS NULL OR password_hash IS NULL,'PENDING','ACTIVE'),
                    auth_version=auth_version+1 WHERE id=?
                """).param(id).update();
        return lockById(id).orElseThrow().status();
    }

    void deleteAccount(long id) {
        disable(id);
        db.sql("""
                UPDATE users SET deleted_at=CURRENT_TIMESTAMP(6), email=?, full_name='Deleted account',
                    password_hash=NULL, contact_email=NULL, contact_phone=NULL, profile_photo=NULL,
                    certificate_signature=NULL, google_subject=NULL, verified_at=NULL
                WHERE id=?
                """).params("deleted-" + java.util.UUID.randomUUID() + "@account.invalid", id).update();
        db.sql("DELETE FROM zoom_hosts WHERE teacher_id=?").param(id).update();
    }

    Optional<ContactProfile> managedProfile(long id) {
        return contactProfile(id, "('STUDENT','TEACHER')");
    }

    Optional<ContactProfile> administratorProfile(long id) {
        return contactProfile(id, "('ADMIN')");
    }

    private Optional<ContactProfile> contactProfile(long id, String allowedRoles) {
        return db.sql("""
                SELECT full_name,email,contact_phone,contact_email,profile_photo IS NOT NULL
                FROM users WHERE id=? AND deleted_at IS NULL AND role IN
                """ + allowedRoles).param(id).query((row,index)->new ContactProfile(row.getString(1),row.getString(2),
                        row.getString(3),row.getString(4),row.getBoolean(5))).optional();
    }

    void editManagedProfile(long id, String name, String phone, String email) {
        db.sql("UPDATE users SET full_name=?,contact_phone=?,contact_email=? WHERE id=?")
                .param(1,name).param(2,phone,Types.VARCHAR).param(3,email,Types.VARCHAR).param(4,id).update();
    }

    record AuditEntry(long id, Long actorId, String actorName, String event, java.time.Instant occurredAt) {}

    List<AuditEntry> accountAudit(long id) {
        return db.sql("""
                SELECT a.id,a.actor_id,u.full_name,a.event_type,a.occurred_at
                FROM identity_audit a LEFT JOIN users u ON u.id=a.actor_id
                WHERE a.subject_id=? AND EXISTS (SELECT 1 FROM users subject
                    WHERE subject.id=a.subject_id AND subject.role IN ('TEACHER','STUDENT')) AND a.event_type IN
                    ('ACCOUNT_DEACTIVATED','ACCOUNT_ENABLED','ACCOUNT_DELETED','ACCOUNT_PROFILE_EDITED')
                ORDER BY a.id DESC LIMIT 100
                """).param(id).query((row,index)->new AuditEntry(row.getLong(1),row.getObject(2,Long.class),
                        row.getString(3),row.getString(4),row.getTimestamp(5).toInstant())).list();
    }

    boolean claimBootstrap() {
        return db.sql("UPDATE identity_bootstrap SET completed = TRUE WHERE id = 1 AND completed = FALSE")
                .update() == 1;
    }

    Optional<Long> ownerId() {
        return db.sql("SELECT owner_id FROM identity_bootstrap WHERE id = 1 AND owner_id IS NOT NULL")
                .query(Long.class).optional();
    }

    Optional<Long> lockOwnerId() {
        return db.sql("SELECT owner_id FROM identity_bootstrap WHERE id = 1 AND owner_id IS NOT NULL FOR UPDATE")
                .query(Long.class).optional();
    }

    void designateOwner(long id) {
        db.sql("UPDATE identity_bootstrap SET owner_id = ? WHERE id = 1 AND completed = TRUE").param(id).update();
    }

    void audit(Long actor, long subject, String event) {
        db.sql("INSERT INTO identity_audit (actor_id, subject_id, event_type) VALUES (:actor, :subject, :event)")
                .param("actor", actor, Types.BIGINT).param("subject", subject).param("event", event).update();
    }
}
