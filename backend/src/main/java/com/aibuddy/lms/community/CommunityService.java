package com.aibuddy.lms.community;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import com.aibuddy.lms.course.CourseAccess;

@Service
class CommunityService {
    record Thread(long id,String title,String body,String author,Instant createdAt) {}
    record Reply(long id,String body,String author,Instant createdAt) {}
    record Discussion(Thread thread,List<Reply> replies) {}
    record Person(long id,String name) {}
    record Message(long id,long senderId,String sender,String body,Instant createdAt) {}
    record Report(long id,long courseId,long threadId,String title,String body,String reason) {}
    record Notice(long id,String label,String courseTitle,String detail,String sender,String preview,
                  String target,Instant createdAt,boolean read) {}
    private final JdbcClient db;
    private final CourseAccess access;
    private final TransactionTemplate tx;

    CommunityService(JdbcClient db,CourseAccess access,TransactionTemplate tx) {
        this.db=db;
        this.access=access;
        this.tx=tx;
    }

    void course(long course,long user,boolean teacher) {
        if (teacher) access.teacher(course,user);
        else access.student(course,user);
    }

    void lockCourse(long course) {
        db.sql("SELECT id FROM courses WHERE id=? FOR UPDATE").param(course).query(Long.class)
                .optional().orElseThrow(CommunityService::missing);
    }

    void limit(long user,String kind,int max) {
        long bucket=Math.floorDiv(Instant.now().getEpochSecond(),600)*600;
        Integer count=tx.execute(status->{
            db.sql("""
                    INSERT INTO community_rate_limits (user_id,kind,bucket_start,attempts) VALUES (?,?,?,1)
                    ON DUPLICATE KEY UPDATE attempts=LEAST(attempts+1,?)
                    """).params(user,kind,bucket,max+1).update();
            return db.sql("SELECT attempts FROM community_rate_limits WHERE user_id=? AND kind=? AND bucket_start=?")
                    .params(user,kind,bucket).query(Integer.class).single();
        });
        if (count==null || count>max) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Try again later.");
    }

    @Scheduled(fixedDelay = 600000)
    void expireLimits() {
        db.sql("DELETE FROM community_rate_limits WHERE bucket_start < ?")
                .param(Instant.now().minusSeconds(1800).getEpochSecond()).update();
    }

    List<Thread> threads(long course,long actor,boolean teacher,long before) {
        course(course,actor,teacher);
        return db.sql("""
                SELECT t.id,t.title,t.body,u.full_name,t.created_at FROM discussion_threads t
                JOIN users u ON u.id=t.author_id
                WHERE t.course_id=? AND t.hidden_at IS NULL AND (?=0 OR t.id<?)
                ORDER BY t.id DESC LIMIT 30
                """).params(course,before,before).query(CommunityService::thread).list();
    }

    Discussion discussion(long course,long id,long actor,boolean teacher,long beforeReply) {
        course(course,actor,teacher);
        Thread thread=db.sql("""
                SELECT t.id,t.title,t.body,u.full_name,t.created_at FROM discussion_threads t JOIN users u ON u.id=t.author_id
                WHERE t.course_id=? AND t.id=? AND t.hidden_at IS NULL
                """).params(course,id).query(CommunityService::thread).optional().orElseThrow(CommunityService::missing);
        var replies=db.sql("""
                SELECT r.id,r.body,u.full_name,r.created_at FROM discussion_replies r JOIN users u ON u.id=r.author_id
                WHERE r.thread_id=? AND (?=0 OR r.id<?) ORDER BY r.id DESC LIMIT 50
                """).params(id,beforeReply,beforeReply).query((row,index)->new Reply(row.getLong(1),row.getString(2),
                row.getString(3),row.getTimestamp(4).toInstant())).list();
        return new Discussion(thread,replies);
    }

    @Transactional
    public long create(long course,long actor,boolean teacher,String title,String body) {
        lockCourse(course);
        course(course,actor,teacher);
        var key=new GeneratedKeyHolder();
        db.sql("INSERT INTO discussion_threads (course_id,author_id,title,body) VALUES (?,?,?,?)")
                .params(course,actor,title.strip(),body.strip()).update(key,"id");
        return key.getKey().longValue();
    }

