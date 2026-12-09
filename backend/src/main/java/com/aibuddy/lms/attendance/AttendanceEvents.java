package com.aibuddy.lms.attendance;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import com.aibuddy.lms.course.CourseAccess;
import com.aibuddy.lms.identity.IdentitySecurity.SessionIdentity;
import com.aibuddy.lms.live.LiveLectures;

@Configuration(proxyBeanMethods=false)
@Profile("attendance-events")
@ConditionalOnWebApplication
class AttendanceEvents {
    private static final Logger LOG=LoggerFactory.getLogger(AttendanceEvents.class);
    static final String QUEUE="ai-buddy.attendance.published";
    private static final String DEAD_QUEUE="ai-buddy.attendance.dead";
    private static final String CHANNEL="ai-buddy:attendance";
    private record Event(String id,String payload) {}
    private record Subscriber(long course,long lecture,long user,long version,String session,String role,SseEmitter emitter) {}

    private final Map<UUID,Subscriber> subscribers=new ConcurrentHashMap<>();
    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final RabbitTemplate rabbit;
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final CourseAccess access;
    private final LiveLectures lectures;

    AttendanceEvents(JdbcClient db,TransactionTemplate tx,RabbitTemplate rabbit,StringRedisTemplate redis,
                     ObjectMapper json,CourseAccess access,LiveLectures lectures) {
        this.db=db;
        this.tx=tx;
        this.rabbit=rabbit;
        this.redis=redis;
        this.json=json;
        this.access=access;
        this.lectures=lectures;
    }

    @Bean
    Queue attendanceQueue() {
        return QueueBuilder.durable(QUEUE).deadLetterExchange("").deadLetterRoutingKey(DEAD_QUEUE).build();
    }

    @Bean
    Queue attendanceDeadQueue() {
        return QueueBuilder.durable(DEAD_QUEUE).build();
    }

    @Bean
    RedisMessageListenerContainer attendanceSubscription(RedisConnectionFactory factory) {
        var container=new RedisMessageListenerContainer();
        container.setConnectionFactory(factory);
        container.addMessageListener((message, pattern)->notifySubscribers(message.getBody()),new ChannelTopic(CHANNEL));
        return container;
    }

    @Scheduled(fixedDelay=1500)
    void dispatch() {
        tx.executeWithoutResult(status->db.sql("""
                SELECT id,payload FROM outbox_events WHERE event_type='ATTENDANCE_PUBLISHED'
                    AND published_at IS NULL AND attempts<50 AND available_at<=UTC_TIMESTAMP(6)
                ORDER BY available_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
                """).query((row,index)->new Event(row.getString(1),row.getString(2))).optional().ifPresent(event->{
            var correlation=new CorrelationData(event.id());
            try {
                rabbit.convertAndSend("",QUEUE,event.payload(),message->{
                    message.getMessageProperties().setMessageId(event.id());
                    return message;
                },correlation);
                if (!correlation.getFuture().get(4,TimeUnit.SECONDS).isAck() || correlation.getReturned()!=null) {
                    throw new IOException("Broker did not confirm event route.");
                }
                db.sql("UPDATE outbox_events SET published_at=UTC_TIMESTAMP(6) WHERE id=?").param(event.id()).update();
            } catch (InterruptedException stopping) {
                Thread.currentThread().interrupt();
                retry(event.id());
            } catch (Exception failed) {
                retry(event.id());
                LOG.warn("Attendance notification dispatch failed; the committed attendance is unchanged.");
            }
        }));
    }

    private void retry(String id) {
        db.sql("""
                UPDATE outbox_events SET attempts=attempts+1,available_at=TIMESTAMPADD(SECOND,30,UTC_TIMESTAMP(6))
                WHERE id=?
                """).param(id).update();
    }

    @RabbitListener(queues=QUEUE)
    void relay(String event) {
        redis.convertAndSend(CHANNEL,event);
    }

    SseEmitter subscribe(String scope,long course,long lecture,HttpServletRequest request,Authentication auth) {
        if (!(auth.getPrincipal() instanceof SessionIdentity identity) ||
                auth.getAuthorities().stream().noneMatch(role->role.getAuthority().equals("ROLE_"+scope.toUpperCase(java.util.Locale.ROOT)))
                || !java.util.Set.of("admin","student","teacher").contains(scope)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        var session=request.getSession(false);
        if (session==null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var response=new SseEmitter(15*60*1000L);
        var subscriber=new Subscriber(course,lecture,identity.id(),identity.generation(),session.getId(),scope,response);
        if (!allowed(subscriber)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        UUID key=UUID.randomUUID();
        synchronized (subscribers) {
            if (subscribers.size()>=256) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
            subscribers.put(key,subscriber);
        }
        response.onCompletion(()->subscribers.remove(key));
        response.onTimeout(()->expire(key,subscriber));
        response.onError(error->subscribers.remove(key));
        send(key,subscriber,false);
        return response;
    }

    private void notifySubscribers(byte[] payload) {
        var event=json.readTree(payload);
        long course=event.path("courseId").asLong();
        long lecture=event.path("lectureId").asLong();
        subscribers.forEach((key,subscriber)->{
            if (subscriber.course()==course && subscriber.lecture()==lecture) send(key,subscriber,true);
        });
    }

    @Scheduled(fixedDelay=20000)
    void heartbeat() {
        subscribers.forEach((key,subscriber)->send(key,subscriber,false));
    }

    @EventListener(ContextClosedEvent.class)
    void closeStreams() {
        subscribers.forEach(this::expire);
    }

    private void send(UUID key,Subscriber subscriber,boolean event) {
        try {
            if (!allowed(subscriber)) {
                expire(key,subscriber);
                return;
            }
            subscriber.emitter().send(event ? SseEmitter.event().name("attendance-published").data("refresh")
                    : SseEmitter.event().comment("keepalive"));
        } catch (IOException | RuntimeException disconnected) {
            expire(key,subscriber);
        }
    }

    private boolean allowed(Subscriber subscriber) {
        boolean valid=db.sql("""
                SELECT EXISTS(SELECT 1 FROM users u JOIN SPRING_SESSION s ON s.PRINCIPAL_NAME=u.email
                    WHERE u.id=? AND u.auth_version=? AND u.status='ACTIVE' AND s.SESSION_ID=? AND s.EXPIRY_TIME>?)
                """).params(subscriber.user(),subscriber.version(),subscriber.session(),System.currentTimeMillis())
                .query(Boolean.class).single();
        if (!valid) return false;
        lectures.requireLecture(subscriber.course(),subscriber.lecture());
        if (subscriber.role().equals("student")) access.student(subscriber.course(),subscriber.user());
        if (subscriber.role().equals("teacher")) access.teacher(subscriber.course(),subscriber.user());
        return true;
    }

    private void expire(UUID key,Subscriber subscriber) {
        subscribers.remove(key,subscriber);
        subscriber.emitter().complete();
    }
}

@RestController
@Profile("attendance-events")
class AttendanceEventController {
    private final AttendanceEvents events;

    AttendanceEventController(AttendanceEvents events) {
        this.events=events;
    }

    @GetMapping(value="/api/v1/{scope}/courses/{course}/live/{lecture}/attendance/events",
            produces=MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter listen(@PathVariable String scope,@PathVariable long course,@PathVariable long lecture,
                      HttpServletRequest request,Authentication authentication) {
        return events.subscribe(scope,course,lecture,request,authentication);
    }
}
