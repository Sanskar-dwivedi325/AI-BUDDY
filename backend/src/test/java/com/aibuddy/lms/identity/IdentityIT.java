package com.aibuddy.lms.identity;

import java.io.ByteArrayOutputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.List;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.text.PDFTextStripper;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.mysql.MySQLContainer;

import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ActiveProfiles({"local", "attendance-events"})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class IdentityIT {
    private static final String AUTH = "/auth";
    private static final String START_PASSWORD = UUID.randomUUID().toString();
    private static final String NEW_PASSWORD = UUID.randomUUID().toString();
    private static final String ZOOM_FIXTURE_KEY = UUID.randomUUID().toString();
    private static final Pattern MAIL_TOKEN = Pattern.compile("#token=([A-Za-z0-9_-]{43})");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String adminEmail = uniqueEmail();

    @DynamicPropertySource
    static void fixtureProperties(DynamicPropertyRegistry properties) {
        properties.add("ai-buddy.zoom.webhook-secret", () -> ZOOM_FIXTURE_KEY);
        properties.add("AI_BUDDY_BOOTSTRAP_OWNER", () -> "true");
        properties.add("AI_BUDDY_OWNER_NAME", () -> "Test Administrator");
        properties.add("AI_BUDDY_OWNER_EMAIL", () -> adminEmail);
        properties.add("AI_BUDDY_OWNER_PASSWORD", () -> START_PASSWORD);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class DisposableDatabase {
        @Bean
        @org.springframework.context.annotation.Primary
        GoogleSignIn fixtureGoogle(org.springframework.data.redis.core.StringRedisTemplate redis) {
            return new GoogleSignIn("fixture-client", redis,
                    org.springframework.security.oauth2.jwt.NimbusJwtDecoder.withPublicKey(
                            (java.security.interfaces.RSAPublicKey) GOOGLE_KEY.getPublic()).build());
        }

        @Bean
        @ServiceConnection
        MySQLContainer mysql() {
            return new MySQLContainer("mysql:8.4.9")
                    .withUrlParam("connectionTimeZone", "UTC")
                    .withUrlParam("forceConnectionTimeZoneToSession", "true");
        }
    }

    @LocalServerPort
    private int port;
    @Value("${MAILPIT_UI_PORT:8025}")
    private int mailpitPort;
    @Autowired
    private IdentityService identities;
    @Autowired
    private JdbcClient db;
    @Autowired
    private ApplicationContext context;

    @BeforeEach
    void resetSharedLoginQuotas() {
        // Independent scenarios share the disposable test owner and loopback address.
        db.sql("DELETE FROM identity_rate_limits WHERE bucket_key IN (?, ?)")
                .params(IdentityRules.hash("login:account:" + adminEmail), IdentityRules.hash("login:ip:127.0.0.1")).update();
    }

    @Test
    void adminBootstrapCanOnlySucceedOnce() {
        context.getBean(DeploymentOwnerBootstrap.class).run(null);
        assertThat(db.sql("SELECT COUNT(*) FROM identity_audit WHERE event_type='ADMIN_BOOTSTRAPPED'").query(Long.class).single())
                .isEqualTo(1L);
        assertThatThrownBy(() -> identities.bootstrap("Second Admin", uniqueEmail(), START_PASSWORD))
                .isInstanceOf(IdentityProblem.class).hasMessage("Admin bootstrap already completed.");
        try (var admin = new Client()) {
            assertThat(admin.login(adminEmail, START_PASSWORD).body()).contains("\"role\":\"ADMIN\"");
            assertThat(admin.get("/admin/session").statusCode()).isEqualTo(200);
            assertThat(admin.get("/teacher/session").statusCode()).isEqualTo(403);
            assertThat(admin.get("/student/session").statusCode()).isEqualTo(403);
        }
    }

    @Test
    void administratorInvitationRequiresPasswordChangeAndOnlyOwnerCanRemoveAdmins() {
        String directory = "/admin/administrators";
        String email = uniqueEmail();
        String temporary = UUID.randomUUID().toString();
        String rotated = UUID.randomUUID().toString();
        String subject = "Activate your AI Buddy administrator account";
        try (var owner = new Client(); var delegate = new Client(); var guest = new Client()) {
            assertThat(owner.login(adminEmail, START_PASSWORD).statusCode()).isEqualTo(200);
            long ownerId = JSON.readTree(owner.get(directory).body()).path("ownerId").asLong();
            assertThat(ownerId).isPositive();
            assertThat(owner.get(directory).body()).contains("\"canRemove\":true");
            assertThat(owner.post(directory + "/" + ownerId + "/remove", null).statusCode()).isEqualTo(403);
            var invitation = Map.of("name", "Delegated admin", "email", email, "temporaryPassword", temporary);
            assertThat(guest.post(directory, invitation).statusCode()).isEqualTo(401);
            assertThat(owner.postWithoutCsrf(directory, invitation).statusCode()).isEqualTo(403);
            var invited = owner.post(directory, invitation);
            assertThat(invited.statusCode()).isEqualTo(201);
            assertThat(invited.body()).contains("\"status\":\"PENDING\"").doesNotContain(temporary);
            long id = JSON.readTree(invited.body()).path("id").asLong();
            String firstToken = mailToken(email, subject, null, "Temporary password: " + temporary);
            assertThat(delegate.login(email, temporary).statusCode()).isEqualTo(401);
            assertThat(owner.post(directory + "/" + id + "/resend-invitation", Map.of("temporaryPassword", rotated))
                    .statusCode()).isEqualTo(202);
            String token = mailToken(email, subject, firstToken, "Temporary password: " + rotated);
            var activation = AUTH + "/activate-admin";
            assertThat(delegate.post(activation, Map.of("token", firstToken, "temporaryPassword", temporary,
                    "password", NEW_PASSWORD)).statusCode()).isEqualTo(400);
            assertThat(delegate.post(activation, Map.of("token", token, "temporaryPassword", temporary,
                    "password", NEW_PASSWORD)).statusCode()).isEqualTo(400);
            assertThat(delegate.post(activation, Map.of("token", token, "temporaryPassword", rotated,
                    "password", rotated)).statusCode()).isEqualTo(400);
            assertThat(delegate.post(AUTH + "/activate-teacher", Map.of("token", token, "password", NEW_PASSWORD))
                    .statusCode()).isEqualTo(400);
            assertThat(delegate.post(activation, Map.of("token", token, "temporaryPassword", rotated,
                    "password", NEW_PASSWORD)).statusCode()).isEqualTo(204);
            assertThat(delegate.login(email, rotated).statusCode()).isEqualTo(401);
            assertThat(delegate.login(email, NEW_PASSWORD).body()).contains("\"role\":\"ADMIN\"");
            assertThat(delegate.get(directory).body()).contains("\"canRemove\":false");

            var otherInvite = delegate.post(directory, Map.of("name", "Second delegated admin", "email", uniqueEmail(),
                    "temporaryPassword", UUID.randomUUID().toString()));
            assertThat(otherInvite.statusCode()).isEqualTo(201);
            long otherId = JSON.readTree(otherInvite.body()).path("id").asLong();
            assertThat(delegate.post(directory + "/" + ownerId + "/remove", null).statusCode()).isEqualTo(403);
            assertThat(delegate.post(directory + "/" + otherId + "/remove", null).statusCode()).isEqualTo(403);
            assertThat(delegate.post("/admin/users/" + ownerId + "/deactivate", null).statusCode()).isEqualTo(404);
            assertThatThrownBy(() -> identities.transferOwner(email, temporary)).isInstanceOf(IdentityProblem.class);
            String ownerPath = directory + "/" + ownerId;
            String nextPath = directory + "/" + id;
            assertThat(delegate.delete(ownerPath).statusCode()).isEqualTo(403);
            assertThat(owner.delete(ownerPath).statusCode()).isEqualTo(403);
            assertThat(delegate.put(nextPath + "/profile", Map.of("name", "Forbidden edit")).statusCode()).isEqualTo(403);
            assertThat(owner.put(nextPath + "/profile", Map.of("name", "Updated administrator")).statusCode()).isEqualTo(204);
            assertThat(owner.get(nextPath + "/profile").body()).contains("Updated administrator");
            assertThat(owner.post(nextPath + "/transfer-ownership", Map.of("currentPassword", temporary)).statusCode())
                    .isEqualTo(403);
            assertThat(owner.post(nextPath + "/transfer-ownership", Map.of("currentPassword", START_PASSWORD)).statusCode())
                    .isEqualTo(204);
            try {
                assertThat(delegate.get(directory).body()).contains("\"canRemove\":true");
                assertThat(owner.get(directory).body()).contains("\"canRemove\":false");
                assertThat(owner.post(nextPath + "/remove", null).statusCode()).isEqualTo(403);
                assertThat(delegate.post(directory + "/" + id + "/remove", null).statusCode()).isEqualTo(403);
            } finally {
                identities.transferOwner(adminEmail, NEW_PASSWORD);
            }
            assertThat(owner.post(directory + "/" + id + "/remove", null).statusCode()).isEqualTo(204);
            assertThat(delegate.get("/admin/session").statusCode()).isEqualTo(401);
            assertThat(owner.post(nextPath + "/enable", null).statusCode()).isEqualTo(204);
            assertThat(delegate.login(email, NEW_PASSWORD).statusCode()).isEqualTo(200);
            assertThat(owner.delete(nextPath).statusCode()).isEqualTo(204);
            assertThat(delegate.get("/admin/session").statusCode()).isEqualTo(401);
            assertThat(owner.get(directory).body()).doesNotContain(email);
            assertThat(owner.post(directory + "/" + otherId + "/remove", null).statusCode()).isEqualTo(204);
        }
    }

    @Test
    void profileChangesArePrivateAndKeepTheVerifiedLoginEmail() throws IOException {
        String path = AUTH + "/profile";
        String studentEmail = uniqueEmail();
        try (var admin = new Client(); var student = new Client(); var anonymous = new Client()) {
            assertThat(anonymous.get(path).statusCode()).isEqualTo(401);
            assertThat(anonymous.get(path + "/photo").statusCode()).isEqualTo(401);
            assertThat(admin.login(adminEmail, START_PASSWORD).statusCode()).isEqualTo(200);
            activateStudent(student, studentEmail);
            assertThat(student.login(studentEmail, START_PASSWORD).statusCode()).isEqualTo(200);
            var invalidPhone = student.multipart(path, Map.of("name","Updated Student","phone","12345","phoneCountry","IN"),
                    null,null,null);
            assertThat(invalidPhone.statusCode()).isEqualTo(400);
            assertThat(invalidPhone.body()).contains("valid phone number");
            var invalidEmail = admin.multipart(path,Map.of("name","Test Administrator","contactEmail","bad-address"),
                    null,null,null);
            assertThat(invalidEmail.statusCode()).isEqualTo(400);
            assertThat(invalidEmail.body()).contains("valid contact email");
            assertThat(student.multipart(path,Map.of("name","Updated Student","contactEmail","abc@com"),
                    null,null,null).statusCode()).isEqualTo(400);
            var form = Map.of("name", "Updated Student", "phone", "98765 43210","phoneCountry","IN",
                    "contactEmail", "contact@example.invalid");
            assertThat(student.multipart(path, form, "photo", "bad.png", new byte[]{1, 2, 3})
                    .statusCode()).isEqualTo(400);
            assertThat(student.get(path).body()).doesNotContain("Updated Student");
            var png = new ByteArrayOutputStream();
            javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(12, 12,
                    java.awt.image.BufferedImage.TYPE_INT_RGB), "PNG", png);
            var updated = student.multipart(path, form, "photo", "avatar.png", png.toByteArray());
            assertThat(updated.statusCode()).isEqualTo(200);
            assertThat(updated.body()).contains("Updated Student", studentEmail, "+919876543210",
                    "contact@example.invalid", "\"hasPhoto\":true");
            assertThat(student.get(AUTH + "/me").body()).contains("Updated Student", "\"hasPhoto\":true");
            var photo = student.get(path + "/photo");
            assertThat(photo.statusCode()).isEqualTo(200);
            assertThat(photo.headers().firstValue("Content-Type")).contains("image/jpeg");
            assertThat(photo.headers().firstValue("Cache-Control")).contains("no-store");
            assertThat(admin.get(path).body()).doesNotContain("contact@example.invalid", "Updated Student");
            assertThat(admin.get(path + "/photo").statusCode()).isEqualTo(404);
            assertThat(student.multipart(path, Map.of("name", "Updated Student", "removePhoto", "true"),
                    null, null, null).statusCode()).isEqualTo(200);
            assertThat(student.get(path + "/photo").statusCode()).isEqualTo(404);
            assertThat(student.login(studentEmail, START_PASSWORD).statusCode()).isEqualTo(200);
        }
    }

    @Test
    void googleLoginValidatesTheTokenAndUsesTheExistingVerifiedAccount() throws Exception {
        String email = uniqueEmail();
        try (var browser = new Client(); var other = new Client()) {
            String path = AUTH + "/google";
            assertThat(browser.postWithoutCsrf(path, Map.of("credential", "invalid")).statusCode()).isEqualTo(403);
            String nonce = JSON.readTree(browser.post(path + "/challenge", null).body()).path("nonce").asString();
            var token = googleToken(nonce, email, "fixture-client", "subject-one", true);
            assertThat(browser.post(path, googleToken(nonce, email, "another-client", "subject-one", true)).statusCode()).isEqualTo(401);
            assertThat(browser.post(path, googleToken(nonce, email, "fixture-client", "subject-one", false)).statusCode()).isEqualTo(401);
            assertThat(other.post(path, token).statusCode()).isEqualTo(401);
            assertThat(browser.post(path, token).statusCode()).isEqualTo(401);
            assertThat(browser.post(AUTH + "/register", registration(email)).statusCode()).isEqualTo(202);
            nonce = JSON.readTree(browser.post(path + "/challenge", null).body()).path("nonce").asString();
            assertThat(browser.post(path, googleToken(nonce, email, "fixture-client", "subject-one", true)).statusCode()).isEqualTo(401);
            var verification = mailToken(email, "Verify your AI Buddy email", null);
            assertThat(browser.post(AUTH + "/verify-email", Map.of("token", verification)).statusCode()).isEqualTo(204);
            nonce = JSON.readTree(browser.post(path + "/challenge", null).body()).path("nonce").asString();
            String before = browser.sessionCookie();
            token = googleToken(nonce, email, "fixture-client", "subject-one", true);
            assertThat(browser.post(path, token).body()).contains("\"role\":\"STUDENT\"");
            assertThat(browser.sessionCookie()).isNotEqualTo(before);
            assertThat(browser.get("/admin/session").statusCode()).isEqualTo(403);
            assertThat(browser.get("/admin/dashboard/summary").statusCode()).isEqualTo(403);
            assertThat(browser.post(path, token).statusCode()).isEqualTo(401);
            nonce = JSON.readTree(other.post(path + "/challenge", null).body()).path("nonce").asString();
            assertThat(other.post(path, googleToken(nonce, email, "fixture-client", "subject-two", true)).statusCode()).isEqualTo(401);
            nonce = JSON.readTree(other.post(path + "/challenge", null).body()).path("nonce").asString();
            assertThat(other.post(path, googleToken(nonce, email, "fixture-client", "subject-one", true)).statusCode()).isEqualTo(200);
            assertThat(browser.get("/student/session").statusCode()).isEqualTo(401);
            assertThat(browser.login(email, START_PASSWORD).statusCode()).isEqualTo(200);
            assertThat(other.login(adminEmail, START_PASSWORD).statusCode()).isEqualTo(200);
            var summary = other.get("/admin/dashboard/summary");
            assertThat(summary.statusCode()).isEqualTo(200);
            assertThat(summary.body()).contains("recentEnrollments", "topCourses", "teachers");
        }
    }

    private static final java.security.KeyPair GOOGLE_KEY = signingKey();

    private static java.security.KeyPair signingKey() {
        try {
            var generator = java.security.KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (java.security.NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static Map<String, String> googleToken(String nonce, String email, String audience,
                                                    String subject, boolean verified) throws Exception {
        var claims = new com.nimbusds.jwt.JWTClaimsSet.Builder().issuer("https://accounts.google.com")
                .subject(subject).audience(audience).issueTime(new java.util.Date())
                .expirationTime(java.util.Date.from(java.time.Instant.now().plusSeconds(300)))
                .claim("email", email).claim("email_verified", verified).claim("hd", "example.invalid")
                .claim("nonce", nonce).build();
        var jwt = new com.nimbusds.jwt.SignedJWT(new com.nimbusds.jose.JWSHeader(com.nimbusds.jose.JWSAlgorithm.RS256), claims);
        jwt.sign(new com.nimbusds.jose.crypto.RSASSASigner(GOOGLE_KEY.getPrivate()));
        return Map.of("credential", jwt.serialize());
    }

    @Test
    void registrationRequiresCsrfAndCannotSelectRole() {
        String email = uniqueEmail();
        try (var student = new Client()) {
            var data = registration(email);
            assertThat(student.postWithoutCsrf(AUTH + "/register", data).statusCode()).isEqualTo(403);
            assertThat(student.post(AUTH + "/register", Map.of("name", "Student", "email", email,
                    "password", START_PASSWORD, "acceptedTerms", true, "role", "ADMIN")).statusCode()).isEqualTo(400);
            assertThat(student.post(AUTH + "/register", Map.of("name", "Student", "email", email,
                    "password", START_PASSWORD, "acceptedTerms", false)).statusCode()).isEqualTo(400);
            assertThat(student.post(AUTH + "/register", data).statusCode()).isEqualTo(202);
            assertThat(student.login(email, START_PASSWORD).statusCode()).isEqualTo(401);
            var token = mailToken(email, "Verify your AI Buddy email", null);
            var stored = db.sql("SELECT token_hash FROM identity_tokens WHERE purpose = 'VERIFY' AND "
                            + "user_id = (SELECT id FROM users WHERE email = ?)")
                    .param(email).query(String.class).single();
            assertThat(stored).isNotEqualTo(token).isEqualTo(IdentityRules.hash(token));
            assertThat(student.post(AUTH + "/verify-email", Map.of("token", token)).statusCode()).isEqualTo(204);
            assertThat(student.post(AUTH + "/verify-email", Map.of("token", token)).statusCode()).isEqualTo(400);
            assertThat(student.post(AUTH + "/register", registration(email.toUpperCase(java.util.Locale.ROOT)))
                    .statusCode()).isEqualTo(202);

            String before = student.sessionCookie();
            var login = student.login(email, START_PASSWORD);
            assertThat(login.statusCode()).isEqualTo(200);
            assertThat(login.body()).contains("\"role\":\"STUDENT\"").doesNotContain("passwordHash");
            assertThat(student.sessionCookie()).isNotEqualTo(before);
            assertThat(login.headers().firstValue("Set-Cookie").orElseThrow()).contains("HttpOnly", "SameSite=Lax");
            assertThat(student.get("/student/session").statusCode()).isEqualTo(200);
            assertThat(student.get("/teacher/session").statusCode()).isEqualTo(403);
            assertThat(student.post("/admin/teachers", inviteData(uniqueEmail())).statusCode()).isEqualTo(403);
            assertThat(student.post(AUTH + "/logout", null).statusCode()).isEqualTo(204);
            assertThat(student.get(AUTH + "/me").statusCode()).isEqualTo(401);
        }
    }

    @Test
    void expiredVerificationCanBeReissued() {
        String email = uniqueEmail();
        try (var student = new Client()) {
            assertThat(student.post(AUTH + "/register", registration(email)).statusCode()).isEqualTo(202);
            String original = mailToken(email, "Verify your AI Buddy email", null);
            db.sql("UPDATE identity_tokens SET expires_at = CURRENT_TIMESTAMP(6) WHERE token_hash = ?")
                    .param(IdentityRules.hash(original)).update();
            assertThat(student.post(AUTH + "/verify-email", Map.of("token", original)).statusCode()).isEqualTo(400);
            assertThat(student.post(AUTH + "/resend-verification", Map.of("email", email)).statusCode()).isEqualTo(202);
            String replacement = mailToken(email, "Verify your AI Buddy email", original);
            assertThat(student.post(AUTH + "/verify-email", Map.of("token", replacement)).statusCode()).isEqualTo(204);
        }
    }

    @Test
    void onlyAnAdminCanInviteAndDeactivateATeacher() {
        String teacherEmail = uniqueEmail();
        try (var admin = new Client(); var teacher = new Client()) {
            assertThat(teacher.get("/admin/teachers").statusCode()).isEqualTo(401);
            assertThat(teacher.post("/admin/teachers", inviteData(teacherEmail)).statusCode()).isEqualTo(401);
            assertThat(admin.login(adminEmail, START_PASSWORD).statusCode()).isEqualTo(200);
            var invite = admin.post("/admin/teachers", inviteData(teacherEmail));
            assertThat(invite.statusCode()).isEqualTo(201);
            long id = JSON.readTree(invite.body()).path("id").asLong();
            assertThat(id).isPositive();
            String original = mailToken(teacherEmail, "Activate your AI Buddy teacher account", null);
            assertThat(admin.post("/admin/teachers/" + id + "/resend-invitation", null).statusCode()).isEqualTo(202);
            String token = mailToken(teacherEmail, "Activate your AI Buddy teacher account", original);
            assertThat(teacher.post(AUTH + "/verify-email", Map.of("token", token)).statusCode()).isEqualTo(400);
            assertThat(teacher.post(AUTH + "/activate-teacher",
                    Map.of("token", original, "password", START_PASSWORD)).statusCode()).isEqualTo(400);
            assertThat(teacher.login(teacherEmail, START_PASSWORD).statusCode()).isEqualTo(401);
            assertThat(teacher.post(AUTH + "/activate-teacher",
                    Map.of("token", token, "password", START_PASSWORD)).statusCode()).isEqualTo(204);
            assertThat(teacher.post(AUTH + "/activate-teacher",
                    Map.of("token", token, "password", START_PASSWORD)).statusCode()).isEqualTo(400);
            assertThat(teacher.login(teacherEmail, START_PASSWORD).body()).contains("\"role\":\"TEACHER\"");
            assertThat(teacher.get("/teacher/session").statusCode()).isEqualTo(200);
            assertThat(teacher.post("/admin/users/" + id + "/deactivate", null).statusCode()).isEqualTo(403);
            assertThat(admin.post("/admin/users/" + id + "/deactivate", null).statusCode()).isEqualTo(204);
            assertThat(teacher.get(AUTH + "/me").statusCode()).isEqualTo(401);
            assertThat(teacher.login(teacherEmail, START_PASSWORD).statusCode()).isEqualTo(401);
        }
    }

    @Test
    void resetAndPasswordChangeRevokeAllSessions() {
        String email = uniqueEmail();
        try (var first = new Client(); var second = new Client(); var recovery = new Client()) {
            activateStudent(first, email);
            assertThat(first.login(email, START_PASSWORD).statusCode()).isEqualTo(200);
            assertThat(second.login(email, START_PASSWORD).body()).contains("\"displacedDevice\":\"Browser\"");
            assertThat(first.get(AUTH + "/me").statusCode()).isEqualTo(401);
            var unknown = recovery.post(AUTH + "/forgot-password", Map.of("email", uniqueEmail()));
            var known = recovery.post(AUTH + "/forgot-password", Map.of("email", email));
            assertThat(known.statusCode()).isEqualTo(unknown.statusCode()).isEqualTo(202);
            assertThat(known.body()).isEqualTo(unknown.body()).isEmpty();
            String token = mailToken(email, "Reset your AI Buddy password", null);
            var passwordReset = Map.of("token", token, "password", NEW_PASSWORD);
            assertThat(recovery.post(AUTH + "/reset-password", passwordReset).statusCode()).isEqualTo(204);
            assertThat(recovery.post(AUTH + "/reset-password", passwordReset).statusCode()).isEqualTo(400);
            assertThat(first.get(AUTH + "/me").statusCode()).isEqualTo(401);
            assertThat(second.get(AUTH + "/me").statusCode()).isEqualTo(401);
            assertThat(first.login(email, START_PASSWORD).statusCode()).isEqualTo(401);
            assertThat(first.login(email, NEW_PASSWORD).statusCode()).isEqualTo(200);
            assertThat(second.login(email, NEW_PASSWORD).statusCode()).isEqualTo(200);
            assertThat(second.post(AUTH + "/change-password",
                    Map.of("currentPassword", START_PASSWORD, "newPassword", START_PASSWORD)).statusCode()).isEqualTo(400);
            assertThat(second.post(AUTH + "/change-password",
                    Map.of("currentPassword", NEW_PASSWORD, "newPassword", START_PASSWORD)).statusCode()).isEqualTo(204);
            assertThat(first.get(AUTH + "/me").statusCode()).isEqualTo(401);
            assertThat(second.get(AUTH + "/me").statusCode()).isEqualTo(401);
        }
    }

    @Test
    void resetAndLoginAreRateLimitedEvenForUnknownAccounts() {
        try (var client = new Client()) {
            String email = uniqueEmail();
            for (int i = 0; i < 3; i++) {
                assertThat(client.post(AUTH + "/forgot-password", Map.of("email", email)).statusCode()).isEqualTo(202);
            }
            assertThat(client.post(AUTH + "/forgot-password", Map.of("email", email)).statusCode()).isEqualTo(429);
            for (int i = 0; i < 10; i++) {
                assertThat(client.login(email, START_PASSWORD).statusCode()).isEqualTo(401);
            }
            assertThat(client.login(email, START_PASSWORD).statusCode()).isEqualTo(429);
        }
    }

    private void activateStudent(Client client, String email) {
        assertThat(client.post(AUTH + "/register", registration(email)).statusCode()).isEqualTo(202);
        String token = mailToken(email, "Verify your AI Buddy email", null);
        assertThat(client.post(AUTH + "/verify-email", Map.of("token", token)).statusCode()).isEqualTo(204);
    }

    @Test
    void administratorsManageCoursesAndPublicCatalogOnlyShowsPublishedMetadata() {
        try (var admin = new Client(); var guest = new Client()) {
            assertThat(admin.login(adminEmail, START_PASSWORD).statusCode()).isEqualTo(200);
            String code = uniqueCode();
            var input = courseInput(code, "Draft course", "DRAFT", true);
            assertThat(guest.post("/admin/courses", input).statusCode()).isEqualTo(401);
            long id = createCourse(admin, input);
            assertThat(admin.post("/admin/courses", courseInput(code.toLowerCase(java.util.Locale.ROOT),
                    "Duplicate", "DRAFT", true)).statusCode()).isEqualTo(409);
            assertThat(guest.get("/courses/" + id).statusCode()).isEqualTo(404);
            assertThat(guest.get("/courses?q=" + code).body()).isEqualTo("[]");

            var update = Map.of("version", 0, "course", courseInput(code, "Published course", "PUBLISHED", true));
            assertThat(admin.put("/admin/courses/" + id, update).statusCode()).isEqualTo(200);
            assertThat(admin.put("/admin/courses/" + id, update).statusCode()).isEqualTo(409);
            assertThat(guest.get("/courses?q=" + code).body()).contains("Published course");
            assertThat(JSON.readTree(guest.get("/courses/" + id).body()).path("enrolledCount").isNull()).isTrue();

            assertThat(admin.post("/admin/courses/" + id + "/archive", null).statusCode()).isEqualTo(204);
            assertThat(guest.get("/courses/" + id).statusCode()).isEqualTo(404);
            assertThat(admin.get("/admin/courses/" + id).body()).contains("ARCHIVED");
            assertThat(admin.put("/admin/courses/" + id, update).statusCode()).isEqualTo(409);
        }
    }

    @Test
    void verifiedStudentsEnrollOnceAndCannotReadOtherCourses() throws Exception {
        try (var admin = new Client(); var student = new Client(); var otherSession = new Client()) {
            assertThat(admin.login(adminEmail, START_PASSWORD).statusCode()).isEqualTo(200);
            long course = createCourse(admin, courseInput(uniqueCode(), "Open course", "PUBLISHED", true));
            long other = createCourse(admin, courseInput(uniqueCode(), "Closed course", "PUBLISHED", false));
            String email = uniqueEmail();
            activateStudent(student, email);
            var login = student.login(email, START_PASSWORD);
            long studentId = JSON.readTree(login.body()).path("id").asLong();
            assertThat(studentId).isPositive();
            assertThat(student.get("/student/courses/" + course).statusCode()).isEqualTo(404);
            assertThat(student.post("/student/courses/" + other + "/enroll", null).statusCode()).isEqualTo(409);
            assertThat(student.get("/teacher/courses").statusCode()).isEqualTo(403);
            assertThat(student.postWithoutCsrf("/student/courses/" + course + "/enroll", null).statusCode()).isEqualTo(403);

            String enrollmentPath = "/student/courses/" + course + "/enroll";
            assertThat(otherSession.login(email, START_PASSWORD).statusCode()).isEqualTo(200);
            assertThat(student.get(AUTH + "/me").statusCode()).isEqualTo(401);
            try (var pool = Executors.newFixedThreadPool(2)) {
                var first = pool.submit(() -> otherSession.post(enrollmentPath, null));
                var second = pool.submit(() -> otherSession.post(enrollmentPath, null));
                assertThat(first.get().statusCode()).isEqualTo(200);
                assertThat(second.get().statusCode()).isEqualTo(200);
            }
            assertThat(db.sql("SELECT COUNT(*) FROM enrollments WHERE course_id = ? AND student_id = ?")
                    .params(course, studentId).query(Integer.class).single()).isEqualTo(1);
            assertThat(db.sql("SELECT COUNT(*) FROM course_activity WHERE course_id = ? AND action = 'STUDENT_ENROLLED'")
                    .param(course).query(Integer.class).single()).isEqualTo(1);
            assertThat(otherSession.get("/student/courses/" + other).statusCode()).isEqualTo(404);
            assertThat(otherSession.get("/student/courses/" + course).body()).contains("Open course");
            assertThat(otherSession.get("/student/dashboard").body()).contains("Open course").doesNotContain("Closed course");

            String access = "/admin/courses/" + course + "/enrollments/" + studentId;
            assertThat(admin.put(access, Map.of("active", false)).statusCode()).isEqualTo(204);
            assertThat(otherSession.get("/student/courses/" + course).statusCode()).isEqualTo(404);
            assertThat(otherSession.post(enrollmentPath, null).statusCode()).isEqualTo(409);
            assertThat(admin.put(access, Map.of("active", true)).statusCode()).isEqualTo(204);
            assertThat(otherSession.get("/student/courses/" + course).statusCode()).isEqualTo(200);
            assertThat(admin.post("/admin/courses/" + course + "/archive", null).statusCode()).isEqualTo(204);
            assertThat(otherSession.get("/student/courses/" + course).statusCode()).isEqualTo(404);
            assertThat(admin.get("/admin/students/" + studentId).body()).contains("ARCHIVED");
        }
    }

    @Test
    void teacherRosterAndCourseAccessRequireCurrentAssignment() {
        try (var admin = new Client(); var teacher = new Client(); var student = new Client()) {
            assertThat(admin.login(adminEmail, START_PASSWORD).statusCode()).isEqualTo(200);
            long assigned = createCourse(admin, courseInput(uniqueCode(), "Assigned course", "PUBLISHED", true));
            long unrelated = createCourse(admin, courseInput(uniqueCode(), "Unrelated course", "PUBLISHED", true));
            String teacherEmail = uniqueEmail();
            var invitation = admin.post("/admin/teachers", inviteData(teacherEmail));
            long teacherId = JSON.readTree(invitation.body()).path("id").asLong();
            assertThat(teacherId).isPositive();
            String email = uniqueEmail();
            activateStudent(student, email);
            var login = student.login(email, START_PASSWORD);
            long studentId = JSON.readTree(login.body()).path("id").asLong();
            assertThat(studentId).isPositive();
            assertThat(student.post("/student/courses/" + assigned + "/enroll", null).statusCode()).isEqualTo(200);
            assertThat(admin.get("/admin/courses/" + assigned + "/enrollments").body()).contains("Assigned course");
            assertThat(admin.get("/admin/courses/" + unrelated + "/enrollments").body()).isEqualTo("[]");
            String assignments = "/admin/courses/" + assigned + "/teachers/";
            assertThat(admin.put(assignments + studentId, Map.of("active", true)).statusCode()).isEqualTo(404);
            assertThat(admin.put(assignments + teacherId, Map.of("active", true)).statusCode()).isEqualTo(204);
            String token = mailToken(teacherEmail, "Activate your AI Buddy teacher account", null);
            assertThat(teacher.post(AUTH + "/activate-teacher", Map.of("token", token, "password", START_PASSWORD))
                    .statusCode()).isEqualTo(204);
            assertThat(teacher.login(teacherEmail, START_PASSWORD).statusCode()).isEqualTo(200);
            assertThat(teacher.get("/teacher/courses/" + assigned).statusCode()).isEqualTo(200);
            assertThat(teacher.get("/teacher/courses/" + unrelated + "/students").statusCode()).isEqualTo(404);
            assertThat(teacher.get("/teacher/courses/" + assigned + "/students").body()).contains(email);
            assertThat(teacher.get("/teacher/dashboard").body()).contains("Assigned course").doesNotContain("Unrelated course");
            assertThat(teacher.post("/student/courses/" + unrelated + "/enroll", null).statusCode()).isEqualTo(403);

            String dashboard = "/teacher/dashboard?timeZone=Asia%2FKolkata";
            assertThat(JSON.readTree(teacher.get(dashboard).body()).path("lecturesToday").asLong(-1)).isZero();
            assertThat(teacher.get("/teacher/dashboard?timeZone=Invalid").statusCode()).isEqualTo(400);
            ZoneId zone = ZoneId.of("Asia/Kolkata");
            LocalDate today = LocalDate.now(zone);
            Timestamp start = Timestamp.from(today.atStartOfDay(zone).toInstant());
            Timestamp end = Timestamp.from(today.plusDays(1).atStartOfDay(zone).toInstant());
            db.sql("""
                    INSERT INTO live_lectures (course_id,teacher_id,title,description,begins_at,duration_minutes,status)
                    VALUES (:course,:teacher,'First lecture today','',:start,45,'SCHEDULED'),
                           (:course,:teacher,'Cancelled lecture','',:start,45,'CANCELLED'),
                           (:course,:teacher,'First lecture tomorrow','',:end,45,'SCHEDULED'),
                           (:unrelated,:teacher,'Unassigned course lecture','',:start,45,'SCHEDULED')
                    """).param("course", assigned).param("unrelated", unrelated).param("teacher", teacherId)
                    .param("start", start).param("end", end).update();
            assertThat(JSON.readTree(teacher.get(dashboard).body()).path("lecturesToday").asLong(-1)).isEqualTo(1);

            assertThat(admin.put(assignments + teacherId, Map.of("active", false)).statusCode()).isEqualTo(204);
            assertThat(JSON.readTree(teacher.get(dashboard).body()).path("lecturesToday").asLong(-1)).isZero();
            assertThat(teacher.get("/teacher/courses/" + assigned + "/students").statusCode()).isEqualTo(404);
            assertThat(teacher.get("/teacher/courses").body()).isEqualTo("[]");
        }
    }

    private static String uniqueCode() {
        return "IT-" + UUID.randomUUID().toString().substring(0, 12).toUpperCase(java.util.Locale.ROOT);
    }

    @Test
    void sharedCourseShowsOnlyTheTeachersOwnSchedule() {
        try (var admin = new Client(); var first = new Client(); var firstStudent = new Client();
             var second = new Client(); var secondStudent = new Client()) {
            var firstCourse = learningFixture(admin, first, firstStudent);
            learningFixture(admin, second, secondStudent);
            long secondId = JSON.readTree(second.get("/teacher/session").body()).path("id").asLong();
            long course = firstCourse.course();
            String path = "/teacher/courses/" + course + "/live";
            assertThat(admin.put("/admin/courses/" + course + "/teachers/" + secondId, Map.of("active", true)).statusCode())
                    .isEqualTo(204);
            var schedule = Map.of("title", "First teacher lecture", "description", "", "beginsAt",
                    Instant.now().plusSeconds(600).toString(), "durationMinutes", 45,
                    "manualJoinUrl", "https://meet.google.com/abc-defg-hij");
            var created = first.post(path, schedule);
            assertThat(created.statusCode()).isEqualTo(200);
            long lecture = JSON.readTree(created.body()).path("id").asLong();
            assertThat(first.get("/teacher/live/lectures").body()).contains("First teacher lecture", "Course workflow");
            assertThat(second.get("/teacher/live/lectures").body()).doesNotContain("First teacher lecture");
            assertThat(second.get(path).body()).isEqualTo("[]");
            assertThat(second.get(path + "/" + lecture).statusCode()).isEqualTo(404);
            assertThat(first.get(path + "/" + lecture).statusCode()).isEqualTo(200);
            assertThat(firstStudent.get("/student/courses/" + course + "/live").body()).contains("First teacher lecture");
            assertThat(admin.get("/admin/courses/" + course + "/live").body()).contains("First teacher lecture");
        }
    }

    @Test
    void gradebookAveragesEachScoredAssessmentEquallyAndSeparatesAttendanceFromVideoCompletion() {
        try (var admin=new Client(); var teacher=new Client(); var student=new Client()) {
            var fixture=learningFixture(admin,teacher,student);
            long course=fixture.course(), learner=fixture.student();
            String teacherBook="/teacher/courses/"+course+"/gradebook";
            var blank=JSON.readTree(teacher.get(teacherBook).body()).get(0);
            assertThat(blank.path("assignmentAveragePercent").isNull()).isTrue();
            assertThat(blank.path("quizAveragePercent").isNull()).isTrue();
            assertThat(blank.path("liveAttendancePercent").isNull()).isTrue();
            assertThat(blank.path("videoCompletionPercent").isNull()).isTrue();

            db.sql("""
                    INSERT INTO assignments(course_id,title,instructions,due_at,max_marks,allow_resubmission,published_at,assessment_kind)
                    VALUES (?,'Small task','Fixture',NOW(),10,TRUE,NOW(),'ASSIGNMENT'),
                           (?,'Large task','Fixture',NOW(),100,TRUE,NOW(),'ASSIGNMENT'),
                           (?,'Pending task','Fixture',NOW(),30,TRUE,NOW(),'ASSIGNMENT'),
                           (?,'Manual quiz','Fixture',NOW(),10,TRUE,NOW(),'QUIZ')
                    """).params(course,course,course,course).update();
            db.sql("""
                    INSERT INTO assignment_submissions(assignment_id,student_id,number,marks,released_at)
                    SELECT id,?,1,CASE title WHEN 'Small task' THEN 10 WHEN 'Large task' THEN 50 ELSE 10 END,
                        IF(title='Pending task',NULL,NOW())
                    FROM assignments WHERE course_id=?
                    """).params(learner,course).update();
            db.sql("""
                    INSERT INTO quizzes(course_id,title,duration_minutes,max_attempts,opens_at,closes_at,questions,published_at,max_points)
                    VALUES (?,'Online quiz',30,3,NOW(),NOW(),'[]',NOW(),100)
                    """).param(course).update();
            db.sql("""
                    INSERT INTO quiz_attempts(quiz_id,student_id,number,deadline,submitted_at,score)
                    SELECT q.id,?,n.number,NOW(),NOW(),n.score FROM quizzes q
                    CROSS JOIN (SELECT 1 AS number,50 AS score UNION ALL SELECT 2,20) n WHERE q.course_id=?
                    """).params(learner,course).update();
            db.sql("""
                    INSERT INTO lessons(course_id,title,description,published_at)
                    VALUES (?,'First video','Fixture',NOW()),(?,'Second video','Fixture',NOW()),(?,'Draft','Fixture',NULL)
                    """).params(course,course,course).update();
            db.sql("""
                    INSERT INTO lesson_progress(lesson_id,student_id,position_seconds,completed_at)
                    SELECT id,?,5,NOW() FROM lessons WHERE course_id=? AND title='First video'
                    """).params(learner,course).update();
            db.sql("""
                    INSERT INTO live_lectures(course_id,teacher_id,title,description,begins_at,duration_minutes,status)
                    SELECT t.course_id,t.teacher_id,n.title,'Fixture',NOW(),30,n.status FROM teacher_courses t
                    CROSS JOIN (SELECT 'Present' AS title,'ENDED' AS status UNION ALL SELECT 'Unmarked','ENDED'
                        UNION ALL SELECT 'Cancelled','CANCELLED') n WHERE t.course_id=?
                    """).param(course).update();
            db.sql("""
                    INSERT INTO attendance_records(lecture_id,student_id,status)
                    SELECT id,?,CASE title WHEN 'Present' THEN 'PRESENT' WHEN 'Cancelled' THEN 'ABSENT' ELSE 'UNMARKED' END
                    FROM live_lectures WHERE course_id=?
                    """).params(learner,course).update();

            var teacherResponse=teacher.get(teacherBook);
            assertThat(teacherResponse.statusCode()).isEqualTo(200);
            var row=JSON.readTree(teacherResponse.body()).get(0);
            assertThat(row.path("assignmentAveragePercent").asDouble()).isEqualTo(75);
            assertThat(row.path("quizAveragePercent").asDouble()).isEqualTo(75);
            assertThat(row.path("liveAttendancePercent").asDouble()).isEqualTo(100);
            assertThat(row.path("videoCompletionPercent").asDouble()).isEqualTo(50);
            assertThat(row.path("assignmentMarks").asInt()).isEqualTo(60);
            assertThat(row.path("assignmentMax").asInt()).isEqualTo(140);
            assertThat(admin.get("/admin/courses/"+course+"/gradebook").body()).isEqualTo(teacherResponse.body());
            assertThat(teacher.get(teacherBook+".csv").body()).contains(",75.00,75.00,100.00,50.00");
            assertThat(student.get(teacherBook).statusCode()).isEqualTo(403);
        }
    }

    private record LearningFixture(long course, long student) {}

    private LearningFixture learningFixture(Client admin, Client teacher, Client student) {
        assertThat(admin.login(adminEmail, START_PASSWORD).statusCode()).isEqualTo(200);
        long id = createCourse(admin, courseInput(uniqueCode(), "Course workflow", "PUBLISHED", true));
        String teacherEmail = uniqueEmail();
        var invitation = admin.post("/admin/teachers", inviteData(teacherEmail));
        assertThat(invitation.statusCode()).isEqualTo(201);
        long teacherId = JSON.readTree(invitation.body()).path("id").asLong();
        assertThat(admin.put("/admin/courses/" + id + "/teachers/" + teacherId, Map.of("active", true)).statusCode())
                .isEqualTo(204);
        assertThat(teacher.post(AUTH + "/activate-teacher", Map.of("token",
                mailToken(teacherEmail, "Activate your AI Buddy teacher account", null), "password", START_PASSWORD))
                .statusCode()).isEqualTo(204);
        assertThat(teacher.login(teacherEmail, START_PASSWORD).statusCode()).isEqualTo(200);
        String studentEmail = uniqueEmail();
        activateStudent(student, studentEmail);
        var login = student.login(studentEmail, START_PASSWORD);
        assertThat(login.statusCode()).isEqualTo(200);
        long studentId = JSON.readTree(login.body()).path("id").asLong();
        assertThat(student.post("/student/courses/" + id + "/enroll", null).statusCode()).isEqualTo(200);
        return new LearningFixture(id, studentId);
    }

    @Test
    void lessonsRemainPrivateUntilReadyAndAttendancePublishesAtomically() throws Exception {
        try (var admin = new Client(); var teacher = new Client(); var student = new Client();
             var stranger = new Client()) {
            var fixture = learningFixture(admin, teacher, student);
            String t = "/teacher/courses/" + fixture.course();
            String s = "/student/courses/" + fixture.course();
            var saved = teacher.post(t + "/lessons", Map.of("title", "Review draft", "description", "Private"));
            assertThat(saved.statusCode()).isEqualTo(200);
            long lesson = JSON.readTree(saved.body()).path("id").asLong();
            assertThat(student.get(s + "/lessons").body()).isEqualTo("[]");
            assertThat(student.get(s + "/lessons/" + lesson + "/playback").statusCode()).isEqualTo(404);
            assertThat(teacher.post(t + "/lessons/" + lesson + "/publish", null).statusCode()).isEqualTo(409);
            assertThat(teacher.post(t + "/lessons/" + lesson + "/uploads", Map.of("contentType", "text/html", "size", 200))
                    .statusCode()).isEqualTo(400);
            byte[] testBytes = "upload-fixture".getBytes(StandardCharsets.UTF_8);
            String uploads = t + "/lessons/" + lesson + "/uploads";
            var grantResponse = teacher.post(uploads, Map.of("contentType", "video/mp4", "size", testBytes.length));
            assertThat(grantResponse.statusCode()).isEqualTo(200);
            var grant = JSON.readTree(grantResponse.body());
            long uploadId = grant.path("id").asLong();
            String signed = grant.path("url").asString();
            try (var http = HttpClient.newHttpClient()) {
                assertThat(send(http,HttpRequest.newBuilder(URI.create(signed))
                        .header("Content-Type","video/mp4").PUT(HttpRequest.BodyPublishers.ofByteArray(testBytes)))
                        .statusCode()).isBetween(200,299);
                String anonymous = signed.substring(0,signed.indexOf('?'));
                assertThat(send(http,HttpRequest.newBuilder(URI.create(anonymous)).GET()).statusCode()).isEqualTo(403);
            }
            assertThat(teacher.post(uploads + "/" + uploadId + "/complete",null).body()).contains("QUEUED");
            assertThat(teacher.post(uploads + "/" + uploadId + "/complete",null).body()).contains("QUEUED");
            assertThat(teacher.post(t + "/lessons/" + lesson + "/publish",null).statusCode()).isEqualTo(409);

            assertThat(teacher.post(t + "/live", Map.of("title", "No link", "description", "",
                    "beginsAt", Instant.now().plusSeconds(180).toString(), "durationMinutes", 45)).statusCode()).isEqualTo(400);
            assertThat(teacher.post(t + "/live", Map.of("title", "Spoofed link", "description", "",
                    "beginsAt", Instant.now().plusSeconds(180).toString(), "durationMinutes", 45,
                    "manualJoinUrl", "https://meet.google.com.example.invalid/abc-defg-hij")).statusCode()).isEqualTo(400);
            var meeting = teacher.post(t + "/live", Map.of("title", "Manual lecture", "description", "",
                    "beginsAt", Instant.now().plusSeconds(180).toString(), "durationMinutes", 45,
                    "createInZoom", false, "cloudRecording", false, "manualJoinUrl", "https://zoom.us/j/123456789"));
            assertThat(meeting.statusCode()).isEqualTo(200);
            long lecture = JSON.readTree(meeting.body()).path("id").asLong();
            assertThat(lecture).isPositive();
            db.sql("""
                    INSERT INTO live_lectures (course_id,teacher_id,title,description,begins_at,duration_minutes,status)
                    SELECT course_id,teacher_id,'Expired fixture','',TIMESTAMPADD(MINUTE,-90,CURRENT_TIMESTAMP(6)),45,'SCHEDULED'
                    FROM live_lectures WHERE id=?
                    """).param(lecture).update();
            db.sql("""
                    INSERT INTO live_lectures (course_id,teacher_id,title,description,begins_at,duration_minutes,status)
                    SELECT course_id,teacher_id,'Cancelled fixture','',CURRENT_TIMESTAMP(6),45,'CANCELLED'
                    FROM live_lectures WHERE id=?
                    """).param(lecture).update();
            db.sql("""
                    INSERT INTO live_lectures (course_id,teacher_id,title,description,begins_at,duration_minutes,status)
                    SELECT course_id,teacher_id,'Started fixture','',TIMESTAMPADD(MINUTE,-1,CURRENT_TIMESTAMP(6)),45,'ACTIVE'
                    FROM live_lectures WHERE id=?
                    UNION ALL
                    SELECT course_id,teacher_id,'Second upcoming fixture','',TIMESTAMPADD(MINUTE,60,CURRENT_TIMESTAMP(6)),45,'SCHEDULED'
                    FROM live_lectures WHERE id=?
                    """).params(lecture, lecture).update();
            var dashboard = JSON.readTree(student.get("/student/dashboard").body());
            assertThat(dashboard.path("upcomingLectures").size()).isEqualTo(2);
            assertThat(dashboard.path("upcomingLectures").get(1).path("title").asString()).isEqualTo("Second upcoming fixture");
            var home = dashboard.path("upcomingLecture");
            assertThat(home.path("title").asString()).isEqualTo("Manual lecture");
            assertThat(home.path("courseId").asLong()).isEqualTo(fixture.course());
            assertThat(home.has("joinUrl")).isFalse();
            assertThat(student.get(s + "/live/" + lecture + "/join").body()).contains("/j/123456789");
            assertThat(student.post(t + "/live/" + lecture + "/host", null).statusCode()).isEqualTo(403);
            assertThat(teacher.post(t + "/live/" + lecture + "/host", null).body()).contains("/j/123456789");
            assertThat(student.get("/student/attendance/lectures").body()).contains("Manual lecture");
            assertThat(teacher.post(t + "/live/" + lecture + "/recordings", Map.of("title", "Manual recording"))
                    .statusCode()).isEqualTo(200);
            assertThat(student.get(s + "/live/" + lecture + "/recordings").body()).isEqualTo("[]");
            assertThat(teacher.get(t + "/lecture-videos").body()).contains("Manual recording");
            assertThat(student.get(s + "/lecture-videos").body()).isEqualTo("[]");
            assertThat(admin.get("/admin/courses/" + fixture.course() + "/lecture-videos").body()).isEqualTo("[]");

            String otherEmail = uniqueEmail();
            activateStudent(stranger, otherEmail);
            assertThat(stranger.login(otherEmail, START_PASSWORD).statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(stranger.get("/student/dashboard").body()).path("upcomingLecture").isNull()).isTrue();
            assertThat(stranger.get(s + "/live/" + lecture + "/join").statusCode()).isEqualTo(404);
            assertThat(stranger.post(s + "/enroll", null).statusCode()).isEqualTo(200);

            String path = t + "/live/" + lecture + "/attendance";
            var staged = teacher.file(path + "/imports", "attendance.xlsx", attendanceFile(fixture.student()));
            assertThat(staged.statusCode()).isEqualTo(200);
            var preview = JSON.readTree(staged.body());
            long id = preview.path("id").asLong();
            assertThat(preview.path("rows").size()).isEqualTo(2);
            assertThat(student.get(s + "/live/" + lecture + "/attendance").body()).contains("UNMARKED");
            String review = path + "/imports/" + id;
            assertThat(teacher.post(review + "/publish", Map.of("version",0)).statusCode()).isEqualTo(409);
            assertThat(student.get("/notifications").body()).doesNotContain("Attendance updated");
            assertThat(teacher.put(review + "/rows/3/exclude", Map.of("version",0)).statusCode()).isEqualTo(200);
            assertThat(teacher.post(review + "/publish", Map.of("version",0)).statusCode()).isEqualTo(409);
            var stream=student.http.send(student.uri(s+"/live/"+lecture+"/attendance/events")
                            .header("Accept","text/event-stream").timeout(Duration.ofSeconds(8)).GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            assertThat(stream.statusCode()).isEqualTo(200);
            var eventReader=Executors.newSingleThreadExecutor();
            try (var reader=new BufferedReader(new InputStreamReader(stream.body(),StandardCharsets.UTF_8))) {
                assertThat(teacher.post(review + "/publish", Map.of("version",1)).statusCode()).isEqualTo(200);
                var received=eventReader.submit(()->reader.lines().anyMatch(line->
                        line.equals("event:attendance-published") || line.equals("event: attendance-published")));
                assertThat(received.get(12,TimeUnit.SECONDS)).isTrue();
            } finally {
                eventReader.shutdownNow();
            }
            assertThat(teacher.post(review + "/publish", Map.of("version",1)).statusCode()).isEqualTo(200);
            assertThat(student.get(s + "/live/" + lecture + "/attendance").body()).contains("PRESENT").doesNotContain("UNMARKED");
            assertThat(stranger.get(s + "/live/" + lecture + "/attendance").body()).contains("UNMARKED");
            var learnerProgress=JSON.readTree(student.get(s + "/progress").body());
            assertThat(learnerProgress.path("present").asLong()).isEqualTo(1);
            assertThat(learnerProgress.path("absent").asLong()).isZero();
            var dashboardMetrics=JSON.readTree(student.get("/student/dashboard").body()).path("studentMetrics");
            assertThat(dashboardMetrics.path("present").asLong()).isEqualTo(1);
            var attendanceAnalysis = JSON.readTree(teacher.get(t + "/analytics?student=" + fixture.student()).body())
                    .path("metrics");
            assertThat(attendanceAnalysis.path("present").asLong()).isEqualTo(1);
            assertThat(JSON.readTree(stranger.get("/student/dashboard").body())
                    .path("studentMetrics").path("present").asLong()).isZero();
            assertThat(JSON.readTree(stranger.get(s + "/progress").body()).path("present").asLong()).isZero();
            var attendanceNotice=JSON.readTree(student.get("/notifications").body()).get(0);
            assertThat(attendanceNotice.path("label").asString()).isEqualTo("Attendance updated");
            assertThat(attendanceNotice.path("detail").asString()).contains("PRESENT");
            assertThat(attendanceNotice.path("target").asString()).isEqualTo(s + "/live/" + lecture + "/attendance");
            assertThat(stranger.get("/notifications").body()).doesNotContain("Attendance updated");
            assertThat(db.sql("SELECT COUNT(*) FROM attendance_records WHERE lecture_id=?").param(lecture)
                    .query(Integer.class).single()).isEqualTo(1);
            String correction=s + "/live/" + lecture + "/attendance/corrections";
            assertThat(student.post(correction,Map.of("status","ABSENT","reason","Fictional correction")).statusCode())
                    .isEqualTo(204);
            long correctionId=JSON.readTree(student.get(correction).body()).get(0).path("id").asLong();
            assertThat(teacher.post(path + "/corrections/" + correctionId + "/decision",
                    Map.of("approved",true,"note","Fictional review")).statusCode()).isEqualTo(204);
            var reconnected=student.http.send(student.uri(s+"/live/"+lecture+"/attendance/events")
                            .header("Accept","text/event-stream").timeout(Duration.ofSeconds(8)).GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            try (var responseBody=reconnected.body()) {
                assertThat(reconnected.statusCode()).isEqualTo(200);
                assertThat(responseBody.read()).isNotEqualTo(-1);
                assertThat(student.get(s + "/live/" + lecture + "/attendance").body()).contains("ABSENT");
            }
            assertThat(student.get("/notifications").body()).contains("Attendance correction approved");
            var corrected=JSON.readTree(student.get("/student/dashboard").body()).path("studentMetrics");
            assertThat(corrected.path("present").asLong()).isZero();
            assertThat(corrected.path("absent").asLong()).isEqualTo(1);
            assertThat(teacher.get(path + "/manual?q=Test").body()).contains("Test Student");
            var recorded = teacher.post(path + "/manual", Map.of("marks",
                    List.of(Map.of("studentId", fixture.student(), "status", "PRESENT"))));
            assertThat(recorded.statusCode()).isEqualTo(200);
            long manualId = JSON.readTree(recorded.body()).path("id").asLong();
            assertThat(student.get(s + "/live/" + lecture + "/attendance").body()).contains("ABSENT");
            assertThat(teacher.post(path + "/imports/" + manualId + "/publish", Map.of("version", 0))
                    .statusCode()).isEqualTo(200);
            assertThat(student.get(s + "/live/" + lecture + "/attendance").body()).contains("PRESENT");
            assertThat(stranger.get(s + "/live/" + lecture + "/attendance").body()).contains("UNMARKED");

            String lessonPath = t + "/lessons/" + lesson;
            assertThat(student.mutation("DELETE", lessonPath, null).statusCode()).isEqualTo(403);
            long otherCourse = createCourse(admin, courseInput(uniqueCode(), "Unassigned", "PUBLISHED", true));
            assertThat(teacher.mutation("DELETE", "/teacher/courses/" + otherCourse + "/lessons/" + lesson, null)
                    .statusCode()).isEqualTo(404);
            // Model the published state in this fixture without running a video transcode.
            db.sql("UPDATE lessons SET published_at=CURRENT_TIMESTAMP(6) WHERE id=?").param(lesson).update();
            assertThat(student.put(s + "/lessons/" + lesson + "/progress", Map.of("seconds",1,"completed",true))
                    .statusCode()).isEqualTo(200);
            var completionMetrics=JSON.readTree(student.get("/student/dashboard").body()).path("studentMetrics");
            assertThat(completionMetrics.path("lessonsCompleted").asLong()).isEqualTo(1);
            var week=completionMetrics.path("weeklyActivity");
            assertThat(week.size()).isEqualTo(7);
            assertThat(week.findValues("lessonsCompleted")).extracting(node -> node.asLong()).containsExactlyInAnyOrder(
                    1L, 0L, 0L, 0L, 0L, 0L, 0L);
            assertThat(JSON.readTree(stranger.get("/student/dashboard").body()).path("studentMetrics")
                    .path("weeklyActivity").findValues("lessonsCompleted"))
                    .extracting(node -> node.asLong()).containsOnly(0L);
            assertThat(teacher.mutation("DELETE", lessonPath, null).statusCode()).isEqualTo(204);
            assertThat(teacher.get(lessonPath).statusCode()).isEqualTo(404);
            assertThat(student.get(s + "/lessons").body()).isEqualTo("[]");
            assertThat(student.get(s + "/lessons/" + lesson + "/playback").statusCode()).isEqualTo(404);
            assertThat(student.get(s + "/progress").body()).contains("\"lessons\":0","\"completed\":0");
            assertThat(JSON.readTree(student.get("/student/dashboard").body())
                    .path("studentMetrics").path("lessonsCompleted").asLong()).isZero();
            assertThat(db.sql("SELECT COUNT(*) FROM lesson_progress WHERE lesson_id=?").param(lesson)
                    .query(Integer.class).single()).isEqualTo(1);
            assertThat(db.sql("SELECT failure_code FROM media_uploads WHERE id=?").param(uploadId)
                    .query(String.class).single()).isEqualTo("LESSON_REMOVED");
        }
    }

    @Test
    void signedZoomWebhookRejectsStaleSignaturesAndDeduplicatesEvents() throws Exception {
        var current=Instant.now();
        String body=JSON.writeValueAsString(Map.of("event","recording.completed","event_ts",current.toEpochMilli(),
                "payload",Map.of("object",Map.of("id","987654321","uuid","fixture-recording"))));
        try (var http=HttpClient.newHttpClient()) {
            assertThat(zoomEvent(http,body,current.minusSeconds(600),true).statusCode()).isEqualTo(401);
            assertThat(zoomEvent(http,body,current,false).statusCode()).isEqualTo(401);
            assertThat(zoomEvent(http,body,current,true).body()).contains("accepted");
            assertThat(zoomEvent(http,body,current,true).body()).contains("duplicate");
            assertThat(db.sql("SELECT COUNT(*) FROM zoom_event_inbox WHERE meeting_uuid=?")
                    .param("fixture-recording").query(Integer.class).single()).isEqualTo(1);
        }
    }

    private HttpResponse<String> zoomEvent(HttpClient client,String body,Instant sent,boolean valid) throws Exception {
        String timestamp=Long.toString(sent.getEpochSecond());
        Mac mac=Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(ZOOM_FIXTURE_KEY.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
        String signature=valid ? HexFormat.of().formatHex(mac.doFinal(("v0:"+timestamp+":"+body)
                .getBytes(StandardCharsets.UTF_8))) : "b".repeat(64);
        return send(client,HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/api/v1/webhooks/zoom"))
                .header("Content-Type","application/json").header("x-zm-request-timestamp",timestamp)
                .header("x-zm-signature","v0="+signature).POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    @Test
    void quizFilesAndFormsUseScopedManualGrading() throws IOException {
        try (var admin = new Client(); var teacher = new Client(); var student = new Client()) {
            var fixture = learningFixture(admin,teacher,student);
            String teacherPath = "/teacher/courses/" + fixture.course();
            String studentPath = "/student/courses/" + fixture.course();
            String adminPath = "/admin/courses/" + fixture.course();
            var draft = new java.util.HashMap<String, Object>(Map.of("title", "Manual quiz", "instructions", "Answer the questions",
                    "kind", "QUIZ", "dueAt", Instant.now().plusSeconds(600).toString(), "maxMarks", 20));
            byte[] pdf;
            try (var doc = new PDDocument(); var output = new ByteArrayOutputStream()) {
                doc.addPage(new PDPage());
                doc.save(output);
                pdf = output.toByteArray();
            }
            var created = teacher.multipart(teacherPath + "/assignments", Map.of("draft", JSON.writeValueAsString(draft)),
                    "file", "questions.pdf", pdf);
            assertThat(created.statusCode()).isEqualTo(200);
            long uploadedQuiz = JSON.readTree(created.body()).path("id").asLong();
            String teacherQuiz = teacherPath + "/assignments/" + uploadedQuiz;
            String studentQuiz = studentPath + "/assignments/" + uploadedQuiz;
            assertThat(student.get(studentQuiz + "/attachment").statusCode()).isEqualTo(404);
            assertThat(teacher.post(teacherQuiz + "/publish", null).statusCode()).isEqualTo(200);
            assertThat(student.get(studentQuiz + "/attachment").body()).contains("X-Amz-Signature");
            assertThat(student.post(studentQuiz + "/confirm-form", null).statusCode()).isEqualTo(409);
            assertThat(student.file(studentQuiz + "/submissions", "answer.pdf", pdf).body()).contains("\"hasFile\":true");

            draft.put("title", "Forms quiz");
            draft.put("formUrl", "https://docs.google.com.example.invalid/forms/d/e/example/viewform");
            assertThat(teacher.post(teacherPath + "/assignments", draft).statusCode()).isEqualTo(400);
            draft.put("formUrl", "https://docs.google.com/forms/d/e/example/viewform");
            long forms = JSON.readTree(teacher.post(teacherPath + "/assignments", draft).body()).path("id").asLong();
            String teacherForm = teacherPath + "/assignments/" + forms;
            String studentForm = studentPath + "/assignments/" + forms;
            assertThat(teacher.post(teacherForm + "/publish", null).statusCode()).isEqualTo(200);
            assertThat(student.get(studentPath + "/assignments").body()).contains("Forms quiz", "viewform");
            assertThat(student.file(studentForm + "/submissions", "answer.pdf", pdf).statusCode()).isEqualTo(409);
            var submitted = student.post(studentForm + "/confirm-form", null);
            assertThat(submitted.statusCode()).isEqualTo(200);
            var row = JSON.readTree(submitted.body()).get(0);
            assertThat(row.path("hasFile").asBoolean()).isFalse();
            String submission = "/submissions/" + row.path("id").asLong();
            assertThat(student.get(studentForm + submission + "/download").statusCode()).isEqualTo(404);
            assertThat(teacher.put(teacherForm + submission + "/grade", Map.of("marks", 16, "feedback", "Checked in Forms"))
                    .statusCode()).isEqualTo(204);
            assertThat(student.get(studentForm + "/submissions").body()).doesNotContain("Checked in Forms");
            assertThat(teacher.post(teacherForm + submission + "/release", null).statusCode()).isEqualTo(204);
            assertThat(student.get(studentForm + "/submissions").body()).contains("Checked in Forms");
            assertThat(student.get(studentPath + "/progress").body()).contains("\"quizzesSubmitted\":2");
            assertThat(admin.get(adminPath + "/gradebook").body()).contains("\"quizMarks\":16", "\"quizMax\":40");
        }
    }

    @Test
    void quizAnswersArePrivateAndAttemptsAreScoredByTheServer() throws IOException, InterruptedException {
        try (var admin = new Client(); var teacher = new Client(); var student = new Client()) {
            var fixture = learningFixture(admin,teacher,student);
            String t = "/teacher/courses/" + fixture.course();
            String s = "/student/courses/" + fixture.course();
            var created = teacher.post(t + "/quizzes", Map.of("title","Practice",
                    "durationMinutes",5,"maxAttempts",1,"questions",
                    List.of(Map.of("prompt","Choose option B","options",List.of("A","B"),"correct",1,"points",5),
                            Map.of("prompt","Legacy default points","options",List.of("A","B"),"correct",0))));
            assertThat(created.statusCode()).isEqualTo(200);
            long id = JSON.readTree(created.body()).path("id").asLong();
            assertThat(student.get(s + "/quizzes").body()).isEqualTo("[]");
            assertThat(student.get("/notifications").body()).isEqualTo("[]");
            assertThat(student.post(s + "/quizzes/" + id + "/attempts",null).statusCode()).isEqualTo(404);
            assertThat(teacher.post(t + "/quizzes/" + id + "/publish",null).statusCode()).isEqualTo(200);
            assertThat(teacher.post(t + "/quizzes/" + id + "/publish",null).statusCode()).isEqualTo(200);
            var quizNotices=JSON.readTree(student.get("/notifications").body());
            assertThat(quizNotices.size()).isEqualTo(1);
            assertThat(quizNotices.get(0).path("detail").asString()).isEqualTo("Practice");
            var details=JSON.readTree(student.get(s + "/quizzes/" + id).body());
            assertThat(details.path("quiz").path("durationMinutes").asInt()).isEqualTo(5);
            assertThat(details.path("attemptsUsed").asInt()).isZero();
            var started = student.post(s + "/quizzes/" + id + "/attempts",null);
            assertThat(started.statusCode()).isEqualTo(200);
            assertThat(started.body()).doesNotContain("\"correct\"");
            long attempt = JSON.readTree(started.body()).path("id").asLong();
            var timing=JSON.readTree(started.body());
            assertThat(Duration.between(Instant.parse(timing.path("startedAt").asString()),
                    Instant.parse(timing.path("deadline").asString()))).isEqualTo(Duration.ofMinutes(5));
            assertThat(teacher.put(t + "/quizzes/" + id + "/duration",
                    Map.of("version",1,"durationMinutes",30)).statusCode()).isEqualTo(204);
            assertThat(JSON.readTree(student.post(s + "/quizzes/" + id + "/attempts",null).body()).path("id").asLong())
                    .isEqualTo(attempt);
            String path = s + "/attempts/" + attempt;
            assertThat(Instant.parse(JSON.readTree(student.get(path).body()).path("deadline").asString()))
                    .isCloseTo(Instant.parse(timing.path("deadline").asString()),org.assertj.core.api.Assertions.within(1,
                            java.time.temporal.ChronoUnit.MICROS));
            assertThat(student.put(path + "/answers", Map.of("question",0,"option",8)).statusCode()).isEqualTo(400);
            assertThat(student.put(path + "/answers", Map.of("question",0,"option",1)).statusCode()).isEqualTo(200);
            var result = student.post(path + "/submit",null);
            var quizProgress=JSON.readTree(student.get(s + "/progress").body());
            assertThat(quizProgress.path("quizzes").asLong()).isEqualTo(1);
            assertThat(quizProgress.path("quizzesSubmitted").asLong()).isEqualTo(1);
            assertThat(result.statusCode()).isEqualTo(200);
            assertThat(result.body()).contains("\"score\":5","\"total\":6","\"submitted\":true").doesNotContain("\"correct\"");
            assertThat(student.post(path + "/submit",null).body()).contains("\"score\":5");
            assertThat(student.post(s + "/quizzes/" + id + "/attempts",null).statusCode()).isEqualTo(409);

            var assignment=teacher.post(t + "/assignments",Map.of("title","Written assignment","instructions","Submit PDF",
                    "dueAt",Instant.now().plusSeconds(300).toString(),"maxMarks",20,"allowResubmission",false));
            assertThat(assignment.statusCode()).isEqualTo(200);
            long work=JSON.readTree(assignment.body()).path("id").asLong();
            String teacherWork=t+"/assignments/"+work;
            String studentWork=s+"/assignments/"+work;
            assertThat(student.get(s+"/assignments").body()).isEqualTo("[]");
            assertThat(teacher.post(teacherWork+"/publish",null).statusCode()).isEqualTo(200);
            assertThat(student.get("/notifications").body()).contains("New assignment","Written assignment");
            byte[] pdf;
            try (var doc=new PDDocument(); var output=new ByteArrayOutputStream()) {
                doc.addPage(new PDPage());
                doc.save(output);
                pdf=output.toByteArray();
            }
            var uploaded=student.file(studentWork+"/submissions","fixture.pdf",pdf);
            assertThat(uploaded.statusCode()).isEqualTo(200);
            long submission=JSON.readTree(uploaded.body()).get(0).path("id").asLong();
            assertThat(student.file(studentWork+"/submissions","fixture.pdf",pdf).statusCode()).isEqualTo(409);
            String marking=teacherWork+"/submissions/"+submission;
            assertThat(teacher.put(marking+"/grade",Map.of("marks",21,"feedback","Out of bounds")).statusCode()).isEqualTo(400);
            assertThat(teacher.put(marking+"/grade",Map.of("marks",18,"feedback","Reviewed draft")).statusCode()).isEqualTo(204);
            var beforeRelease = JSON.readTree(teacher.get(t + "/analytics").body()).path("metrics");
            assertThat(beforeRelease.path("submittedAssignments").asLong()).isEqualTo(1);
            assertThat(beforeRelease.path("averageAssignmentPercent").isNull()).isTrue();
            assertThat(student.get(studentWork+"/submissions").body()).doesNotContain("Reviewed draft");
            assertThat(student.get("/notifications").body()).doesNotContain("Assignment feedback released","Reviewed draft");
            assertThat(teacher.post(marking+"/release",null).statusCode()).isEqualTo(204);
            assertThat(student.get("/notifications").body()).contains("Assignment feedback released")
                    .doesNotContain("Reviewed draft");
            assertThat(student.get(studentWork+"/submissions").body()).contains("Reviewed draft","\"marks\":18");
            assertThat(teacher.get(t+"/gradebook").body()).contains("\"assignmentMarks\":18","\"quizMarks\":5","\"quizMax\":6");

            String managed="/admin/courses/"+fixture.course();
            var analysis = JSON.readTree(admin.get(managed + "/analytics?student=" + fixture.student()).body()).path("metrics");
            assertThat(analysis.path("averageAssignmentPercent").asDouble()).isEqualTo(90);
            assertThat(analysis.path("averageQuizPercent").asDouble()).isBetween(83.3, 83.4);
            assertThat(admin.put(managed+"/certificate-policy",Map.of("quizPassPercent",80)).statusCode()).isEqualTo(204);
            assertThat(admin.signCertificate(managed+"/certificates",Map.of("studentId",fixture.student())).statusCode()).isEqualTo(409);
            // The embedded media worker is not part of this academic policy test. Seed a published lesson fixture.
            var createdLesson=teacher.post(t+"/lessons",Map.of("title","Completion fixture","description","Test"));
            long fixtureLesson=JSON.readTree(createdLesson.body()).path("id").asLong();
            db.sql("UPDATE lessons SET published_at=CURRENT_TIMESTAMP(6) WHERE id=?").param(fixtureLesson).update();
            assertThat(student.put(s+"/lessons/"+fixtureLesson+"/progress",Map.of("seconds",1,"completed",true))
                    .statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(teacher.get(t + "/analytics").body()).path("metrics")
                    .path("completedLessons").asLong()).isEqualTo(1);
            var issued=admin.signCertificate(managed+"/certificates",Map.of("studentId",fixture.student()));
            assertThat(issued.statusCode()).isEqualTo(200);
            String certificate=JSON.readTree(issued.body()).path("id").asString();
            String certificateDownload="/student/certificates/"+certificate+"/download";
            var download=student.get(certificateDownload);
            assertThat(download.statusCode()).isEqualTo(200);
            assertCertificateArtwork(download.body(),certificate,true);
            assertCertificateArtwork(admin.get(managed+"/certificates/"+certificate+"/download").body(),certificate,true);
            assertCertificateArtwork(teacher.get(t+"/certificates/"+certificate+"/download").body(),certificate,true);
            assertThat(student.get(t+"/certificates/"+certificate+"/download").statusCode()).isEqualTo(403);
            // Old rows keep their issuance and verification data when their PDF is upgraded.
            db.sql("UPDATE certificates SET storage_key=? WHERE public_id=?")
                    .params("certificates/legacy-"+certificate+".pdf",certificate).update();
            try (var publicViewer=new Client()) {
                String verificationPath="/certificates/verify?id="+certificate;
                String originalVerification=publicViewer.get(verificationPath).body();
                assertThat(originalVerification).contains("\"revoked\":false")
                        .doesNotContain("Test Student");
                var upgraded=student.get(certificateDownload);
                assertThat(upgraded.statusCode()).isEqualTo(200);
                assertCertificateArtwork(upgraded.body(),certificate,false);
                assertCertificateArtwork(teacher.get(t+"/certificates/"+certificate+"/download").body(),certificate,false);
                assertThat(publicViewer.get(t+"/certificates/"+certificate+"/download").statusCode()).isEqualTo(401);
                assertThat(publicViewer.get(verificationPath).body()).isEqualTo(originalVerification);
                assertThat(admin.post(managed+"/certificates/"+certificate+"/revoke",null).statusCode()).isEqualTo(204);
                assertThat(publicViewer.get(verificationPath).statusCode()).isEqualTo(404);
                assertThat(student.get(certificateDownload).statusCode()).isEqualTo(404);
                assertThat(teacher.get(t+"/certificates/"+certificate+"/download").statusCode()).isEqualTo(404);

                assertThat(teacher.signCertificate(t+"/certificates",Map.of("studentId",fixture.student())).statusCode())
                        .isEqualTo(409);
                var replacementInput=Map.of("studentId",fixture.student(),"reissueOf",certificate);
                String saved="/teacher/certificates/signature";
                assertThat(teacher.multipart("PUT",saved,Map.of(),"signature","paper.png",signatureFixture()).statusCode()).isEqualTo(204);
                assertThat(teacher.get(saved+"/image").headers().firstValue("Cache-Control")).contains("no-store");
                assertThat(admin.get("/admin/certificates/signature").body()).contains("\"saved\":false");
                assertThat(student.get(saved+"/image").statusCode()).isEqualTo(403);
                var replacement=teacher.multipart(t+"/certificates",Map.of("certificate",JSON.writeValueAsString(
                        Map.of("studentId",fixture.student(),"reissueOf",certificate,"useSavedSignature",true))),null,null,null);
                assertThat(replacement.statusCode()).isEqualTo(200);
                var renewed=JSON.readTree(replacement.body());
                String renewedId=renewed.path("id").asString();
                assertThat(renewedId).isNotEqualTo(certificate);
                assertThat(renewed.path("replacesId").asString()).isEqualTo(certificate);
                assertThat(publicViewer.get("/certificates/verify?id="+renewedId).statusCode()).isEqualTo(200);
                assertThat(publicViewer.get(verificationPath).statusCode()).isEqualTo(404);
                assertThat(admin.signCertificate(managed+"/certificates",replacementInput).statusCode()).isEqualTo(409);
                assertCertificateArtwork(student.get("/student/certificates/"+renewedId+"/download").body(),renewedId,true);
                assertThat(teacher.delete(saved).statusCode()).isEqualTo(204);
                assertThat(teacher.get(saved+"/image").statusCode()).isEqualTo(404);
                assertCertificateArtwork(student.get("/student/certificates/"+renewedId+"/download").body(),renewedId,true);
                assertThat(student.get(s+"/certificates").body()).contains(certificate,renewedId,"\"revoked\":true");
                assertThat(admin.post(managed+"/certificates/"+renewedId+"/revoke",null).statusCode()).isEqualTo(204);
                assertThat(admin.signCertificate(managed+"/certificates",
                        Map.of("studentId",fixture.student(),"reissueOf",renewedId)).statusCode()).isEqualTo(200);
                assertThat(publicViewer.get("/certificates/verify?id="+renewedId).statusCode()).isEqualTo(404);
            }
            assertThat(student.get(certificateDownload).statusCode()).isEqualTo(404);
        }
    }

    private static byte[] signatureFixture() throws IOException {
        try (var output=new ByteArrayOutputStream()) {
            var image=new java.awt.image.BufferedImage(80,30,java.awt.image.BufferedImage.TYPE_INT_ARGB);
            var ink=image.createGraphics();
            try {
                ink.setColor(new java.awt.Color(224,218,205));
                ink.fillRect(0,0,80,30);
                ink.setColor(java.awt.Color.BLACK);
                ink.drawLine(8,23,56,8);
                ink.drawLine(21,18,73,22);
            } finally {
                ink.dispose();
            }
            javax.imageio.ImageIO.write(image,"PNG",output);
            return output.toByteArray();
        }
    }

    private void assertCertificateArtwork(String grant,String certificate,boolean signed) throws IOException, InterruptedException {
        var uri=URI.create(JSON.readTree(grant).path("url").asString());
        try (var client=HttpClient.newHttpClient()) {
            var response=client.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            assertThat(response.statusCode()).isEqualTo(200);
            try (var pdf=Loader.loadPDF(response.body())) {
                var page=pdf.getPage(0).getMediaBox();
                assertThat(page.getWidth()).isGreaterThan(page.getHeight());
                var resources=pdf.getPage(0).getResources();
                var pictures = new java.util.ArrayList<org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject>();
                for (var name : resources.getXObjectNames()) {
                    if (resources.getXObject(name) instanceof org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject image) {
                        pictures.add(image);
                    }
                }
                assertThat(pictures).hasSize(signed ? 2 : 1);
                if (signed) {
                    var image=pictures.stream().filter(picture -> picture.getWidth()==80).findFirst().orElseThrow();
                    assertThat(image.getWidth()).isEqualTo(80);
                    assertThat(image.getHeight()).isEqualTo(30);
                    assertThat(image.getImage().getRGB(0,0) >>> 24).isZero();
                    assertThat(image.getImage().getRGB(8,23) >>> 24).isEqualTo(255);
                }
                var link=(org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink) pdf.getPage(0).getAnnotations().getFirst();
                var action=(org.apache.pdfbox.pdmodel.interactive.action.PDActionURI) link.getAction();
                assertThat(action.getURI()).endsWith("/certificates/verify?id=" + certificate);
                assertThat(new PDFTextStripper().getText(pdf)).contains("AI Buddy","Certificate of Completion",
                        "Teacher signature","Date issued").doesNotContain(certificate);
            }
        }
    }

    @Test
    void courseCurriculumAndAttendanceWorkbookAreLimitedToAuthorizedRoles() throws IOException, InterruptedException {
        try (var admin = new Client(); var teacher = new Client(); var student = new Client();
             var guest = new Client(); var pdf = new PDDocument(); var pdfBytes = new ByteArrayOutputStream()) {
            var fixture = learningFixture(admin, teacher, student);
            long course = fixture.course();
            String adminCourse = "/admin/courses/" + course;
            String teacherCourse = "/teacher/courses/" + course;
            String studentCourse = "/student/courses/" + course;
            pdf.addPage(new PDPage());
            pdf.save(pdfBytes);
            var input = courseInput(uniqueCode(), "Course with curriculum", "PUBLISHED", true);
            var created = admin.multipart("/admin/courses", Map.of("course", JSON.writeValueAsString(input)),
                    "curriculum", "curriculum.pdf", pdfBytes.toByteArray());
            assertThat(created.statusCode()).isEqualTo(201);
            assertThat(created.body()).contains("\"hasCurriculum\":true");
            long createdId = JSON.readTree(created.body()).path("id").asLong();
            assertThat(student.get("/student/courses/" + createdId + "/curriculum").statusCode()).isEqualTo(404);
            assertThat(teacher.get("/teacher/courses/" + createdId + "/curriculum").statusCode()).isEqualTo(404);
            assertThat(guest.get("/admin/courses/" + createdId + "/curriculum").statusCode()).isEqualTo(401);
            String edit = JSON.writeValueAsString(Map.of("version", 0, "course", courseInput(uniqueCode(),
                    "Curriculum for enrolled learners", "PUBLISHED", true)));
            assertThat(admin.multipart("PUT", adminCourse, Map.of("edit", edit), "curriculum", "curriculum.pdf",
                    pdfBytes.toByteArray()).statusCode()).isEqualTo(200);
            assertThat(student.get(studentCourse + "/curriculum").statusCode()).isEqualTo(200);
            assertThat(teacher.get(teacherCourse + "/curriculum").statusCode()).isEqualTo(200);

            var lecture = teacher.post(teacherCourse + "/live", Map.of("title", "Attendance template", "description", "",
                    "beginsAt", Instant.now().plusSeconds(180).toString(), "durationMinutes", 30,
                    "manualJoinUrl", "https://zoom.us/j/123456789"));
            assertThat(lecture.statusCode()).isEqualTo(200);
            String attendance = "/live/" + JSON.readTree(lecture.body()).path("id").asLong() + "/attendance";
            String workbookPath = attendance + "/template.xlsx";
            assertThat(student.get(studentCourse + workbookPath).statusCode()).isEqualTo(404);
            assertThat(student.get(adminCourse + workbookPath).statusCode()).isEqualTo(403);
            assertThat(teacher.get(teacherCourse + workbookPath).statusCode()).isEqualTo(200);
            var download = admin.http.send(admin.uri(adminCourse + workbookPath).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            assertThat(download.statusCode()).isEqualTo(200);
            try (var workbook = new XSSFWorkbook(new java.io.ByteArrayInputStream(download.body()));
                 var upload = new ByteArrayOutputStream()) {
                var row = workbook.getSheetAt(0).getRow(1);
                assertThat(row.getCell(0).getStringCellValue()).endsWith("@example.invalid");
                assertThat(row.getCell(1).getStringCellValue()).isEqualTo("um");
                row.getCell(1).setCellValue("p");
                workbook.write(upload);
                var staged = admin.file(adminCourse + attendance + "/imports", "attendance.xlsx", upload.toByteArray());
                assertThat(staged.statusCode()).isEqualTo(200);
                long id = JSON.readTree(staged.body()).path("id").asLong();
                assertThat(admin.post(adminCourse + attendance + "/imports/" + id + "/publish",
                        Map.of("version", 0)).statusCode()).isEqualTo(200);
                assertThat(student.get(studentCourse + attendance).body()).contains("PRESENT").doesNotContain("@example.invalid");
                assertThat(teacher.get(teacherCourse + attendance).body()).contains("PRESENT", "@example.invalid");
            }
        }
    }

    private static byte[] attendanceFile(long student) throws IOException {
        try (var workbook = new XSSFWorkbook(); var output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("Attendance");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("student_id");
            header.createCell(1).setCellValue("status");
            var matched = sheet.createRow(1);
            matched.createCell(0).setCellValue(Long.toString(student));
            matched.createCell(1).setCellValue("Present");
            var invalid = sheet.createRow(2);
            invalid.createCell(0).setCellValue("unknown");
            invalid.createCell(1).setCellValue("Absent");
            workbook.write(output);
            return output.toByteArray();
        }
    }

    @Test
    void dashboardContactsAndSupportRespectRoleAndCourseScope() throws IOException {
        try (var admin = new Client(); var teacher = new Client(); var student = new Client(); var other = new Client()) {
            var fixture = learningFixture(admin, teacher, student);
            long course = fixture.course();
            long teacherId = JSON.readTree(teacher.get("/teacher/session").body()).path("id").asLong();
            String otherEmail = uniqueEmail();
            assertThat(admin.post("/admin/teachers", inviteData(otherEmail)).statusCode()).isEqualTo(201);
            assertThat(other.post(AUTH + "/activate-teacher", Map.of("token",
                    mailToken(otherEmail, "Activate your AI Buddy teacher account", null), "password", START_PASSWORD))
                    .statusCode()).isEqualTo(204);
            assertThat(other.login(otherEmail, START_PASSWORD).statusCode()).isEqualTo(200);
            var png = new ByteArrayOutputStream();
            javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(12, 12,
                    java.awt.image.BufferedImage.TYPE_INT_RGB), "PNG", png);
            assertThat(student.multipart(AUTH + "/profile", Map.of("name", "Course student"),
                    "photo", "avatar.png", png.toByteArray()).statusCode()).isEqualTo(200);
            long secondCourse = createCourse(admin, courseInput(uniqueCode(), "Shared second course", "PUBLISHED", true));
            assertThat(admin.put("/admin/courses/" + secondCourse + "/teachers/" + teacherId, Map.of("active", true))
                    .statusCode()).isEqualTo(204);
            assertThat(student.post("/student/courses/" + secondCourse + "/enroll", null).statusCode()).isEqualTo(200);
            var teachers = JSON.readTree(student.get("/student/dashboard/contacts").body());
            assertThat(teachers.size()).isEqualTo(1);
            assertThat(teachers.get(0).path("courseCount").asLong()).isEqualTo(2);
            assertThat(student.get("/student/people/" + teacherId).body()).contains("Course workflow", "Shared second course");
            assertThat(student.get("/student/people?q=Shared%20second").body()).contains("\"courseCount\":2");
            assertThat(admin.get("/admin/teachers/" + teacherId).body()).contains("\"courseCount\":2");
            assertThat(admin.get("/admin/students/" + fixture.student()).body()).contains("\"courseCount\":2");
            assertThat(other.get("/teacher/people/" + fixture.student()).statusCode()).isEqualTo(404);
            assertThat(admin.get("/admin/reports/enrollments?after=" + (secondCourse - 1)).body())
                    .contains("Shared second course", "\"students\":1");
            assertThat(student.get("/admin/reports/enrollments").statusCode()).isEqualTo(403);
            assertThat(student.get("/student/people?q=TEST%20Teacher").body()).contains("Test Teacher");
            assertThat(student.get("/student/people?q=unmatched").body()).isEqualTo("[]");
            assertThat(teacher.get("/teacher/people?q=Course%20student").body()).contains("Course student");
            assertThat(other.get("/teacher/people?q=Course%20student").body()).isEqualTo("[]");
            assertThat(admin.get("/admin/students?q=Course%20student").body()).contains("Course student");
            assertThat(admin.get("/admin/teachers?q=Test%20Teacher").body()).contains("Test Teacher");
            assertThat(teacher.get("/teacher/dashboard/contacts").body()).contains("Course student", "\"hasPhoto\":true");
            String teacherCourse = "/teacher/courses/" + course;
            String photo = teacherCourse + "/contact-photos/" + fixture.student();
            assertThat(teacher.get(photo).statusCode()).isEqualTo(200);
            assertThat(other.get(photo).statusCode()).isEqualTo(404);
            assertThat(other.get(teacherCourse + "/analytics").statusCode()).isEqualTo(404);
            assertThat(student.get(teacherCourse + "/analytics").statusCode()).isEqualTo(403);
            assertThat(admin.get("/admin/teachers/" + teacherId + "/workload").body()).contains("Course workflow");
            assertThat(admin.get("/admin/analytics").body()).contains("\"teaching\"");

            var request = Map.of("subject", "Course access help", "body", "Please check my course setup.");
            assertThat(teacher.postWithoutCsrf("/teacher/support", request).statusCode()).isEqualTo(403);
            assertThat(student.post("/teacher/support", request).statusCode()).isEqualTo(403);
            assertThat(teacher.post("/teacher/support", request).statusCode()).isEqualTo(204);
            assertThat(other.get("/teacher/support").body()).isEqualTo("[]");
            assertThat(other.get("/admin/support").statusCode()).isEqualTo(403);
            var inbox = JSON.readTree(admin.get("/admin/support").body());
            long ticket = inbox.get(0).path("id").asLong();
            assertThat(inbox.get(0).path("subject").asString()).isEqualTo("Course access help");
            String reply = "/admin/support/" + ticket + "/reply";
            var answer = Map.of("body", "We reviewed the course assignment.");
            assertThat(admin.post(reply, answer).statusCode()).isEqualTo(204);
            assertThat(admin.post(reply, answer).statusCode()).isEqualTo(409);
            assertThat(teacher.get("/teacher/support").body()).contains("We reviewed the course assignment.");
        }
    }

    @Test
    void communityAndAssistantHelpStayWithinCourseAndNotifyTeachersOnce() {
        try (var admin=new Client(); var teacher=new Client(); var student=new Client(); var outsider=new Client()) {
            var fixture=learningFixture(admin,teacher,student);
            long course=fixture.course();
            long teacherId=db.sql("SELECT teacher_id FROM teacher_courses WHERE course_id=?")
                    .param(course).query(Long.class).single();
            String s="/student/courses/"+course;
            String t="/teacher/courses/"+course;
            String outsiderEmail=uniqueEmail();
            activateStudent(outsider,outsiderEmail);
            assertThat(outsider.login(outsiderEmail,START_PASSWORD).statusCode()).isEqualTo(200);
            assertThat(outsider.get(s+"/discussions").statusCode()).isEqualTo(404);
            assertThat(student.get(t+"/message-contacts").statusCode()).isEqualTo(403);
            assertThat(JSON.readTree(student.get(s+"/message-contacts").body()).get(0).path("id").asLong()).isEqualTo(teacherId);
            var created=student.post(s+"/discussions",Map.of("title","Discuss photosynthesis","body","Read the next lesson."));
            assertThat(created.statusCode()).isEqualTo(201);
            long thread=JSON.readTree(created.body()).path("id").asLong();
            assertThat(teacher.post(t+"/discussions/"+thread+"/replies",Map.of("body","Start with the published lesson."))
                    .statusCode()).isEqualTo(204);
            assertThat(student.get(s+"/discussions/"+thread).body()).contains("Start with the published lesson.");
            assertThat(student.post(s+"/discussions/"+thread+"/report",Map.of("reason","Fixture moderation"))
                    .statusCode()).isEqualTo(204);
            long report=JSON.readTree(admin.get("/admin/community/reports").body()).get(0).path("id").asLong();
            assertThat(admin.post("/admin/community/reports/"+report+"/decision",Map.of("hide",true,"reason","Fixture reviewed"))
                    .statusCode()).isEqualTo(204);
            assertThat(student.get(s+"/discussions/"+thread).statusCode()).isEqualTo(404);
            assertThat(student.post(s+"/messages/"+teacherId,Map.of("body","A direct course message.")).statusCode()).isEqualTo(204);
            assertThat(teacher.get(t+"/messages/"+fixture.student()).body()).contains("A direct course message.");
            assertThat(outsider.get(s+"/messages/"+teacherId).statusCode()).isEqualTo(404);
            assertThat(outsider.get("/notifications").body()).isEqualTo("[]");

            String assistant="/student/assistant/questions";
            var general=student.post(assistant,Map.of("mode","HELP","question","How do I reset my password?"));
            assertThat(general.statusCode()).isEqualTo(200);
            assertThat(general.body()).contains("Forgot password","\"provider\":\"LOCAL\"");
            long turn=JSON.readTree(general.body()).path("id").asLong();
            assertThat(outsider.post(assistant+"/"+turn+"/escalate",Map.of("courseId",course,"note","")).statusCode()).isEqualTo(404);
            assertThat(student.post(assistant+"/"+turn+"/escalate",Map.of("courseId",course,"note","Still need help."))
                    .body()).contains("\"notifiedTeachers\":1");
            assertThat(student.post(assistant+"/"+turn+"/escalate",Map.of("courseId",course,"note","Retry"))
                    .body()).contains("\"notifiedTeachers\":1");
            var notifications=JSON.readTree(teacher.get("/notifications").body());
            assertThat(notifications.size()).isEqualTo(3);
            assertThat(notifications.get(1).path("sender").asString()).isNotBlank();
            assertThat(notifications.get(1).path("courseTitle").asString()).isNotBlank();
            assertThat(notifications.get(1).path("preview").asString()).isEqualTo("A direct course message.");
            assertThat(notifications.get(1).path("target").asString()).isEqualTo(t+"/messages?with="+fixture.student());
            assertThat(notifications.get(2).path("label").asString()).isEqualTo("You were assigned a course");
            long notification=notifications.get(0).path("id").asLong();
            assertThat(notifications.get(0).path("label").asString()).contains("study assistant");
            assertThat(student.post("/notifications/"+notification+"/read",null).statusCode()).isEqualTo(204);
            assertThat(JSON.readTree(teacher.get("/notifications").body()).get(0).path("read").asBoolean()).isFalse();
            assertThat(teacher.post("/notifications/"+notification+"/read",null).statusCode()).isEqualTo(204);
            assertThat(JSON.readTree(teacher.get("/notifications").body()).get(0).path("read").asBoolean()).isTrue();
            assertThat(teacher.get(t+"/messages/"+fixture.student()).body()).contains("Still need help.").doesNotContain("Retry");

            db.sql("""
                    INSERT INTO lessons(course_id,title,description,published_at)
                    VALUES (?, 'Plant science', 'Photosynthesis converts light into chemical energy.',CURRENT_TIMESTAMP(6)),
                           (?, 'Private notes', 'Photosynthesis PRIVATE DRAFT token.',NULL)
                    """).params(course,course).update();
            var grounded=student.post(assistant,Map.of("mode","COURSE","courseId",course,"question","photosynthesis"));
            assertThat(grounded.statusCode()).isEqualTo(200);
            assertThat(grounded.body()).contains("chemical energy","/lessons/").doesNotContain("PRIVATE DRAFT");
            assertThat(outsider.post(assistant,Map.of("mode","COURSE","courseId",course,"question","photosynthesis"))
                    .statusCode()).isEqualTo(404);

            assertThat(outsider.post(s+"/enroll",null).statusCode()).isEqualTo(200);
            assertThat(teacher.post(t+"/messages/"+fixture.student(),Map.of("body","Private teacher reply."))
                    .statusCode()).isEqualTo(204);
            var replyNotice=JSON.readTree(student.get("/notifications").body()).get(0);
            assertThat(replyNotice.path("preview").asString()).isEqualTo("Private teacher reply.");
            assertThat(replyNotice.path("target").asString()).isEqualTo(s+"/messages?with="+teacherId);
            assertThat(outsider.get("/notifications").body()).isEqualTo("[]");
            long replyId=replyNotice.path("id").asLong();
            String conversation=s+"/messages/"+teacherId;
            long openedMessage=JSON.readTree(student.get(conversation).body()).get(0).path("id").asLong();
            assertThat(student.get("/notifications/unread").body()).contains("\"unread\":true");
            assertThat(outsider.get("/notifications/unread").body()).contains("\"unread\":false");
            assertThat(teacher.post(t+"/messages/"+fixture.student(),Map.of("body","A newer reply."))
                    .statusCode()).isEqualTo(204);
            assertThat(student.post(conversation+"/read",Map.of("through",openedMessage)).statusCode()).isEqualTo(204);
            var afterRead=JSON.readTree(student.get("/notifications").body());
            assertThat(afterRead.get(0).path("read").asBoolean()).isFalse();
            assertThat(afterRead.get(1).path("id").asLong()).isEqualTo(replyId);
            assertThat(afterRead.get(1).path("read").asBoolean()).isTrue();

            db.sql("UPDATE user_notifications SET created_at=CURRENT_TIMESTAMP(6)-INTERVAL 1 MONTH-INTERVAL 1 MINUTE WHERE id=?")
                    .param(replyId).update();
            assertThat(student.get("/notifications").body()).doesNotContain("Private teacher reply.");
            ReflectionTestUtils.invokeMethod(context.getBean("communityService"),"expireNotices");
            assertThat(db.sql("SELECT COUNT(*) FROM user_notifications WHERE id=?").param(replyId)
                    .query(Integer.class).single()).isZero();
            assertThat(student.get(conversation).body()).contains("Private teacher reply.");
        }
    }

    @Test
    void accountAndCourseLifecycleRetainLearningRecords() throws InterruptedException {
        try (var admin=new Client(); var teacher=new Client(); var student=new Client(); var guest=new Client()) {
            var fixture=learningFixture(admin,teacher,student);
            long course=fixture.course();
            String a="/admin/courses/"+course;
            String s="/student/courses/"+course;
            String t="/teacher/courses/"+course;
            long teacherId=JSON.readTree(teacher.get("/teacher/session").body()).path("id").asLong();
            String teacherEmail=JSON.readTree(teacher.get("/teacher/session").body()).path("email").asString();
            String studentEmail=JSON.readTree(student.get("/student/session").body()).path("email").asString();

            assertThat(teacher.post(a+"/lessons",Map.of("title","Not authorized","description","")).statusCode()).isEqualTo(403);
            var created=admin.post(a+"/lessons",Map.of("title","Administrator lesson","description","Original"));
            assertThat(created.statusCode()).isEqualTo(200);
            long lesson=JSON.readTree(created.body()).path("id").asLong();
            assertThat(admin.put(a+"/lessons/"+lesson,Map.of("title","Updated lesson","description","Updated","version",0))
                    .statusCode()).isEqualTo(200);
            assertThat(teacher.get(t+"/lessons").body()).contains("Updated lesson");
            assertThat(student.get(s+"/lessons").body()).isEqualTo("[]");
            assertThat(admin.get("/admin/teachers/"+teacherId+"/courses").body()).contains("Course workflow");

            String teacherAccount="/admin/users/"+teacherId;
            String studentAccount="/admin/users/"+fixture.student();
            assertThat(admin.put(teacherAccount+"/profile",Map.of("name","Edited teacher","phone","020 7946 0958","phoneCountry","GB",
                    "contactEmail","contact@example.invalid")).statusCode()).isEqualTo(204);
            assertThat(admin.get(teacherAccount+"/profile").body()).contains("Edited teacher","contact@example.invalid","+442079460958");
            assertThat(admin.put(studentAccount+"/profile",Map.of("name","Edited student")).statusCode()).isEqualTo(204);
            assertThat(teacher.post(studentAccount+"/disable",null).statusCode()).isEqualTo(403);
            assertThat(student.delete(teacherAccount).statusCode()).isEqualTo(403);
            assertThat(admin.post(teacherAccount+"/disable",null).statusCode()).isEqualTo(204);
            assertThat(teacher.get(t).statusCode()).isEqualTo(401);
            assertThat(teacher.login(teacherEmail,START_PASSWORD).statusCode()).isEqualTo(401);
            assertThat(admin.get("/admin/teachers?status=DISABLED&q=Edited").body()).contains(teacherEmail);
            assertThat(admin.post(teacherAccount+"/enable",null).statusCode()).isEqualTo(204);
            assertThat(admin.post(teacherAccount+"/enable",null).statusCode()).isEqualTo(204);
            assertThat(notificationMail(teacherEmail,"AI Buddy account access restored","Your account has been re-enabled"))
                    .contains("/login");
            assertThat(db.sql("SELECT COUNT(*) FROM user_notifications WHERE user_id=? AND label='AI Buddy account access restored'")
                    .param(teacherId).query(Integer.class).single()).isEqualTo(1);
            assertThat(teacher.login(teacherEmail,START_PASSWORD).statusCode()).isEqualTo(200);
            assertThat(teacher.get(t+"/lessons").body()).contains("Updated lesson");
            assertThat(admin.post(studentAccount+"/disable",null).statusCode()).isEqualTo(204);
            assertThat(student.get(s).statusCode()).isEqualTo(401);
            assertThat(student.login(studentEmail,START_PASSWORD).statusCode()).isEqualTo(401);
            assertThat(admin.get("/admin/students?status=DISABLED&q=Edited").body()).contains(studentEmail);
            assertThat(admin.post(studentAccount+"/enable",null).statusCode()).isEqualTo(204);
            assertThat(student.login(studentEmail,START_PASSWORD).statusCode()).isEqualTo(200);
            assertThat(student.get(s).statusCode()).isEqualTo(200);
            assertThat(admin.get(studentAccount+"/audit").body()).contains("ACCOUNT_DEACTIVATED","ACCOUNT_ENABLED");

            assertThat(admin.post(a+"/archive",null).statusCode()).isEqualTo(204);
            assertThat(guest.get("/courses/"+course).statusCode()).isEqualTo(404);
            assertThat(admin.get("/admin/courses?archived=true&q=Course%20workflow").body()).contains("ARCHIVED");
            assertThat(admin.get(a+"/lessons").body()).contains("Updated lesson");
            assertThat(admin.get(a+"/students/"+fixture.student()+"/learning").statusCode()).isEqualTo(200);
            assertThat(admin.post(a+"/restore",null).statusCode()).isEqualTo(204);
            assertThat(guest.get("/courses/"+course).body()).contains("\"enrollmentOpen\":true");
            assertThat(admin.delete(teacherAccount).statusCode()).isEqualTo(204);
            assertThat(teacher.get(t).statusCode()).isEqualTo(401);
            assertThat(admin.get(a+"/lessons").body()).contains("Updated lesson");
            assertThat(admin.get(teacherAccount+"/audit").body()).contains("ACCOUNT_DELETED");
            assertThat(admin.delete(studentAccount).statusCode()).isEqualTo(204);
            assertThat(student.get(s).statusCode()).isEqualTo(401);
            assertThat(admin.delete(a).statusCode()).isEqualTo(204);
            assertThat(admin.post(a+"/restore",null).statusCode()).isEqualTo(404);
            assertThat(db.sql("SELECT COUNT(*) FROM enrollments WHERE course_id=? AND student_id=?")
                    .params(course,fixture.student()).query(Integer.class).single()).isEqualTo(1);
            assertThat(db.sql("SELECT COUNT(*) FROM lessons WHERE id=?").param(lesson).query(Integer.class).single())
                    .isEqualTo(1);
        }
    }

    @Test
    void adminManagesThumbnailsAndCourseContentWithoutGrantingStudentWrites() throws IOException {
        try (var admin=new Client(); var teacher=new Client(); var student=new Client(); var guest=new Client()) {
            var fixture=learningFixture(admin,teacher,student);
            String a="/admin/courses/"+fixture.course();
            String s="/student/courses/"+fixture.course();
            String versioned=JSON.writeValueAsString(Map.of("version",0,"course",
                    courseInput(uniqueCode(),"Course with thumbnail","PUBLISHED",true)));
            var image=new ByteArrayOutputStream();
            javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(16,9,java.awt.image.BufferedImage.TYPE_INT_RGB),
                    "png",image);
            assertThat(admin.multipart("PUT",a,Map.of("edit",versioned),"thumbnail","fixture.png",image.toByteArray())
                    .statusCode()).isEqualTo(200);
            var thumbnail=guest.get("/courses/"+fixture.course()+"/thumbnail");
            assertThat(thumbnail.statusCode()).isEqualTo(200);
            assertThat(thumbnail.headers().firstValue("Content-Type")).contains("image/jpeg");
            long host=JSON.readTree(teacher.get("/teacher/session").body()).path("id").asLong();
            var lecture=admin.post(a+"/live",Map.of("teacherId",host,"lecture",Map.of("title","Test lecture","description","",
                    "beginsAt",Instant.now().plusSeconds(600).toString(),"durationMinutes",30,
                    "manualJoinUrl","https://meet.google.com/abc-defg-hij")));
            assertThat(lecture.statusCode()).isEqualTo(200);
            long live=JSON.readTree(lecture.body()).path("id").asLong();
            var recording=admin.post(a+"/live/"+live+"/recordings",Map.of("title","Draft recording"));
            assertThat(recording.statusCode()).isEqualTo(200);
            long video=JSON.readTree(recording.body()).path("id").asLong();
            assertThat(admin.get(a+"/lecture-videos?manage=true").body()).contains("Draft recording");
            assertThat(student.get(s+"/lecture-videos").body()).doesNotContain("Draft recording");
            assertThat(admin.delete(a+"/lessons/"+video).statusCode()).isEqualTo(204);
            assertThat(admin.delete(a+"/live/"+live).statusCode()).isEqualTo(204);
            assertThat(student.get(s+"/live").body()).doesNotContain("Test lecture");

            var draft=new java.util.HashMap<String,Object>(Map.of("title","Admin assignment","instructions","PDF answers",
                    "dueAt",Instant.now().plusSeconds(600).toString(),"maxMarks",20));
            long assignment=JSON.readTree(admin.post(a+"/assignments",draft).body()).path("id").asLong();
            assertThat(assignment).isPositive();
            draft.put("title","Edited assignment");
            assertThat(admin.put(a+"/assignments/"+assignment,draft).statusCode()).isEqualTo(200);
            assertThat(admin.post(a+"/assignments/"+assignment+"/publish",null).statusCode()).isEqualTo(200);
            assertThat(student.get(s+"/assignments").body()).contains("Edited assignment");
            assertThat(admin.delete(a+"/assignments/"+assignment).statusCode()).isEqualTo(204);
            assertThat(student.get(s+"/assignments").body()).doesNotContain("Edited assignment");
        }
    }

    @Test
    void courseCertificateCriteriaAreIndependentAndOverridesAreAdminOnly() {
        try (var admin=new Client(); var teacher=new Client(); var student=new Client(); var other=new Client()) {
            var fixture=learningFixture(admin,teacher,student);
            long course=fixture.course();
            String a="/admin/courses/"+course;
            String s="/student/courses/"+course;
            String t="/teacher/courses/"+course;
            String certificateStatus=s+"/certificates/status";
            String code=JSON.readTree(admin.get(a).body()).path("code").asString();
            var input=new java.util.HashMap<>(courseInput(code,"Criteria fixture","PUBLISHED",true));
            input.put("certificateCriteria",Map.of("assignments",80,"quizzes",70,"videos",100,"liveAttendance",100));
            long version=JSON.readTree(admin.get(a).body()).path("version").asLong();
            assertThat(admin.put(a,Map.of("version",version,"course",input)).statusCode()).isEqualTo(200);
            assertThat(student.get(certificateStatus).body()).contains("\"status\":\"ELIGIBLE\"", "\"applicable\":false");
            assertThat(student.get(s+"/certificates").body()).isEqualTo("[]");
            var lesson=admin.post(a+"/lessons",Map.of("title","Recorded lesson","description","Completion test"));
            long id=JSON.readTree(lesson.body()).path("id").asLong();
            db.sql("UPDATE lessons SET published_at=CURRENT_TIMESTAMP(6) WHERE id=?").param(id).update();
            long host=JSON.readTree(teacher.get("/teacher/session").body()).path("id").asLong();
            assertThat(admin.post(a+"/live",Map.of("teacherId",host,"lecture",Map.of("title","Independent live mark",
                    "description","","beginsAt",Instant.now().plusSeconds(600).toString(),"durationMinutes",30,
                    "manualJoinUrl","https://meet.google.com/abc-defg-hij"))).statusCode()).isEqualTo(200);
            long lecture=JSON.readTree(admin.get(a+"/live").body()).get(0).path("id").asLong();
            assertThat(student.get(certificateStatus).body()).contains("NOT_ELIGIBLE");
            input.put("certificateCriteria",Map.of("assignments",80,"quizzes",70));
            version=JSON.readTree(admin.get(a).body()).path("version").asLong();
            assertThat(admin.put(a,Map.of("version",version,"course",input)).statusCode()).isEqualTo(200);
            assertThat(student.get(certificateStatus).body()).contains("\"status\":\"ELIGIBLE\"");
            input.put("certificateCriteria",Map.of("assignments",80,"quizzes",70,"videos",100,"liveAttendance",100));
            version=JSON.readTree(admin.get(a).body()).path("version").asLong();
            assertThat(admin.put(a,Map.of("version",version,"course",input)).statusCode()).isEqualTo(200);
            var request=Map.of("studentId",fixture.student());
            assertThat(teacher.signCertificate(t+"/certificates",request).statusCode()).isEqualTo(409);
            assertThat(teacher.signCertificate(t+"/certificates",Map.of("studentId",fixture.student(),"override",true))
                    .statusCode()).isEqualTo(403);
            assertThat(student.post(a+"/certificates",request).statusCode()).isEqualTo(403);
            assertThat(student.put(s+"/lessons/"+id+"/progress",Map.of("seconds",15,"completed",true)).statusCode())
                    .isEqualTo(200);
            var result=JSON.readTree(student.get(certificateStatus).body());
            assertThat(result.path("videos").path("completed").asLong()).isEqualTo(1);
            assertThat(result.path("liveAttendance").path("completed").asLong()).isZero();
            assertThat(result.path("status").asString()).isEqualTo("NOT_ELIGIBLE");

            String otherEmail=uniqueEmail();
            activateStudent(other,otherEmail);
            long otherId=JSON.readTree(other.login(otherEmail,START_PASSWORD).body()).path("id").asLong();
            assertThat(teacher.get(t+"/students/"+otherId+"/learning").statusCode()).isEqualTo(404);
            assertThat(other.post(s+"/enroll",null).statusCode()).isEqualTo(200);
            assertThat(admin.signCertificate(a+"/certificates",Map.of("studentId",otherId,"override",true)).statusCode())
                    .isEqualTo(200);
            assertThat(other.get(certificateStatus).body()).contains("ADMIN_OVERRIDE","ISSUED");
            assertThat(admin.signCertificate(a+"/certificates",Map.of("studentId",otherId,"override",true)).statusCode())
                    .isEqualTo(409);

            db.sql("INSERT INTO attendance_records(lecture_id,student_id,status) VALUES (?,?,'PRESENT')")
                    .params(lecture,fixture.student()).update();
            var learner=JSON.readTree(teacher.get(t+"/students/"+fixture.student()+"/learning").body());
            assertThat(learner.path("attendance").get(0).path("status").asString()).isEqualTo("PRESENT");
            assertThat(learner.path("videos").get(0).path("status").asString()).isEqualTo("COMPLETED");
            assertThat(student.get(certificateStatus).body()).contains("\"status\":\"ELIGIBLE\"");
            assertThat(teacher.signCertificate(t+"/certificates",request).statusCode()).isEqualTo(200);
            assertThat(student.get(certificateStatus).body()).contains("ISSUED","ELIGIBILITY","Test Teacher");
            assertThat(admin.signCertificate(a+"/certificates",request).statusCode()).isEqualTo(409);
            assertThat(admin.put(a+"/teachers/"+host,Map.of("active",false)).statusCode()).isEqualTo(204);
            assertThat(teacher.signCertificate(t+"/certificates",request).statusCode()).isEqualTo(404);
            assertThat(teacher.get(t+"/students/"+fixture.student()+"/learning").statusCode()).isEqualTo(404);
        }
    }

    @Test
    void expiredAttemptsUseOnlyPreviouslySavedAnswersAndDoNotExtendOnReconnect() {
        try (var admin=new Client(); var teacher=new Client(); var student=new Client()) {
            var fixture=learningFixture(admin,teacher,student);
            String t="/teacher/courses/" + fixture.course();
            String s="/student/courses/" + fixture.course();
            var draft=Map.of("title","Timed practice","durationMinutes",30,"maxAttempts",2,"questions",
                    List.of(Map.of("prompt","Pick B","options",List.of("A","B"),"correct",1)));
            var created=teacher.post(t+"/quizzes",draft);
            assertThat(created.statusCode()).isEqualTo(200);
            long quiz=JSON.readTree(created.body()).path("id").asLong();
            assertThat(teacher.post(t+"/quizzes/"+quiz+"/publish",null).statusCode()).isEqualTo(200);
            String start=s+"/quizzes/"+quiz+"/attempts";
            long attempt=JSON.readTree(student.post(start,null).body()).path("id").asLong();
            String path=s+"/attempts/"+attempt;
            assertThat(student.put(path+"/answers",Map.of("question",0,"option",1)).statusCode()).isEqualTo(200);
            db.sql("UPDATE quiz_attempts SET deadline=CURRENT_TIMESTAMP(6)-INTERVAL 1 SECOND WHERE id=?")
                    .param(attempt).update();
            assertThat(student.put(path+"/answers",Map.of("question",0,"option",0)).body())
                    .contains("\"submitted\":true","\"timedOut\":true","\"score\":1");
            assertThat(student.get(path).body()).contains("\"timedOut\":true","\"score\":1");
            var retry=JSON.readTree(student.post(start,null).body());
            assertThat(retry.path("id").asLong()).isNotEqualTo(attempt);
            assertThat(Duration.between(Instant.parse(retry.path("startedAt").asString()),
                    Instant.parse(retry.path("deadline").asString()))).isEqualTo(Duration.ofMinutes(30));
        }
    }

    @Test
    void manualQuizzesEnforceTheirOwnPdfAndFormsSubmissionWindows() throws IOException {
        try (var admin=new Client(); var teacher=new Client(); var student=new Client();
             var pdf=new PDDocument(); var file=new ByteArrayOutputStream()) {
            var fixture=learningFixture(admin,teacher,student);
            String t="/teacher/courses/" + fixture.course() + "/assignments";
            String s="/student/courses/" + fixture.course() + "/assignments";
            pdf.addPage(new PDPage());
            pdf.save(file);
            var attachment=file.toByteArray();
            var draft=Map.of("title","Timed PDF quiz","instructions","Private question","kind","QUIZ",
                    "maxMarks",20,"durationMinutes",30);
            var created=teacher.multipart(t,Map.of("draft",JSON.writeValueAsString(draft)),"file","question.pdf",attachment);
            assertThat(created.statusCode()).isEqualTo(200);
            long id=JSON.readTree(created.body()).path("id").asLong();
            assertThat(teacher.post(t+"/"+id+"/publish",null).statusCode()).isEqualTo(200);
            assertThat(student.get(s).body()).doesNotContain("Private question");
            String work=s+"/"+id;
            assertThat(student.get(work+"/quiz-attempt").body()).contains("\"canStart\":true","\"startedAt\":null");
            assertThat(student.get(work+"/attachment").statusCode()).isEqualTo(409);
            assertThat(student.file(work+"/submissions","answer.pdf",attachment).statusCode()).isEqualTo(409);
            var started=JSON.readTree(student.post(work+"/quiz-attempt",null).body());
            assertThat(started.path("instructions").asString()).isEqualTo("Private question");
            assertThat(teacher.put(t+"/"+id+"/duration",Map.of("durationMinutes",45)).statusCode()).isEqualTo(204);
            assertThat(Instant.parse(JSON.readTree(student.get(work+"/quiz-attempt").body()).path("deadline").asString()))
                    .isCloseTo(Instant.parse(started.path("deadline").asString()),org.assertj.core.api.Assertions.within(1,
                            java.time.temporal.ChronoUnit.MICROS));
            assertThat(student.get(work+"/attachment").statusCode()).isEqualTo(200);
            assertThat(student.file(work+"/submissions","answer.pdf",attachment).body()).contains("\"hasFile\":true");
            assertThat(student.get(work+"/quiz-attempt").body()).contains("\"submitted\":true");

            String responder="https://forms.gle/TestResponder";
            assertThat(student.put(t+"/"+id+"/duration",Map.of("durationMinutes",45)).statusCode()).isEqualTo(403);
            var forms=teacher.post(t,Map.of("title","Timed Forms quiz","instructions","Open the form","kind","QUIZ",
                    "maxMarks",20,"durationMinutes",20,"formUrl",responder,"allowResubmission",true));
            assertThat(forms.statusCode()).isEqualTo(200);
            long formId=JSON.readTree(forms.body()).path("id").asLong();
            assertThat(teacher.post(t+"/"+formId+"/publish",null).statusCode()).isEqualTo(200);
            assertThat(student.get(s).body()).doesNotContain(responder);
            String form=s+"/"+formId;
            assertThat(student.post(form+"/confirm-form",null).statusCode()).isEqualTo(409);
            assertThat(student.post(form+"/quiz-attempt",null).body()).contains(responder);
            db.sql("UPDATE manual_quiz_attempts SET deadline=CURRENT_TIMESTAMP(6)-INTERVAL 1 SECOND WHERE assignment_id=?")
                    .param(formId).update();
            assertThat(student.post(form+"/confirm-form",null).statusCode()).isEqualTo(409);
            assertThat(student.get(form+"/quiz-attempt").body()).contains("\"timedOut\":true").doesNotContain(responder);
            assertThat(student.get(form+"/submissions").body()).contains("\"timedOut\":true");
            assertThat(student.post(form+"/quiz-attempt",null).body()).contains(responder,"\"timedOut\":false");
            assertThat(student.post(form+"/confirm-form",null).body()).contains("\"timedOut\":false");
        }
    }

    @Test
    void maintenanceReachesEveryRoleViaInboxStreamAndMailAndCancelsPendingReminders() throws Exception {
        try (var admin=new Client(); var teacher=new Client(); var student=new Client()) {
            var fixture=learningFixture(admin,teacher,student);
            String title="Database maintenance " + UUID.randomUUID();
            Instant now=Instant.now();
            var draft=new java.util.HashMap<String,Object>(Map.of("title",title,"description","Save your work before maintenance.",
                    "startsAt",now.plusSeconds(3600).toString(),"endsAt",now.plusSeconds(7200).toString(),
                    "timezone","Asia/Kolkata","reminderAt",now.plusSeconds(1800).toString()));
            String endpoint="/admin/maintenance";
            String id=UUID.randomUUID().toString();
            var request=Map.of("requestId",id,"announcement",draft);
            assertThat(student.post(endpoint,request).statusCode()).isEqualTo(403);
            try (var executor=Executors.newVirtualThreadPerTaskExecutor();
                 var stream=student.http.send(student.uri("/notifications/events").GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream()).body();
                 var reader=new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8))) {
                var event=executor.submit(() -> reader.lines().filter(line -> line.contains(title)).findFirst());
                var created=admin.post(endpoint,request);
                assertThat(created.statusCode()).isEqualTo(200);
                assertThat(created.body()).contains("UPCOMING","Asia/Kolkata");
                assertThat(admin.post(endpoint,request).statusCode()).isEqualTo(200);
                try {
                    assertThat(event.get(12,TimeUnit.SECONDS)).isPresent();
                } finally {
                    event.cancel(true);
                }
            }
            for (var user : List.of(admin,teacher,student)) {
                var notices=JSON.readTree(user.get("/notifications").body());
                var notice=notices.get(0);
                assertThat(notice.path("detail").asString()).contains(title,"Asia/Kolkata","Save your work");
                long count=notices.findValues("target").stream().filter(value -> value.asString().endsWith(id)).count();
                assertThat(count).isEqualTo(1);
            }
            String studentEmail=db.sql("SELECT email FROM users WHERE id=?").param(fixture.student()).query(String.class).single();
            assertThat(notificationMail(studentEmail,"Scheduled Server Maintenance Notice",title+"\n\n"))
                    .contains("Asia/Kolkata","Save your work","/maintenance?id="+id);
            String teacherEmail=db.sql("""
                    SELECT u.email FROM users u JOIN teacher_courses t ON t.teacher_id=u.id WHERE t.course_id=?
                    """).param(fixture.course()).query(String.class).single();
            assertThat(notificationMail(teacherEmail,"Scheduled Server Maintenance Notice",title+"\n\n")).contains(id);
            assertThat(notificationMail(adminEmail,"Scheduled Server Maintenance Notice",title+"\n\n")).contains(id);
            var current=JSON.readTree(admin.get(endpoint).body()).get(0);
            long version=current.path("version").asLong();
            draft.put("title",title+" updated");
            assertThat(admin.put(endpoint+"/"+id,Map.of("version",version,"announcement",draft)).statusCode()).isEqualTo(200);
            assertThat(student.get("/maintenance?id="+id).body()).contains(title+" updated");
            assertThat(admin.post(endpoint+"/"+id+"/cancel",Map.of("version",version+1)).body()).contains("CANCELLED");
            db.sql("UPDATE maintenance_announcements SET reminder_at=CURRENT_TIMESTAMP(6)-INTERVAL 1 SECOND WHERE id=?")
                    .param(id).update();
            ReflectionTestUtils.invokeMethod(context.getBean("maintenanceService"),"deliverScheduled");
            assertThat(student.get("/notifications").body()).doesNotContain("Upcoming maintenance reminder");
            assertThat(admin.get(endpoint+"/"+id+"/audit").body()).contains("CREATED","PUBLISHED","EDITED","CANCELLED");

            String scheduled=UUID.randomUUID().toString();
            draft.put("announceAt",now.plusSeconds(600).toString());
            assertThat(admin.post(endpoint,Map.of("requestId",scheduled,"announcement",draft)).body()).contains("SCHEDULED");
            assertThat(student.get("/maintenance?id="+scheduled).body()).isEqualTo("[]");
            db.sql("UPDATE maintenance_announcements SET announce_at=CURRENT_TIMESTAMP(6)-INTERVAL 1 SECOND WHERE id=?")
                    .param(scheduled).update();
            ReflectionTestUtils.invokeMethod(context.getBean("maintenanceService"),"deliverScheduled");
            assertThat(student.get("/maintenance?id="+scheduled).body()).contains("UPCOMING");
            db.sql("UPDATE maintenance_announcements SET reminder_at=CURRENT_TIMESTAMP(6)-INTERVAL 1 SECOND WHERE id=?")
                    .param(scheduled).update();
            ReflectionTestUtils.invokeMethod(context.getBean("maintenanceService"),"deliverScheduled");
            ReflectionTestUtils.invokeMethod(context.getBean("maintenanceService"),"deliverScheduled");
            assertThat(db.sql("SELECT COUNT(*) FROM user_notifications WHERE user_id=? AND event_key=?")
                    .params(fixture.student(),"maintenance:"+scheduled+":reminder").query(Long.class).single()).isEqualTo(1);
            db.sql("UPDATE maintenance_announcements SET starts_at=CURRENT_TIMESTAMP(6)-INTERVAL 1 SECOND WHERE id=?")
                    .param(scheduled).update();
            try (var guest=new Client()) {
                assertThat(guest.get("/maintenance").statusCode()).isEqualTo(401);
                assertThat(guest.get("/maintenance/active").body()).contains("endsAt","Asia/Kolkata")
                        .doesNotContain("Save your work");
            }
        }
    }

    private String notificationMail(String recipient,String subject,String marker) throws InterruptedException {
        String base="http://127.0.0.1:"+mailpitPort+"/api/v1";
        String query=URLEncoder.encode("to:"+recipient,StandardCharsets.UTF_8);
        try (var client=HttpClient.newHttpClient()) {
            long deadline=System.nanoTime()+Duration.ofSeconds(25).toNanos();
            while (System.nanoTime()<deadline) {
                var summaries=JSON.readTree(send(client,HttpRequest.newBuilder(URI.create(base+"/search?query="+query)).GET())
                        .body()).path("messages");
                for (var summary:summaries) {
                    if (!subject.equals(summary.path("Subject").asString())) continue;
                    String text=JSON.readTree(send(client,HttpRequest.newBuilder(
                            URI.create(base+"/message/"+summary.path("ID").asString())).GET()).body()).path("Text").asString();
                    if (text.replace("\r","").contains(marker)) return text;
                }
                Thread.sleep(250);
            }
        }
        throw new AssertionError("Expected notification was not delivered to Mailpit: "+subject);
    }

    private static Map<String, Object> courseInput(String code, String title, String status, boolean open) {
        return Map.of("code", code, "title", title, "status", status, "enrollmentOpen", open,
                "description", "Fictional test course.", "category", "Testing", "cover", "LEARNING");
    }

    private long createCourse(Client admin, Map<String, Object> input) {
        var response = admin.post("/admin/courses", input);
        assertThat(response.statusCode()).isEqualTo(201);
        return JSON.readTree(response.body()).path("id").asLong();
    }

    private String mailToken(String recipient, String subject, String excludedToken) {
        return mailToken(recipient, subject, excludedToken, null);
    }

    private String mailToken(String recipient, String subject, String excludedToken, String expectedText) {
        String base = "http://127.0.0.1:" + mailpitPort + "/api/v1";
        String query = URLEncoder.encode("to:" + recipient, StandardCharsets.UTF_8);
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        try (var client = HttpClient.newHttpClient()) {
            do {
                var messages = JSON.readTree(send(client, HttpRequest.newBuilder(
                        URI.create(base + "/search?query=" + query)).GET()).body()).path("messages");
                for (var summary : messages) {
                    if (!subject.equals(summary.path("Subject").asString())) continue;
                    var message = send(client, HttpRequest.newBuilder(
                            URI.create(base + "/message/" + summary.path("ID").asString())).GET());
                    String body = JSON.readTree(message.body()).path("Text").asString();
                    var match = MAIL_TOKEN.matcher(body);
                    if (match.find() && !match.group(1).equals(excludedToken)) {
                        if (expectedText != null && !body.contains(expectedText)) {
                            throw new AssertionError("Invitation mail content did not match the issued credential");
                        }
                        return match.group(1);
                    }
                }
                Thread.sleep(200);
            } while (System.nanoTime() < deadline);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while waiting for local mail", ex);
        }
        throw new AssertionError("Expected identity message did not arrive in Mailpit: " + subject);
    }

    private static Map<String, Object> registration(String email) {
        return Map.of("name", "Test Student", "email", email, "password", START_PASSWORD, "acceptedTerms", true);
    }

    private static Map<String, Object> inviteData(String email) {
        return Map.of("name", "Test Teacher", "email", email);
    }

    private static String uniqueEmail() {
        return UUID.randomUUID() + "@example.invalid";
    }

    private static HttpResponse<String> send(HttpClient client, HttpRequest.Builder request) {
        try {
            return client.send(request.timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError("HTTP test interrupted", ex);
        } catch (java.io.IOException ex) {
            throw new AssertionError("HTTP request failed", ex);
        }
    }

    private final class Client implements AutoCloseable {
        private final CookieManager cookies = new CookieManager();
        private final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies).build();

        HttpResponse<String> get(String path) {
            return send(http, uri(path).GET());
        }

        HttpResponse<String> login(String email, String password) {
            return post(AUTH + "/login", Map.of("email", email, "password", password));
        }

        HttpResponse<String> post(String path, Object body) {
            return mutation("POST", path, body);
        }

        HttpResponse<String> put(String path, Object body) {
            return mutation("PUT", path, body);
        }

        HttpResponse<String> delete(String path) {
            return mutation("DELETE",path,null);
        }

        private HttpResponse<String> mutation(String method, String path, Object body) {
            var csrf = JSON.readTree(get(AUTH + "/csrf").body());
            return send(http, jsonRequest(method, path, body).header(csrf.path("headerName").asString(),
                    csrf.path("token").asString()));
        }

        HttpResponse<String> postWithoutCsrf(String path, Object body) {
            return send(http, jsonRequest("POST", path, body));
        }

        HttpResponse<String> signCertificate(String path,Map<String,?> input) {
            try {
                return multipart(path,Map.of("certificate",JSON.writeValueAsString(input)),"signature",
                        "signature.png",signatureFixture());
            } catch (IOException error) {
                throw new AssertionError("Could not create the signature fixture",error);
            }
        }

        HttpResponse<String> file(String path, String filename, byte[] data) throws IOException {
            return multipart(path, Map.of(), "file", filename, data);
        }

        HttpResponse<String> multipart(String path, Map<String, String> fields, String fileField,
                                       String filename, byte[] data) throws IOException {
            return multipart("POST",path,fields,fileField,filename,data);
        }

        HttpResponse<String> multipart(String method,String path,Map<String,String> fields,String fileField,
                                       String filename,byte[] data) throws IOException {
            var csrf = JSON.readTree(get(AUTH + "/csrf").body());
            String boundary = "fixture-" + UUID.randomUUID();
            var body = new ByteArrayOutputStream();
            for (var field : fields.entrySet()) {
                body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\""
                          + field.getKey() + "\"\r\n" + (List.of("draft","edit","course","certificate").contains(field.getKey()) ? "Content-Type: application/json\r\n" : "")
                          + "\r\n" + field.getValue() + "\r\n").getBytes(StandardCharsets.UTF_8));
            }
            if (data != null) {
                body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + fileField
                        + "\"; filename=\"" + filename + "\"\r\nContent-Type: application/octet-stream\r\n\r\n")
                        .getBytes(StandardCharsets.UTF_8));
                body.write(data);
                body.write("\r\n".getBytes(StandardCharsets.UTF_8));
            }
            body.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            return send(http,uri(path).header("Content-Type","multipart/form-data; boundary=" + boundary)
                    .header(csrf.path("headerName").asString(),csrf.path("token").asString())
                    .method(method,HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())));
        }

        String sessionCookie() {
            return cookies.getCookieStore().getCookies().stream()
                    .filter(cookie -> cookie.getName().equals("AI_BUDDY_SESSION")).findFirst().orElseThrow().getValue();
        }

        private HttpRequest.Builder jsonRequest(String method, String path, Object body) {
            var request = uri(path);
            if (body == null) return request.method(method, HttpRequest.BodyPublishers.noBody());
            return request.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        }

        private HttpRequest.Builder uri(String path) {
            return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path));
        }

        @Override
        public void close() {
            http.close();
        }
    }
}