    @Transactional
    public void reply(long course,long id,long actor,boolean teacher,String body) {
        lockCourse(course);
        course(course,actor,teacher);
        long author=threadOwner(course,id);
        db.sql("INSERT INTO discussion_replies(thread_id,author_id,body) VALUES (?,?,?)")
                .params(id,actor,body.strip()).update();
        if (actor!=author) {
            String role=db.sql("SELECT role FROM users WHERE id=? AND status='ACTIVE'").param(author)
                    .query(String.class).optional().orElse("");
            if (role.equals("STUDENT") || role.equals("TEACHER")) notifyUser(author,course,"DISCUSSION_REPLY",
                    "A course discussion received a reply.", prefix(role.equals("TEACHER"),course)+"/discussions/"+id, null);
        }
    }

    @Transactional
    public void report(long course,long id,long actor,boolean teacher,String reason) {
        lockCourse(course);
        course(course,actor,teacher);
        threadOwner(course,id);
        try {
            db.sql("INSERT INTO discussion_reports(thread_id,reporter_id,reason) VALUES (?,?,?)")
                    .params(id,actor,reason.strip()).update();
        } catch (DuplicateKeyException ignored) { /* a report is idempotent per reporter */ }
    }

    @Transactional
    public void hide(long course,long id,long teacher,String note) {
        lockCourse(course);
        access.teacher(course,teacher);
        if (hideThread(course,id,teacher,note)==0) throw missing();
        db.sql("""
                UPDATE discussion_reports SET decision='HIDE',moderator_id=?,moderator_note=?,resolved_at=CURRENT_TIMESTAMP(6)
                WHERE thread_id=? AND resolved_at IS NULL
                """).params(teacher,note.strip(),id).update();
    }

    List<Report> reports(long before) {
        return db.sql("""
                SELECT r.id,t.course_id,t.id,t.title,t.body,r.reason
                FROM discussion_reports r JOIN discussion_threads t ON t.id=r.thread_id
                WHERE r.resolved_at IS NULL AND (?=0 OR r.id<?) ORDER BY r.id DESC LIMIT 30
                """).params(before,before).query((row,index)->new Report(row.getLong(1),row.getLong(2),row.getLong(3),
                row.getString(4),row.getString(5),row.getString(6))).list();
    }

    @Transactional
    public void decide(long id,long admin,boolean hide,String note) {
        var scope=db.sql("""
                SELECT t.course_id,t.id FROM discussion_reports r JOIN discussion_threads t ON t.id=r.thread_id
                WHERE r.id=?
                """).param(id).query((row,index)->new long[]{row.getLong(1),row.getLong(2)})
                .optional().orElseThrow(CommunityService::missing);
        lockCourse(scope[0]);
        int changed=db.sql("""
                UPDATE discussion_reports SET decision=?,moderator_id=?,moderator_note=?,resolved_at=CURRENT_TIMESTAMP(6)
                WHERE id=? AND resolved_at IS NULL
                """).params(hide?"HIDE":"KEEP",admin,note.strip(),id).update();
        if (changed==0) throw new ResponseStatusException(HttpStatus.CONFLICT,"This report was already decided.");
        if (hide) hideThread(scope[0],scope[1],admin,note);
    }

    List<Person> contacts(long course,long actor,boolean teacher,long after) {
        course(course,actor,teacher);
        String relation=teacher
                ? "JOIN enrollments r ON r.student_id=u.id"
                : "JOIN teacher_courses r ON r.teacher_id=u.id";
        return db.sql("SELECT u.id,u.full_name FROM users u "+relation+" "+"""
                WHERE r.course_id=? AND r.revoked_at IS NULL AND u.status='ACTIVE' AND u.role=? AND u.id>?
                ORDER BY u.id LIMIT 50
                """).params(course,teacher?"STUDENT":"TEACHER",after)
                .query((row,index)->new Person(row.getLong(1),row.getString(2))).list();
    }

