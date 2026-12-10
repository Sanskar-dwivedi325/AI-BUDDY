package com.aibuddy.lms.community;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Optional delivery; in-app notices are written atomically whether or not email is enabled. */
@Component
@Profile({"local & communication-email", "!local & communication-email-external"})
@ConditionalOnWebApplication
class CommunityMail {
    private record Job(String id,long notice) {}
    private record Recipient(String address) {}
    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final JavaMailSender mail;
    private final String from;

    CommunityMail(JdbcClient db,TransactionTemplate tx,ObjectMapper json,JavaMailSender mail,
                  @Value("${ai-buddy.identity.from}") String from) {
        this.db=db;
        this.tx=tx;
        this.json=json;
        this.mail=mail;
        this.from=from;
    }

    @Scheduled(fixedDelay=3000)
    void poll() {
        tx.executeWithoutResult(transaction->db.sql("""
                SELECT id,payload FROM outbox_events
                WHERE event_type='COMMUNITY_NOTIFICATION' AND published_at IS NULL AND attempts<10
                  AND available_at<=UTC_TIMESTAMP(6)
                ORDER BY available_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
                """).query((row,index)->new Job(row.getString(1),
                json.readTree(row.getString(2)).path("notificationId").asLong())).optional().ifPresent(this::send));
    }

    private void send(Job job) {
        var recipient=db.sql("""
                SELECT u.email FROM user_notifications n JOIN users u ON u.id=n.user_id
                JOIN courses c ON c.id=n.course_id
                WHERE n.id=? AND n.email_sent_at IS NULL AND u.status='ACTIVE' AND u.verified_at IS NOT NULL
                  AND DATE_ADD(n.created_at,INTERVAL 1 MONTH)>CURRENT_TIMESTAMP(6)
                  AND ((u.role='STUDENT' AND c.status='PUBLISHED' AND EXISTS(SELECT 1 FROM enrollments e
                          WHERE e.student_id=u.id AND e.course_id=c.id AND e.revoked_at IS NULL))
                        OR (u.role='TEACHER' AND c.status<>'ARCHIVED' AND EXISTS(SELECT 1 FROM teacher_courses t
                          WHERE t.teacher_id=u.id AND t.course_id=c.id AND t.revoked_at IS NULL)))
                """).param(job.notice()).query((row,index)->new Recipient(row.getString(1))).optional();
        try {
            if (recipient.isPresent()) {
                var message=new SimpleMailMessage();
                message.setFrom(from);
                message.setTo(recipient.get().address());
                message.setSubject("New AI Buddy course notification");
                message.setText("Sign in to AI Buddy and open Notifications to see the update.");
                mail.send(message);
                db.sql("UPDATE user_notifications SET email_sent_at=CURRENT_TIMESTAMP(6) WHERE id=?")
                        .param(job.notice()).update();
            }
            db.sql("UPDATE outbox_events SET published_at=UTC_TIMESTAMP(6) WHERE id=?").param(job.id()).update();
        } catch (MailException unavailable) {
            db.sql("UPDATE outbox_events SET attempts=attempts+1, available_at=TIMESTAMPADD(MINUTE,2,UTC_TIMESTAMP(6)) WHERE id=?")
                    .param(job.id()).update();
        }
    }
}
