package com.aibuddy.lms.course;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Resource checks shared by course-owned modules. Role endpoints also have Spring Security guards. */
@Component
public class CourseAccess {
    private final JdbcClient db;

    public CourseAccess(JdbcClient db) {
        this.db = db;
    }

    public void teacher(long course, long actor) {
        check("""
                SELECT 1 FROM teacher_courses t JOIN courses c ON c.id=t.course_id
                JOIN users u ON u.id=t.teacher_id AND u.role='TEACHER' AND u.status='ACTIVE'
                WHERE c.id=? AND t.teacher_id=? AND t.revoked_at IS NULL AND c.status<>'ARCHIVED'
                """, course, actor);
    }

    public void staff(long course, long actor, boolean writable) {
        check("""
                SELECT 1 FROM courses c JOIN users u ON u.id=? AND u.status='ACTIVE'
                WHERE c.id=? AND c.deleted_at IS NULL AND (
                    (u.role='ADMIN' AND (NOT ? OR c.status<>'ARCHIVED'))
                    OR (u.role='TEACHER' AND c.status<>'ARCHIVED' AND EXISTS (
                        SELECT 1 FROM teacher_courses t WHERE t.course_id=c.id AND t.teacher_id=u.id
                          AND t.revoked_at IS NULL)))
                """ + (writable ? " FOR UPDATE" : ""), actor, course, writable);
    }

    public void student(long course, long actor) {
        check("""
                SELECT 1 FROM enrollments e JOIN courses c ON c.id=e.course_id
                JOIN users u ON u.id=e.student_id AND u.role='STUDENT' AND u.status='ACTIVE'
                WHERE c.id=? AND e.student_id=? AND e.revoked_at IS NULL AND c.status='PUBLISHED'
                """, course, actor);
    }

    private void check(String query, Object... parameters) {
        if (db.sql(query).params(parameters).query(Integer.class).optional().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Course not available for this account.");
        }
    }
}