    List<Message> messages(long course,long actor,boolean teacher,long peer,long before) {
        course(course,actor,teacher);
        course(course,peer,!teacher);
        return db.sql("""
                SELECT m.id,m.sender_id,u.full_name,m.body,m.created_at FROM course_messages m JOIN users u ON u.id=m.sender_id
                WHERE m.course_id=? AND ((m.sender_id=? AND m.recipient_id=?) OR (m.sender_id=? AND m.recipient_id=?))
                  AND (?=0 OR m.id<?) ORDER BY m.id DESC LIMIT 50
                """).params(course,actor,peer,peer,actor,before,before).query((row,index)->new Message(row.getLong(1),
                row.getLong(2),row.getString(3),row.getString(4),row.getTimestamp(5).toInstant())).list();
    }

    @Transactional
    public void readConversation(long course,long actor,boolean teacher,long peer,long through) {
        course(course,actor,teacher);
        course(course,peer,!teacher);
        db.sql("""
                UPDATE user_notifications n
                JOIN course_messages seen ON seen.id=:through AND seen.course_id=n.course_id
                    AND ((seen.sender_id=:peer AND seen.recipient_id=:actor)
                      OR (seen.sender_id=:actor AND seen.recipient_id=:peer))
                LEFT JOIN course_messages m ON m.id=n.message_id
                SET n.read_at=CURRENT_TIMESTAMP(6)
                WHERE n.user_id=:actor AND n.course_id=:course AND n.read_at IS NULL
                  AND ((m.course_id=:course AND m.sender_id=:peer AND m.recipient_id=:actor AND m.id<=seen.id)
                    OR (n.message_id IS NULL AND n.kind IN ('COURSE_MESSAGE','ASSISTANT_HELP')
                        AND n.target=:target))
                """).param("through",through).param("peer",peer).param("actor",actor).param("course",course)
                .param("target",prefix(teacher,course)+"/messages?with="+peer).update();
    }

    @Transactional
    public void send(long course,long actor,boolean teacher,long recipient,String body) {
        lockCourse(course);
        course(course,actor,teacher);
        course(course,recipient,!teacher);
        deliver(course,actor,recipient,!teacher,body.strip(),"COURSE_MESSAGE","You have a new course message.");
    }

    void deliver(long course,long sender,long recipient,boolean recipientTeacher,String body,String kind,String label) {
        var key = new GeneratedKeyHolder();
        db.sql("INSERT INTO course_messages(course_id,sender_id,recipient_id,body) VALUES (?,?,?,?)")
                .params(course,sender,recipient,body).update(key,"id");
        notifyUser(recipient,course,kind,label,prefix(recipientTeacher,course)+"/messages?with="+sender,
                key.getKey().longValue());
    }

    List<Notice> notices(long user,long before) {
        return visibleNotices(user,"""
                SELECT n.id,n.label,c.title,n.detail,s.full_name,
                       CASE WHEN CHAR_LENGTH(m.body)>160 THEN CONCAT(LEFT(m.body,160),'…') ELSE m.body END AS preview,
                       n.target,n.created_at,n.read_at
                ""","AND (:before=0 OR n.id<:before) ORDER BY n.id DESC LIMIT 30")
                .param("before",before).query((row,index)->new Notice(row.getLong(1),row.getString(2),
                row.getString(3),row.getString(4),row.getString(5),row.getString(6),row.getString(7),
                row.getTimestamp(8).toInstant(),row.getTimestamp(9)!=null)).list();
    }

    boolean hasUnread(long user) {
        return visibleNotices(user,"SELECT 1","AND n.read_at IS NULL LIMIT 1")
                .query(Integer.class).optional().isPresent();
    }

