package com.aibuddy.lms.identity;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

import org.springframework.http.HttpStatus;

final class IdentityRules {
    static final String DOTTED_EMAIL = "(?:[^@\\s]+@[^@\\s.]+(?:\\.[^@\\s.]+)+)?";
    private IdentityRules() {}

    static String email(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    static void checkPassword(String password) {
        if (password.codePointCount(0, password.length()) < 12 || !fitsBcrypt(password)) {
            throw new IdentityProblem(HttpStatus.BAD_REQUEST, "PASSWORD_POLICY",
                    "Use at least 12 characters and no more than 72 UTF-8 bytes.");
        }
    }

    static boolean fitsBcrypt(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    static String hash(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }
}
