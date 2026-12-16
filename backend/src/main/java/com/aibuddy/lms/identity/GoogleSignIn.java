package com.aibuddy.lms.identity;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnWebApplication
class GoogleSignIn {
    record Challenge(String clientId, String nonce) {}
    record Verified(String subject, String email) {}

    private static final Set<String> ISSUERS = Set.of("https://accounts.google.com", "accounts.google.com");
    private static final Duration LIFETIME = Duration.ofMinutes(10);
    private final SecureRandom random = new SecureRandom();
    private final String clientId;
    private final JwtDecoder decoder;
    private final StringRedisTemplate redis;

    @Autowired
    GoogleSignIn(@Value("${ai-buddy.identity.google-client-id:}") String clientId, StringRedisTemplate redis) {
        this(clientId, redis, NimbusJwtDecoder.withJwkSetUri("https://www.googleapis.com/oauth2/v3/certs").build());
    }

    GoogleSignIn(String clientId, StringRedisTemplate redis, JwtDecoder decoder) {
        this.clientId = clientId.strip();
        this.redis = redis;
        this.decoder = decoder;
    }

    Challenge challenge(String session) {
        if (clientId.isBlank()) return new Challenge("", "");
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String nonce = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        try {
            redis.opsForValue().set(key(session, nonce), "pending", LIFETIME);
        } catch (DataAccessException unavailable) {
            throw unavailable();
        }
        return new Challenge(clientId, nonce);
    }

    Verified verify(String credential, String session) {
        if (clientId.isBlank()) throw unavailable();
        try {
            Jwt token = decoder.decode(credential);
            Instant now = Instant.now();
            Instant expiresAt = token.getExpiresAt();
            Instant issuedAt = token.getIssuedAt();
            var claims = token.getClaims();
            if (!(claims.get("iss") instanceof String issuer) || !ISSUERS.contains(issuer)
                    || token.getAudience() == null || !token.getAudience().contains(clientId)
                    || (claims.containsKey("azp") && !clientId.equals(claims.get("azp")))
                    || expiresAt == null || !expiresAt.isAfter(now)
                    || issuedAt == null || issuedAt.isAfter(now.plusSeconds(60))
                    || !(claims.get("sub") instanceof String subject) || !subject.matches("[!-~]{1,255}")
                    || !Boolean.TRUE.equals(claims.get("email_verified"))
                    || !(claims.get("email") instanceof String address) || address.isBlank() || address.length() > 254
                    || !(claims.get("nonce") instanceof String nonce) || !nonce.matches("[A-Za-z0-9_-]{43}")) {
                throw rejected();
            }
            String email = IdentityRules.email(address);
            // For a third-party email Google may have verified ownership only when the account was created.
            if (!email.endsWith("@gmail.com") && (!(claims.get("hd") instanceof String domain) || domain.isBlank())) {
                throw rejected();
            }
            if (!"pending".equals(redis.opsForValue().getAndDelete(key(session, nonce)))) throw rejected();
            return new Verified(subject, email);
        } catch (BadJwtException invalid) {
            throw rejected();
        } catch (JwtException | DataAccessException unavailable) {
            throw unavailable();
        }
    }

    private static String key(String session, String nonce) {
        return "ai-buddy:google-login:" + IdentityRules.hash(session + ":" + nonce);
    }

    static IdentityProblem rejected() {
        return new IdentityProblem(HttpStatus.UNAUTHORIZED, "GOOGLE_SIGN_IN_FAILED",
                "Use the Google account for your active, verified AI Buddy login email, or sign in with your password.");
    }

    private static IdentityProblem unavailable() {
        return new IdentityProblem(HttpStatus.SERVICE_UNAVAILABLE, "GOOGLE_UNAVAILABLE",
                "Google sign-in is unavailable. Use your password instead.");
    }
}
