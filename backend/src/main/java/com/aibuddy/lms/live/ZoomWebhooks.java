package com.aibuddy.lms.live;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@RestController
class ZoomWebhookController {
    private final ZoomWebhooks events;

    ZoomWebhookController(ZoomWebhooks events) {
        this.events = events;
    }

    @PostMapping("/api/v1/webhooks/zoom")
    Map<String, String> receive(HttpServletRequest request) throws IOException {
        int limit = 512 * 1024;
        byte[] body = request.getInputStream().readNBytes(limit + 1);
        if (body.length > limit) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        return events.receive(request.getHeader("x-zm-request-timestamp"), request.getHeader("x-zm-signature"), body);
    }
}

@Service
class ZoomWebhooks {
    private static final Set<String> ACCEPTED = Set.of("meeting.started", "meeting.ended", "recording.completed");
    private final String secret;
    private final ObjectMapper json;
    private final JdbcClient db;

    ZoomWebhooks(@Value("${ai-buddy.zoom.webhook-secret:}") String secret, ObjectMapper json, JdbcClient db) {
        this.secret = secret;
        this.json = json;
        this.db = db;
    }

    @Transactional
    public Map<String, String> receive(String timestamp, String signature, byte[] body) {
        if (secret.isBlank()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        long now = Instant.now().getEpochSecond();
        long sent;
        try {
            sent = Long.parseLong(timestamp);
        } catch (NumberFormatException bad) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        if (sent < now - 300 || sent > now + 300 || signature == null || signature.length() != 67) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        String expected = "v0=" + sign(secret, "v0:" + timestamp + ":", body);
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII), signature.getBytes(StandardCharsets.US_ASCII))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        var event = json.readTree(body);
        if (event == null || !event.isObject()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String type = event.path("event").asString();
        var payload = event.path("payload");
        if (type.equals("endpoint.url_validation")) {
            String token = payload.path("plainToken").asString();
            if (token.isBlank() || token.length() > 256) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            return Map.of("plainToken", token, "encryptedToken", sign(secret, "", token.getBytes(StandardCharsets.UTF_8)));
        }
        if (!ACCEPTED.contains(type)) return Map.of("status", "ignored");
        var meeting = payload.path("object");
        String id = meeting.path("id").asString();
        String uuid = meeting.path("uuid").asString();
        long providerAt = event.path("event_ts").asLong();
        if (!id.matches("[0-9]{5,24}") || uuid.length() > 200 || providerAt <= 0
                || providerAt > (now + 300) * 1000) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String identity = type + ":" + id + ":" + uuid + ":" + providerAt;
        try {
            db.sql("""
                    INSERT INTO zoom_event_inbox(event_key,event_type,meeting_id,meeting_uuid,provider_timestamp)
                    VALUES (?,?,?,?,?)
                    """).params(sign(secret, "", identity.getBytes(StandardCharsets.UTF_8)), type, id, uuid, providerAt).update();
        } catch (DuplicateKeyException duplicate) {
            return Map.of("status", "duplicate");
        }
        if (type.equals("recording.completed")) {
            if (!uuid.isBlank()) db.sql("""
                    INSERT INTO zoom_recording_jobs (lecture_id,meeting_instance)
                    SELECT id,? FROM live_lectures WHERE zoom_meeting_id=? AND status<>'CANCELLED'
                    ON DUPLICATE KEY UPDATE lecture_id=zoom_recording_jobs.lecture_id
                    """).params(uuid,id).update();
        } else {
            String state = type.equals("meeting.started") ? "ACTIVE" : "ENDED";
            db.sql("""
                    UPDATE live_lectures SET status=?,provider_event_at=? WHERE zoom_meeting_id=? AND provider_event_at<?
                        AND status NOT IN ('ENDED','CANCELLED')
                    """).params(state, providerAt, id, providerAt).update();
        }
        return Map.of("status", "accepted");
    }

    static String sign(String secret, String prefix, byte[] message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update(prefix.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(mac.doFinal(message));
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException("HMAC unavailable", impossible);
        }
    }
}
