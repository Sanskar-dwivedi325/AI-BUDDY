package com.aibuddy.lms.community;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Writes in-app notices in the transaction that makes the course change visible. */
@Component
public class CourseNotifications {
    private final JdbcClient db;

    public CourseNotifications(JdbcClient db) {
        this.db = db;
    }

    public void assigned(long course, long teacher) {
        // A pending teacher can see the notice after accepting their invitation.
        db.sql("INSERT INTO user_notifications(user_id,course_id,kind,label,target) VALUES (?,?,?,?,?)")
                .params(teacher, course, "TEACHER_ASSIGNED", "You were assigned a course",
                        "/teacher/courses/" + course).update();
    }

    public void students(long course, String kind, String label, String detail, String path) {
        studentNotices(course, kind, label, detail, path, null);
    }

    public void student(long course, long student, String kind, String label, String detail, String path) {
        studentNotices(course, kind, label, detail, path, student);
    }

    private void studentNotices(long course, String kind, String label, String detail, String path, Long student) {
        var insert = db.sql("""
                INSERT INTO user_notifications(user_id,course_id,kind,label,detail,target)
                SELECT u.id,c.id,:kind,:label,:detail,:target
                FROM enrollments e JOIN courses c ON c.id=e.course_id AND c.status='PUBLISHED'
                JOIN users u ON u.id=e.student_id AND u.role='STUDENT' AND u.status='ACTIVE'
                WHERE c.id=:course AND e.revoked_at IS NULL
                """ + (student == null ? "" : " AND u.id=:student"))
                .param("kind", kind).param("label", label).param("detail", detail)
                .param("target", "/student/courses/" + course + path).param("course", course);
        if (student != null) insert.param("student", student);
        insert.update();
    }

    public void teachers(long course, String kind, String label, String detail, String path) {
        db.sql("""
                INSERT INTO user_notifications(user_id,course_id,kind,label,detail,target)
                SELECT u.id,c.id,?,?,?,?
                FROM teacher_courses t JOIN courses c ON c.id=t.course_id AND c.status<>'ARCHIVED'
                JOIN users u ON u.id=t.teacher_id AND u.role='TEACHER' AND u.status='ACTIVE'
                WHERE c.id=? AND t.revoked_at IS NULL
                """).params(kind, label, detail, "/teacher/courses/" + course + path, course).update();
    }
}
