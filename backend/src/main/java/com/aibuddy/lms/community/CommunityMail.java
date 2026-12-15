package com.aibuddy.lms.community;

import java.net.URI;

import jakarta.mail.MessagingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@ConditionalOnWebApplication
@ConditionalOnProperty(name="ai-buddy.notifications.email-enabled",havingValue="true",matchIfMissing=true)
class CommunityMail {
    private static final Logger LOG = LoggerFactory.getLogger(CommunityMail.class);
    private record Delivery(String address,String label,String detail,String target,String subject,String course) {}
    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final JavaMailSender mail;
    private final URI origin;
    private final String from;

    CommunityMail(JdbcClient db,TransactionTemplate tx,JavaMailSender mail,
                  @Value("${ai-buddy.identity.from}") String from,
                  @Value("${ai-buddy.identity.web-origin}") URI origin) {
        this.db=db;
        this.tx=tx;
        this.mail=mail;
        this.from=from;
        this.origin=origin;
    }

    @Scheduled(fixedDelay=1000)
    void poll() {
        for (int sent=0; sent<10; sent++) {
            if (!Boolean.TRUE.equals(tx.execute(transaction -> {
                var next = db.sql("""
                        SELECT id FROM user_notifications WHERE email_available_at<=CURRENT_TIMESTAMP(6)
                        ORDER BY email_available_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
                        """).query(Long.class).optional();
                next.ifPresent(this::deliver);
                return next.isPresent();
            }))) return;
        }
    }

    private void deliver(long id) {
        var recipient = db.sql("""
                SELECT COALESCE(n.email_override,u.email),n.label,n.detail,n.target,n.kind,c.title
                FROM user_notifications n JOIN users u ON u.id=n.user_id LEFT JOIN courses c ON c.id=n.course_id
                WHERE n.id=? AND n.email_sent_at IS NULL AND
                  (n.kind<>'DISCUSSION_CREATED' OR EXISTS(SELECT 1 FROM discussion_threads t
                    WHERE t.id=CAST(SUBSTRING_INDEX(n.event_key,':',-1) AS UNSIGNED)
                      AND t.course_id=c.id AND t.hidden_at IS NULL)) AND
                  (n.email_override IS NOT NULL OR
                    (u.status='ACTIVE' AND u.deleted_at IS NULL AND u.verified_at IS NOT NULL
                      AND (n.course_id IS NULL OR (c.deleted_at IS NULL AND
                """ + CourseNotifications.COURSE_AUDIENCE + "))))")
                .param(id).query((row,index) -> new Delivery(row.getString(1),row.getString(2),row.getString(3),
                        row.getString(4),row.getString(5).equals("MAINTENANCE_NOTICE")
                        ? "Scheduled Server Maintenance Notice" : row.getString(2),row.getString(6))).optional();
        try {
            if (recipient.isPresent()) send(id,recipient.get());
            db.sql("""
                    UPDATE user_notifications SET email_available_at=NULL,email_override=NULL,
                           email_sent_at=IF(?,CURRENT_TIMESTAMP(6),email_sent_at) WHERE id=?
                    """).params(recipient.isPresent(),id).update();
        } catch (MailException | MessagingException failure) {
            LOG.warn("Notification {} email delivery failed ({})",id,failure.getClass().getSimpleName());
            db.sql("""
                    UPDATE user_notifications SET
                        email_available_at=IF(email_attempts>=9,NULL,TIMESTAMPADD(MINUTE,2,CURRENT_TIMESTAMP(6))),
                        email_override=IF(email_attempts>=9,NULL,email_override),
                        email_attempts=email_attempts+1 WHERE id=?
                    """).param(id).update();
        }
    }

    private void send(long id,Delivery item) throws MessagingException {
        var message=mail.createMimeMessage();
        var helper=new MimeMessageHelper(message,"UTF-8");
        helper.setFrom(from);
        helper.setTo(item.address());
        helper.setSubject(item.subject());
        String detail=item.detail()==null || item.detail().isBlank() ? "" : "\n\n" + item.detail();
        String course=item.course()==null ? "" : "\n\nCourse: " + item.course();
        helper.setText("AI Buddy\n\n" + item.label() + course + detail + "\n\nOpen in AI Buddy:\n"
                + origin.resolve(item.target()) + "\n\nThis is an automated notification.");
        message.setHeader("Message-ID","<notification-" + id + "@" + origin.getHost() + ">");
        mail.send(message);
    }
}
