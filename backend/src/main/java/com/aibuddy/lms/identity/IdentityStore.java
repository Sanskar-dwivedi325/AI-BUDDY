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
                   Role role, Status status, long authVersion) {}

    private static final String ACCOUNT_FIELDS = "id, email, full_name, password_hash, role, status, auth_version";
    private static final RowMapper<Account> ACCOUNT = (rs, row) -> new Account(
            rs.getLong("id"), rs.getString("email"), rs.getString("full_name"),
            rs.getString("password_hash"), Role.valueOf(rs.getString("role")),
            Status.valueOf(rs.getString("status")), rs.getLong("auth_version"));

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
        return db.sql("SELECT " + ACCOUNT_FIELDS + " FROM users WHERE id = ? FOR UPDATE")
                .param(id).query(ACCOUNT).optional();
    }

    Optional<Account> activeSession(long id, long generation) {
        return db.sql("SELECT " + ACCOUNT_FIELDS
                        + " FROM users WHERE id = ? AND status = 'ACTIVE' AND auth_version = ?")
                .params(id, generation).query(ACCOUNT).optional();
    }

    List<Account> teacherList(long afterId, int limit) {
        return db.sql("SELECT " + ACCOUNT_FIELDS
                        + " FROM users WHERE role = 'TEACHER' AND id > ? ORDER BY id LIMIT ?")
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
        db.sql("UPDATE users SET password_hash = ?, auth_version = auth_version + 1 WHERE id = ?")
                .params(hash, id).update();
        revokeToken(id, Purpose.RESET);
    }

    void disable(long id) {
        db.sql("UPDATE users SET status = 'DISABLED', auth_version = auth_version + 1 WHERE id = ?")
                .param(id).update();
        db.sql("DELETE FROM identity_tokens WHERE user_id = ?").param(id).update();
    }

    boolean claimBootstrap() {
        return db.sql("UPDATE identity_bootstrap SET completed = TRUE WHERE id = 1 AND completed = FALSE")
                .update() == 1;
    }

    void audit(Long actor, long subject, String event) {
        db.sql("INSERT INTO identity_audit (actor_id, subject_id, event_type) VALUES (:actor, :subject, :event)")
                .param("actor", actor, Types.BIGINT).param("subject", subject).param("event", event).update();
    }
}
