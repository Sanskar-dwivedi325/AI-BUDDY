package com.aibuddy.lms.identity;

import java.time.Instant;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class IdentityRateLimiter {
    private static final long WINDOW_SECONDS = 600;
    private final JdbcClient db;
    private final TransactionTemplate transactions;

    IdentityRateLimiter(JdbcClient db, TransactionTemplate transactions) {
        this.db = db;
        this.transactions = transactions;
    }

    void check(String action, String ip, String email, int perIp, int perAccount) {
        long window = Math.floorDiv(Instant.now().getEpochSecond(), WINDOW_SECONDS) * WINDOW_SECONDS;
        if (increment(action + ":ip:" + ip, window, perIp) > perIp
                || (email != null && increment(action + ":account:" + email, window, perAccount) > perAccount)) {
            throw new IdentityProblem(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests. Try again later.");
        }
    }

    private int increment(String bucket, long window, int limit) {
        String digest = IdentityRules.hash(bucket);
        return transactions.execute(status -> {
            db.sql("""
                    INSERT INTO identity_rate_limits (bucket_key, window_start, attempts) VALUES (?, ?, 1)
                    ON DUPLICATE KEY UPDATE attempts = LEAST(attempts + 1, ?)
                    """).params(digest, window, limit + 1).update();
            return db.sql("SELECT attempts FROM identity_rate_limits WHERE bucket_key = ? AND window_start = ?")
                    .params(digest, window).query(Integer.class).single();
        });
    }

    @Scheduled(initialDelay = 600_000, fixedDelay = 600_000)
    void removeExpiredBuckets() {
        db.sql("DELETE FROM identity_rate_limits WHERE window_start < ?")
                .param(Instant.now().getEpochSecond() - 2 * WINDOW_SECONDS).update();
        db.sql("DELETE FROM identity_tokens WHERE expires_at <= CURRENT_TIMESTAMP(6)").update();
    }
}
