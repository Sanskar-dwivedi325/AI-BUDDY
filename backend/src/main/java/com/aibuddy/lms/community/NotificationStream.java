package com.aibuddy.lms.community;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.aibuddy.lms.identity.IdentitySecurity.SessionIdentity;

@RestController
@ConditionalOnWebApplication
class NotificationStream {
    private record Snapshot(long unread, List<CommunityService.Notice> notices) {}
    private static final class Connection {
        final SessionIdentity user;
        final String session;
        final SseEmitter emitter = new SseEmitter(15 * 60_000L);
        Snapshot last;
        long lastSent;

        Connection(SessionIdentity user,String session) {
            this.user=user;
            this.session=session;
        }
    }

    private final ConcurrentHashMap<UUID,Connection> connections = new ConcurrentHashMap<>();
    private final CommunityService community;
    private final JdbcClient db;

    NotificationStream(CommunityService community,JdbcClient db) {
        this.community=community;
        this.db=db;
    }

    @GetMapping(value="/api/v1/notifications/events",produces=MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter subscribe(@AuthenticationPrincipal SessionIdentity user,HttpServletRequest request,
                         jakarta.servlet.http.HttpServletResponse response) {
        var session=request.getSession(false);
        if (user==null || session==null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        response.setHeader("X-Accel-Buffering","no");
        response.setHeader("Cache-Control","no-store");
        var connection = new Connection(user,session.getId());
        UUID key = UUID.randomUUID();
        synchronized (connections) {
            if (connections.size()>=256 || connections.values().stream()
                    .filter(active -> active.user.id()==user.id()).limit(6).count()>=6) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
            }
            connections.put(key,connection);
        }
        connection.emitter.onCompletion(() -> connections.remove(key));
        connection.emitter.onTimeout(() -> close(key,connection));
        connection.emitter.onError(error -> connections.remove(key));
        return connection.emitter;
    }

    @Scheduled(fixedDelay=2000)
    void deliver() {
        long now=System.currentTimeMillis();
        connections.forEach((key,connection) -> {
            try {
                if (!db.sql("""
                        SELECT EXISTS(SELECT 1 FROM users u JOIN SPRING_SESSION s ON s.PRINCIPAL_NAME=u.email
                          WHERE u.id=? AND u.auth_version=? AND u.status='ACTIVE' AND s.SESSION_ID=? AND s.EXPIRY_TIME>?)
                        """).params(connection.user.id(),connection.user.generation(),connection.session,now)
                        .query(Boolean.class).single()) {
                    close(key,connection);
                    return;
                }
                var latest=new Snapshot(community.unreadCount(connection.user.id()),community.notices(connection.user.id(),0));
                if (!latest.equals(connection.last)) {
                    connection.emitter.send(SseEmitter.event().name("notifications").data(latest));
                    connection.last=latest;
                    connection.lastSent=now;
                } else if (now-connection.lastSent>=15_000) {
                    connection.emitter.send(SseEmitter.event().comment("keepalive"));
                    connection.lastSent=now;
                }
            } catch (IOException | RuntimeException disconnected) {
                close(key,connection);
            }
        });
    }

    @EventListener(ContextClosedEvent.class)
    void closeAll() {
        connections.forEach(this::close);
    }

    private void close(UUID key,Connection connection) {
        if (connections.remove(key,connection)) connection.emitter.complete();
    }
}
