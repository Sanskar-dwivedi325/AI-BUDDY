package com.aibuddy.lms.course;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class CourseInsights {
    enum Scope { STUDENT, TEACHER, ADMIN }

    record Contact(long id, String name, long courseId, String courseTitle, boolean hasPhoto) {}
    record Person(long id, String name, String email, long photoCourseId, boolean hasPhoto, long courseCount) {}
    record PersonProfile(Person person, List<Contact> courses) {}
    record Metrics(long students, long present, long absent, long unmarked, long completedLessons, long lessons,
                   long submittedQuizzes, long quizzes, long submittedAssignments, long releasedAssignments,
                   long assignments, Double averageQuizPercent, Double averageAssignmentPercent) {}
    record TeacherCoverage(long assigned, long unassigned) {}
    record Workload(long courseId, String courseTitle, String status, long students) {}
    record Analysis(String courseTitle, String studentName, Metrics metrics, TeacherCoverage teaching) {}

    private static final String TEACHER_SCOPE = """
            EXISTS (SELECT 1 FROM teacher_courses t
                    WHERE t.course_id=c.id AND t.teacher_id=:actor AND t.revoked_at IS NULL)
            """;
    private static final String STUDENT_SCOPE = """
            EXISTS (SELECT 1 FROM enrollments e
                    WHERE e.course_id=c.id AND e.student_id=:actor AND e.revoked_at IS NULL)
            """;
    private static final String STUDENT_CONTACTS = """
            JOIN teacher_courses r ON r.course_id=c.id AND r.revoked_at IS NULL
            JOIN users u ON u.id=r.teacher_id AND u.role='TEACHER' AND u.status='ACTIVE'
            """;
    private static final String STAFF_CONTACTS = """
            JOIN enrollments r ON r.course_id=c.id AND r.revoked_at IS NULL
            JOIN users u ON u.id=r.student_id AND u.role='STUDENT' AND u.status='ACTIVE'
            """;
    private static final String CONTACT_COLUMNS = """
            SELECT u.id,u.full_name,c.id AS course_id,c.title,u.profile_photo IS NOT NULL AS has_photo
            FROM courses c
            """;
    private final JdbcClient db;

    CourseInsights(JdbcClient db) {
        this.db = db;
    }

    List<Contact> contacts(Scope scope, long actor, long course, long after) {
        return contactsQuery(scope, actor, course, CONTACT_COLUMNS, " AND u.id>:after ORDER BY c.id DESC,u.id LIMIT :limit")
                .param("after", after).param("limit", course == 0 ? 12 : 24)
                .query(CourseInsights::contact).list();
    }

    List<Person> people(Scope scope, long actor, long after, String query, int limit) {
        String searchFields = scope == Scope.STUDENT ? "u.full_name,c.title" : "u.full_name,u.email,u.id,c.title";
        return contactsQuery(scope, actor, 0, PERSON_COLUMNS, """
                AND u.id>:after
                GROUP BY u.id,u.full_name,u.email,has_photo
                HAVING MAX(LOCATE(LOWER(:query),LOWER(CONCAT_WS(' ',
                """ + searchFields + "))))>0 ORDER BY u.id LIMIT :limit")
                .param("after", after).param("query", query.strip()).param("limit", limit).param("staff", scope != Scope.STUDENT)
                .query(CourseInsights::person).list();
    }

    private static final String PERSON_COLUMNS = """
            SELECT u.id,u.full_name,IF(:staff,u.email,NULL) AS student_email,
                MAX(c.id) AS photo_course_id,u.profile_photo IS NOT NULL AS has_photo,
                COUNT(DISTINCT c.id) AS course_count FROM courses c
            """;

    private static Person person(java.sql.ResultSet row, int index) throws java.sql.SQLException {
        return new Person(row.getLong("id"), row.getString("full_name"), row.getString("student_email"), row.getLong("photo_course_id"),
                row.getBoolean("has_photo"), row.getLong("course_count"));
    }

    @Transactional(readOnly = true)
    PersonProfile personProfile(Scope scope, long actor, long id, long after) {
        Person person = contactsQuery(scope, actor, 0, PERSON_COLUMNS,
                " AND u.id=:id GROUP BY u.id,u.full_name,u.email,has_photo")
                .param("id", id).param("staff", scope != Scope.STUDENT)
                .query(CourseInsights::person).optional().orElseThrow(CourseInsights::unavailable);
        List<Contact> courses = contactsQuery(scope, actor, 0, CONTACT_COLUMNS,
                " AND u.id=:id AND c.id>:after ORDER BY c.id LIMIT 24")
                .param("id", id).param("after", after).query(CourseInsights::contact).list();
        return new PersonProfile(person, courses);
    }

    private static Contact contact(java.sql.ResultSet row, int index) throws java.sql.SQLException {
        return new Contact(row.getLong("id"), row.getString("full_name"), row.getLong("course_id"),
                row.getString("title"), row.getBoolean("has_photo"));
    }

    byte[] photo(Scope scope, long actor, long course, long contact) {
        return contactsQuery(scope, actor, course, "SELECT u.profile_photo FROM courses c\n",
                " AND u.id=:contact AND u.profile_photo IS NOT NULL")
                .param("contact", contact).query((row, index) -> row.getBytes(1)).optional()
                .orElseThrow(CourseInsights::unavailable);
    }

    private JdbcClient.StatementSpec contactsQuery(Scope scope, long actor, long course, String select, String tail) {
        String relationship = scope == Scope.STUDENT ? STUDENT_CONTACTS : STAFF_CONTACTS;
        return bindScope(db.sql(select + relationship + " WHERE c.status='PUBLISHED'"
                + " AND (:course=0 OR c.id=:course) AND " + scopeRule(scope) + tail).param("course", course), scope, actor);
    }

    @Transactional(readOnly = true)
    Analysis analyze(Scope scope, long actor, long course, long student) {
        String title = course == 0 ? null : bindScope(db.sql("""
                SELECT c.title FROM courses c WHERE c.id=:course AND c.status='PUBLISHED' AND
                """ + scopeRule(scope)).param("course", course), scope, actor)
                .query(String.class).optional().orElseThrow(CourseInsights::unavailable);
        String studentName = student == 0 ? null : db.sql("""
                SELECT u.full_name FROM enrollments e JOIN users u ON u.id=e.student_id
                WHERE e.course_id=? AND e.student_id=? AND e.revoked_at IS NULL AND u.status='ACTIVE'
                """).params(course, student).query(String.class).optional().orElseThrow(CourseInsights::unavailable);
        Metrics metrics = bindScope(db.sql("""
                WITH roster AS (
                    SELECT c.id AS course_id,e.student_id FROM courses c
                    JOIN enrollments e ON e.course_id=c.id AND e.revoked_at IS NULL
                    JOIN users u ON u.id=e.student_id AND u.status='ACTIVE'
                    WHERE c.status='PUBLISHED' AND (:course=0 OR c.id=:course)
                      AND (:student=0 OR e.student_id=:student) AND
                """ + scopeRule(scope) + """
                ), attendance AS (
                    SELECT COUNT(CASE WHEN a.status='PRESENT' THEN 1 END) AS present_count,
                           COUNT(CASE WHEN a.status='ABSENT' THEN 1 END) AS absent_count,
                           COUNT(CASE WHEN a.status='UNMARKED' THEN 1 END) AS unmarked_count
                    FROM roster r JOIN live_lectures l ON l.course_id=r.course_id AND l.status<>'CANCELLED'
                    JOIN attendance_records a ON a.lecture_id=l.id AND a.student_id=r.student_id
                ), lesson_counts AS (
                    SELECT COUNT(*) AS lessons, COUNT(p.completed_at) AS completed_lessons
                    FROM roster r JOIN lessons l ON l.course_id=r.course_id
                    LEFT JOIN lesson_progress p ON p.lesson_id=l.id AND p.student_id=r.student_id
                    WHERE l.published_at IS NOT NULL AND l.deleted_at IS NULL
                ), quiz_counts AS (
                    SELECT COUNT(*) AS quizzes, SUM(submitted) AS submitted_quizzes,
                           AVG(best_percent) AS average_quiz_percent
                    FROM (
                        SELECT score IS NOT NULL AS submitted, score * 100.0 / NULLIF(max_points,0) AS best_percent
                        FROM (SELECT (SELECT MAX(a.score) FROM quiz_attempts a
                            WHERE a.quiz_id=q.id AND a.student_id=r.student_id AND a.submitted_at IS NOT NULL
                        ) AS score, COALESCE(q.max_points,JSON_LENGTH(q.questions)) AS max_points
                        FROM roster r JOIN quizzes q ON q.course_id=r.course_id AND q.published_at IS NOT NULL AND q.deleted_at IS NULL
                        ) online_quiz
                        UNION ALL
                        SELECT s.id IS NOT NULL, CASE WHEN s.released_at IS NOT NULL THEN s.marks*100.0/a.max_marks END
                        FROM roster r JOIN assignments a ON a.course_id=r.course_id AND a.published_at IS NOT NULL AND a.deleted_at IS NULL
                          AND a.assessment_kind='QUIZ'
                        LEFT JOIN assignment_submissions s ON s.id=(
                            SELECT latest.id FROM assignment_submissions latest
                            WHERE latest.assignment_id=a.id AND latest.student_id=r.student_id
                            ORDER BY latest.number DESC LIMIT 1
                        )
                    ) AS grades
                ), assignment_counts AS (
                    SELECT COUNT(*) AS assignments, COUNT(s.id) AS submitted_assignments,
                           COUNT(s.released_at) AS released_assignments,
                           AVG(CASE WHEN s.released_at IS NOT NULL
                               THEN s.marks * 100.0 / NULLIF(a.max_marks,0) END) AS average_assignment_percent
                    FROM roster r JOIN assignments a ON a.course_id=r.course_id AND a.published_at IS NOT NULL AND a.deleted_at IS NULL
                      AND a.assessment_kind='ASSIGNMENT'
                    LEFT JOIN assignment_submissions s ON s.id=(
                        SELECT latest.id FROM assignment_submissions latest
                        WHERE latest.assignment_id=a.id AND latest.student_id=r.student_id
                        ORDER BY latest.number DESC LIMIT 1
                    )
                )
                SELECT (SELECT COUNT(DISTINCT student_id) FROM roster) AS students,
                       attendance.*, lesson_counts.*, quiz_counts.*, assignment_counts.*
                FROM attendance CROSS JOIN lesson_counts CROSS JOIN quiz_counts CROSS JOIN assignment_counts
                """).param("course", course).param("student", student), scope, actor)
                .query((row, index) -> new Metrics(row.getLong("students"), row.getLong("present_count"),
                        row.getLong("absent_count"), row.getLong("unmarked_count"), row.getLong("completed_lessons"),
                        row.getLong("lessons"), row.getLong("submitted_quizzes"), row.getLong("quizzes"),
                        row.getLong("submitted_assignments"), row.getLong("released_assignments"),
                        row.getLong("assignments"), row.getObject("average_quiz_percent", Double.class),
                        row.getObject("average_assignment_percent", Double.class))).single();
        return new Analysis(title, studentName, metrics, scope == Scope.ADMIN && course == 0 ? teacherCoverage() : null);
    }

    List<Workload> workload(long teacher, long after) {
        return db.sql("""
                SELECT c.id,c.title,c.status,COUNT(u.id) AS students FROM teacher_courses t
                JOIN courses c ON c.id=t.course_id AND c.status<>'ARCHIVED'
                LEFT JOIN enrollments e ON e.course_id=c.id AND e.revoked_at IS NULL
                LEFT JOIN users u ON u.id=e.student_id AND u.status='ACTIVE'
                WHERE t.teacher_id=? AND t.revoked_at IS NULL AND c.id>?
                GROUP BY c.id,c.title,c.status ORDER BY c.id LIMIT 24
                """).params(teacher, after).query((row, index) -> new Workload(row.getLong("id"), row.getString("title"),
                row.getString("status"), row.getLong("students"))).list();
    }

    List<Workload> enrollmentReport(long after) {
        return db.sql("""
                SELECT c.id,c.title,c.status,COUNT(u.id) AS students FROM courses c
                LEFT JOIN enrollments e ON e.course_id=c.id AND e.revoked_at IS NULL
                LEFT JOIN users u ON u.id=e.student_id AND u.status='ACTIVE'
                WHERE c.status='PUBLISHED' AND c.id>?
                GROUP BY c.id,c.title,c.status ORDER BY c.id LIMIT 24
                """).param(after).query((row, index) -> new Workload(row.getLong("id"), row.getString("title"),
                        row.getString("status"), row.getLong("students"))).list();
    }

    private TeacherCoverage teacherCoverage() {
        return db.sql("""
                SELECT COUNT(*) AS total, COUNT(CASE WHEN EXISTS (
                    SELECT 1 FROM teacher_courses t JOIN courses c ON c.id=t.course_id AND c.status<>'ARCHIVED'
                    WHERE t.teacher_id=u.id AND t.revoked_at IS NULL) THEN 1 END) AS assigned
                FROM users u WHERE u.role='TEACHER' AND u.status='ACTIVE'
                """).query((row, index) -> new TeacherCoverage(row.getLong("assigned"),
                row.getLong("total") - row.getLong("assigned"))).single();
    }

    private static JdbcClient.StatementSpec bindScope(JdbcClient.StatementSpec statement, Scope scope, long actor) {
        return scope == Scope.ADMIN ? statement : statement.param("actor", actor);
    }

    private static String scopeRule(Scope scope) {
        return switch (scope) {
            case STUDENT -> STUDENT_SCOPE;
            case TEACHER -> TEACHER_SCOPE;
            case ADMIN -> "TRUE\n";
        };
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "This course or participant is unavailable.");
    }
}