    private JdbcClient.StatementSpec visibleNotices(long user,String select,String tail) {
        return db.sql(select + " " + """
                FROM user_notifications n
                JOIN users u ON u.id=n.user_id
                JOIN courses c ON c.id=n.course_id
                LEFT JOIN course_messages m ON m.id=n.message_id AND m.course_id=c.id AND m.recipient_id=u.id
                  AND ((u.role='STUDENT' AND EXISTS(SELECT 1 FROM teacher_courses t
                        WHERE t.teacher_id=m.sender_id AND t.course_id=c.id AND t.revoked_at IS NULL))
                    OR (u.role='TEACHER' AND EXISTS(SELECT 1 FROM enrollments e
                        WHERE e.student_id=m.sender_id AND e.course_id=c.id AND e.revoked_at IS NULL)))
                  AND EXISTS(SELECT 1 FROM users sender WHERE sender.id=m.sender_id AND sender.status='ACTIVE'
                    AND sender.role=IF(u.role='STUDENT','TEACHER','STUDENT'))
                LEFT JOIN users s ON s.id=m.sender_id
                WHERE n.user_id=:user AND u.status='ACTIVE'
                  AND DATE_ADD(n.created_at,INTERVAL 1 MONTH)>CURRENT_TIMESTAMP(6) AND
                  ((u.role='STUDENT' AND c.status='PUBLISHED' AND EXISTS(SELECT 1 FROM enrollments e
                      WHERE e.student_id=u.id AND e.course_id=c.id AND e.revoked_at IS NULL))
                   OR (u.role='TEACHER' AND c.status<>'ARCHIVED' AND EXISTS(SELECT 1 FROM teacher_courses t
                      WHERE t.teacher_id=u.id AND t.course_id=c.id AND t.revoked_at IS NULL)))
                AND (n.message_id IS NULL OR m.id IS NOT NULL)
                """ + tail).param("user",user);
    }

    @Scheduled(initialDelay=300000,fixedDelay=300000)
    void expireNotices() {
        db.sql("""
                DELETE FROM user_notifications
                WHERE created_at<=CURRENT_TIMESTAMP(6)-INTERVAL 27 DAY
                  AND DATE_ADD(created_at,INTERVAL 1 MONTH)<=CURRENT_TIMESTAMP(6)
                ORDER BY created_at,id LIMIT 1000
                """).update();
    }

    @Transactional
    public void read(long user,long id) {
        db.sql("UPDATE user_notifications SET read_at=CURRENT_TIMESTAMP(6) WHERE user_id=? AND id=? AND read_at IS NULL")
                .params(user,id).update();
    }

    private void notifyUser(long user,long course,String type,String label,String path,Long message) {
        var key=new GeneratedKeyHolder();
        db.sql("""
                INSERT INTO user_notifications(user_id,course_id,kind,label,target,message_id)
                VALUES (:user,:course,:kind,:label,:target,:message)
                """).param("user",user).param("course",course).param("kind",type).param("label",label)
                .param("target",path).param("message",message,java.sql.Types.BIGINT).update(key,"id");
        long id=key.getKey().longValue();
        db.sql("""
                INSERT INTO outbox_events(id,event_type,aggregate_id,payload,occurred_at,available_at)
                VALUES (?,'COMMUNITY_NOTIFICATION',?,JSON_OBJECT('notificationId',?),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """).params(UUID.randomUUID().toString(),Long.toString(id),id).update();
    }

    private long threadOwner(long course,long id) {
        return db.sql("SELECT author_id FROM discussion_threads WHERE id=? AND course_id=? AND hidden_at IS NULL")
                .params(id,course).query(Long.class).optional().orElseThrow(CommunityService::missing);
    }

    private int hideThread(long course,long id,long actor,String note) {
        return db.sql("""
                UPDATE discussion_threads SET hidden_at=CURRENT_TIMESTAMP(6),hidden_by=?,moderation_note=?
                WHERE id=? AND course_id=? AND hidden_at IS NULL
                """).params(actor,note.strip(),id,course).update();
    }

    private static Thread thread(java.sql.ResultSet row,int index) throws java.sql.SQLException {
        return new Thread(row.getLong(1),row.getString(2),row.getString(3),row.getString(4),row.getTimestamp(5).toInstant());
    }

    private static String prefix(boolean teacher,long course) {
        return (teacher?"/teacher":"/student")+"/courses/"+course;
    }

    static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND,"Not available for this account.");
    }
}
