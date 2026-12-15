package com.aibuddy.lms.community;

import java.sql.Types;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Persists the inbox row and its delivery state together in the caller's transaction. */
@Component
public class CourseNotifications {
    private static final String STUDENT = """
            u.role='STUDENT' AND c.status='PUBLISHED' AND EXISTS(SELECT 1 FROM enrollments e
                WHERE e.student_id=u.id AND e.course_id=c.id AND e.revoked_at IS NULL)
            """;
    private static final String TEACHER = """
            u.role='TEACHER' AND c.status<>'ARCHIVED' AND EXISTS(SELECT 1 FROM teacher_courses t
                WHERE t.teacher_id=u.id AND t.course_id=c.id AND t.revoked_at IS NULL)
            """;
    static final String COURSE_AUDIENCE = "((" + STUDENT + ") OR (" + TEACHER + "))";
    private final JdbcClient db;

    public CourseNotifications(JdbcClient db) {
        this.db = db;
    }

    public void assigned(long course, long teacher) {
        db.sql("""
                INSERT INTO user_notifications(user_id,course_id,kind,label,target,email_available_at)
                VALUES (?,?,?,?,?,CURRENT_TIMESTAMP(6))
                """).params(teacher,course,"TEACHER_ASSIGNED","You were assigned a course",
                "/teacher/courses/" + course).update();
    }

    public void students(long course, String kind, String label, String detail, String path) {
        students(course,kind,label,detail,path,UUID.randomUUID().toString());
    }

    public void students(long course, String kind, String label, String detail, String path, String event) {
        courseNotice(course,kind,label,detail,path,event,null,0,STUDENT);
    }

    public void student(long course, long student, String kind, String label, String detail, String path) {
        courseNotice(course,kind,label,detail,path,UUID.randomUUID().toString(),null,student,
                STUDENT + " AND u.id=:user");
    }

    public void teachers(long course, String kind, String label, String detail, String path) {
        courseNotice(course,kind,label,detail,path,UUID.randomUUID().toString(),null,0,TEACHER);
    }

    void discussion(long course, long thread, long author, String title) {
        courseNotice(course,"DISCUSSION_CREATED","New course discussion",title,"/discussions/" + thread,
                "discussion:" + thread,null,author,COURSE_AUDIENCE + " AND u.id<>:user");
    }

    void participant(long user, long course, String kind, String label, String path, Long message) {
        String prefix = path.startsWith("/teacher/") ? "/teacher/courses/" : "/student/courses/";
        courseNotice(course,kind,label,null,path.substring(prefix.length() + Long.toString(course).length()),
                message == null ? UUID.randomUUID().toString() : "message:" + message,message,user,
                COURSE_AUDIENCE + " AND u.id=:user");
    }

    private void courseNotice(long course,String kind,String label,String detail,String path,String event,Long message,
                              long user,String audience) {
        var write = db.sql("""
                INSERT INTO user_notifications(user_id,course_id,kind,label,detail,target,event_key,message_id,email_available_at)
                SELECT u.id,c.id,:kind,:label,:detail,CONCAT('/',LOWER(u.role),'/courses/',c.id,:path),
                       :event,:message,CURRENT_TIMESTAMP(6)
                FROM users u JOIN courses c ON c.id=:course AND c.deleted_at IS NULL
                WHERE u.status='ACTIVE' AND
                """ + audience + " ON DUPLICATE KEY UPDATE event_key=user_notifications.event_key")
                .param("course",course).param("kind",kind).param("label",label).param("path",path)
                .param("detail",detail,Types.VARCHAR).param("event",event).param("message",message,Types.BIGINT);
        if (user != 0) write.param("user",user);
        write.update();
    }

    public void certificate(long student,long course,String id,String title,boolean revoked) {
        db.sql("""
                INSERT INTO user_notifications(user_id,course_id,kind,label,detail,target,event_key,email_available_at)
                SELECT u.id,NULL,?,?,?,?,?,CURRENT_TIMESTAMP(6) FROM users u
                WHERE u.id=? AND u.role='STUDENT' AND u.deleted_at IS NULL
                ON DUPLICATE KEY UPDATE event_key=user_notifications.event_key
                """).params(revoked ? "CERTIFICATE_REVOKED" : "CERTIFICATE_ISSUED",
                revoked ? "Certificate access revoked" : "Certificate issued",title,
                "/student/courses/" + course + "/certificates",
                "certificate:" + (revoked ? "revoked:" : "issued:") + id,student).update();
    }

    public void accessChanged(long user, String label, String detail, String path) {
        db.sql("""
                INSERT INTO user_notifications(user_id,kind,label,detail,target,email_available_at,email_override)
                SELECT id,'USER_ACCESS_CHANGED',?,?,?,CURRENT_TIMESTAMP(6),IF(verified_at IS NULL,NULL,email)
                FROM users WHERE id=?
                """).params(label,detail,path,user).update();
    }

    public void courseAccessRevoked(long user,long course,String label) {
        db.sql("""
                INSERT INTO user_notifications(user_id,kind,label,detail,target,email_available_at)
                SELECT u.id,'USER_ACCESS_CHANGED',?,c.title,'/contact',CURRENT_TIMESTAMP(6)
                FROM users u JOIN courses c ON c.id=? WHERE u.id=? AND u.status='ACTIVE'
                """).params(label,course,user).update();
    }

    void maintenance(String publication, String event, String kind, String label, String detail, String path) {
        db.sql("""
                INSERT INTO user_notifications(user_id,kind,label,detail,target,event_key,email_available_at)
                SELECT u.id,:kind,:label,:detail,:path,:event,CURRENT_TIMESTAMP(6)
                FROM users u WHERE u.status='ACTIVE' AND u.deleted_at IS NULL AND
                  (:publication=:event OR EXISTS(SELECT 1 FROM user_notifications n
                    WHERE n.user_id=u.id AND n.event_key=:publication))
                ON DUPLICATE KEY UPDATE event_key=user_notifications.event_key
                """).param("publication",publication).param("event",event).param("kind",kind).param("label",label)
                .param("detail",detail).param("path",path).update();
    }
}
