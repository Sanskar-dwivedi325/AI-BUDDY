package com.aibuddy.lms.course;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import com.aibuddy.lms.IndiaTime;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import com.aibuddy.lms.community.CourseNotifications;

import static com.aibuddy.lms.course.CourseModels.*;

@Service
public class CourseService {
    private static final int PAGE_SIZE = 24;
    private static final String ACTIVE_ENROLLMENT = """
            EXISTS (SELECT 1 FROM enrollments e WHERE e.course_id = c.id AND e.student_id = :actor
                    AND e.revoked_at IS NULL)
            """;
    private static final String ASSIGNED = """
            EXISTS (SELECT 1 FROM teacher_courses t WHERE t.course_id = c.id AND t.teacher_id = :actor
                    AND t.revoked_at IS NULL)
            """;
    private static final String STUDENT_COUNT = """
            (SELECT COUNT(*) FROM enrollments e JOIN users u ON u.id = e.student_id
              WHERE e.course_id = c.id AND e.revoked_at IS NULL AND u.status = 'ACTIVE')
            """;
    private static final String COURSE_TEACHERS = """
            (SELECT GROUP_CONCAT(u.full_name ORDER BY u.full_name SEPARATOR ', ')
             FROM teacher_courses t JOIN users u ON u.id=t.teacher_id
             WHERE t.course_id=c.id AND t.revoked_at IS NULL AND u.status='ACTIVE' AND u.role='TEACHER')
            """;
    private static final String STUDENT_COURSE_COUNT = """
            (SELECT COUNT(*) FROM enrollments e
             JOIN courses c ON c.id=e.course_id AND c.status='PUBLISHED'
             WHERE e.student_id=u.id AND e.revoked_at IS NULL)
            """;
    private static final String TEACHER_COURSE_COUNT = """
            (SELECT COUNT(*) FROM teacher_courses t
             JOIN courses c ON c.id=t.course_id AND c.status<>'ARCHIVED'
             WHERE t.teacher_id=u.id AND t.revoked_at IS NULL)
            """;
    private final JdbcClient db;
    private final CourseNotifications notifications;

    public CourseService(JdbcClient db, CourseNotifications notifications) {
        this.db = db;
        this.notifications = notifications;
    }

    List<Course> list(Scope scope, Long actor, long before, String query) {
        return list(scope, actor, before, query, PAGE_SIZE);
    }

    List<Course> popular(Long actor) {
        return courses(Scope.PUBLIC, actor, "ORDER BY " + STUDENT_COUNT + " DESC,c.id DESC LIMIT 8")
                .query(CourseService::course).list();
    }

    List<Course> adminList(long before, String query, boolean archived) {
        return list(Scope.ADMIN, null, before, query, PAGE_SIZE, archived);
    }

    private List<Course> list(Scope scope, Long actor, long before, String query, int limit) {
        return list(scope, actor, before, query, limit, false);
    }

    private List<Course> list(Scope scope, Long actor, long before, String query, int limit, boolean archived) {
        String lifecycle = scope != Scope.ADMIN ? "" : archived
                ? "AND c.status='ARCHIVED' " : "AND c.status<>'ARCHIVED' ";
        return courses(scope, actor, lifecycle + """
                AND (:before = 0 OR c.id < :before)
                AND (:query = '' OR LOCATE(:query, CONCAT_WS(' ', c.code, c.title, c.category)) > 0)
                ORDER BY c.id DESC LIMIT :limit
                """).param("before", before).param("query", query.strip()).param("limit", limit)
                .query(CourseService::course).list();
    }

    Course detail(Scope scope, Long actor, long id) {
        return courses(scope, actor, "AND c.id = :id").param("id", id)
                .query(CourseService::course).optional().orElseThrow(CourseService::notFound);
    }

    private JdbcClient.StatementSpec courses(Scope scope, Long actor, String suffix) {
        String rule = switch (scope) {
            case PUBLIC -> "c.status = 'PUBLISHED'";
            case STUDENT -> "c.status = 'PUBLISHED' AND " + ACTIVE_ENROLLMENT;
            case TEACHER -> "c.status <> 'ARCHIVED' AND " + ASSIGNED;
            case ADMIN -> "1 = 1";
        };
        String count = scope == Scope.TEACHER || scope == Scope.ADMIN ? STUDENT_COUNT : "NULL";
        String enrolled = actor != null && (scope == Scope.PUBLIC || scope == Scope.STUDENT)
                ? ACTIVE_ENROLLMENT : "FALSE";
        var spec = db.sql("""
                SELECT c.id,c.code,c.title,c.description,c.category,c.cover,c.status,c.enrollment_open,c.version,
                    c.criteria_configured,c.assignment_completion,c.quiz_completion,c.video_completion,c.live_attendance,
                    c.thumbnail IS NOT NULL AS custom_thumbnail,c.curriculum_pdf IS NOT NULL AS has_curriculum,
                """ + (scope == Scope.STUDENT ? COURSE_TEACHERS : "NULL") + " AS teacher_names, "
                + count + " AS enrolled_count, " + enrolled
                + " AS enrolled FROM courses c WHERE c.deleted_at IS NULL AND " + rule + " " + suffix);
        if (scope == Scope.STUDENT || scope == Scope.TEACHER || (scope == Scope.PUBLIC && actor != null)) {
            spec.param("actor", actor);
        }
        return spec;
    }

    private static Course course(ResultSet row, int index) throws SQLException {
        return new Course(row.getLong("id"), row.getString("code"), row.getString("title"),
                row.getString("description"), row.getString("category"), Cover.valueOf(row.getString("cover")),
                State.valueOf(row.getString("status")), row.getBoolean("enrollment_open"), row.getLong("version"),
                row.getObject("enrolled_count", Long.class), row.getBoolean("enrolled"),
                row.getBoolean("criteria_configured") ? new Criteria(
                        row.getObject("assignment_completion", Integer.class), row.getObject("quiz_completion", Integer.class),
                        row.getObject("video_completion", Integer.class), row.getObject("live_attendance", Integer.class)) : null,
                row.getBoolean("custom_thumbnail"), row.getBoolean("has_curriculum"), row.getString("teacher_names"));
    }

    @Transactional
    public Course create(long actor, Input input, byte[] thumbnail, byte[] curriculum) {
        var key = new GeneratedKeyHolder();
        try {
            fields(db.sql("""
                    INSERT INTO courses (code, title, description, category, cover, status, enrollment_open)
                    VALUES (:code, :title, :description, :category, :cover, :status, :open)
                    """), input).update(key, "id");
        } catch (DuplicateKeyException ex) {
            throw conflict("A course already uses this code.");
        }
        long id = key.getKey().longValue();
        saveCriteria(id, input.certificateCriteria());
        updateThumbnail(id,thumbnail,false);
        updateCurriculum(id,curriculum,false);
        audit(id, actor, null, "COURSE_CREATED");
        return detail(Scope.ADMIN, actor, id);
    }

    @Transactional
    public Course edit(long actor, long id, long version, Input input, byte[] thumbnail, boolean removeThumbnail,
                       byte[] curriculum, boolean removeCurriculum) {
        State previous = lockCourse(id);
        if (previous == State.ARCHIVED) throw conflict("Archived courses cannot be edited.");
        if (previous == State.PUBLISHED && input.status() == EditableState.DRAFT) {
            throw conflict("A published course cannot return to draft. Close enrollment or archive it instead.");
        }
        try {
            int changed = fields(db.sql("""
                    UPDATE courses SET code = :code, title = :title, description = :description, category = :category,
                        cover = :cover, status = :status, enrollment_open = :open, version = version + 1
                    WHERE id = :id AND version = :version
                    """), input).param("id", id).param("version", version).update();
            if (changed == 0) throw conflict("This course has changed. Reload it before editing.");
        } catch (DuplicateKeyException ex) {
            throw conflict("A course already uses this code.");
        }
        saveCriteria(id, input.certificateCriteria());
        updateThumbnail(id,thumbnail,removeThumbnail);
        updateCurriculum(id,curriculum,removeCurriculum);
        audit(id, actor, null, "COURSE_UPDATED");
        return detail(Scope.ADMIN, actor, id);
    }

    @Transactional
    public void archive(long actor, long id) {
        if (lockCourse(id) == State.ARCHIVED) return;
        db.sql("""
                UPDATE courses SET archived_from=status, archived_enrollment_open=enrollment_open,
                    status='ARCHIVED', enrollment_open=FALSE, version=version+1 WHERE id=?
                """)
                .param(id).update();
        audit(id, actor, null, "COURSE_ARCHIVED");
    }

    @Transactional
    public void restore(long actor, long id) {
        if (lockCourse(id) != State.ARCHIVED) return;
        db.sql("""
                UPDATE courses SET status=COALESCE(archived_from,'DRAFT'),
                    enrollment_open=COALESCE(archived_enrollment_open,FALSE), archived_from=NULL,
                    archived_enrollment_open=NULL, version=version+1 WHERE id=?
                """).param(id).update();
        audit(id, actor, null, "COURSE_RESTORED");
    }

    @Transactional
    public void delete(long actor, long id) {
        lockCourse(id);
        db.sql("""
                UPDATE courses SET deleted_at=CURRENT_TIMESTAMP(6), status='ARCHIVED',
                    enrollment_open=FALSE, version=version+1 WHERE id=?
                """).param(id).update();
        audit(id, actor, null, "COURSE_DELETED");
    }

    @Transactional(readOnly=true)
    public byte[] thumbnail(Scope scope, Long actor, long id) {
        detail(scope,actor,id);
        return db.sql("SELECT thumbnail FROM courses WHERE id=? AND thumbnail IS NOT NULL").param(id)
                .query((row,index)->row.getBytes(1)).optional().orElseThrow(CourseService::notFound);
    }

    private void updateThumbnail(long id, byte[] thumbnail, boolean remove) {
        if (thumbnail == null && !remove) return;
        db.sql("UPDATE courses SET thumbnail=:thumbnail WHERE id=:id").param("id",id)
                .param("thumbnail",thumbnail,Types.BLOB).update();
    }

    @Transactional(readOnly = true)
    public byte[] curriculum(Scope scope, long actor, long id) {
        detail(scope, actor, id);
        return db.sql("SELECT curriculum_pdf FROM courses WHERE id=? AND curriculum_pdf IS NOT NULL").param(id)
                .query((row, index) -> row.getBytes(1)).optional().orElseThrow(CourseService::notFound);
    }

    private void updateCurriculum(long id, byte[] pdf, boolean remove) {
        if (pdf == null && !remove) return;
        db.sql("UPDATE courses SET curriculum_pdf=:pdf WHERE id=:id").param("id",id)
                .param("pdf",pdf,Types.BLOB).update();
    }

    private void saveCriteria(long id, Criteria criteria) {
        if (criteria == null) return;
        db.sql("""
                UPDATE courses SET criteria_configured=TRUE, assignment_completion=:assignments,
                    quiz_completion=:quizzes, video_completion=:videos, live_attendance=:live WHERE id=:id
                """).param("assignments", criteria.assignments(), Types.INTEGER)
                .param("quizzes", criteria.quizzes(), Types.INTEGER).param("videos", criteria.videos(), Types.INTEGER)
                .param("live", criteria.liveAttendance(), Types.INTEGER).param("id", id).update();
    }

    @Transactional
    public void assign(long actor, long courseId, long teacherId, boolean enabled) {
        if (lockCourse(courseId) == State.ARCHIVED) throw conflict("This course is archived.");
        if (enabled) {
            requireAccount(teacherId, "TEACHER", true);
            if (db.sql("""
                    SELECT EXISTS(SELECT 1 FROM teacher_courses
                        WHERE course_id = ? AND teacher_id = ? AND revoked_at IS NULL)
                    """).params(courseId, teacherId).query(Boolean.class).single()) return;
            db.sql("""
                    INSERT INTO teacher_courses (course_id, teacher_id) VALUES (?, ?)
                    ON DUPLICATE KEY UPDATE revoked_at = NULL, assigned_at = CURRENT_TIMESTAMP(6)
                    """).params(courseId, teacherId).update();
            notifications.assigned(courseId, teacherId);
        } else if (db.sql("""
                UPDATE teacher_courses SET revoked_at = CURRENT_TIMESTAMP(6)
                WHERE course_id = ? AND teacher_id = ? AND revoked_at IS NULL
                """).params(courseId, teacherId).update() == 0) {
            return;
        }
        audit(courseId, actor, teacherId, enabled ? "TEACHER_ASSIGNED" : "TEACHER_REVOKED");
        if (!enabled) notifications.courseAccessRevoked(teacherId,courseId,"Course teaching access revoked");
    }

    @Transactional
    public Course enroll(long student, long courseId) {
        if (lockCourse(courseId) != State.PUBLISHED) throw notFound();
        requireAccount(student, "STUDENT", false);
        var relationship = db.sql("""
                SELECT revoked_at IS NULL FROM enrollments WHERE course_id = ? AND student_id = ?
                """).params(courseId, student).query(Boolean.class).optional();
        if (relationship.isPresent()) {
            if (!relationship.get()) throw conflict("This enrollment was revoked. Contact your administrator.");
            return detail(Scope.STUDENT, student, courseId);
        }
        boolean open = db.sql("SELECT enrollment_open FROM courses WHERE id = ?")
                .param(courseId).query(Boolean.class).single();
        if (!open) throw conflict("Enrollment is closed for this course.");
        db.sql("INSERT INTO enrollments (course_id, student_id) VALUES (?, ?)")
                .params(courseId, student).update();
        audit(courseId, student, student, "STUDENT_ENROLLED");
        return detail(Scope.STUDENT, student, courseId);
    }

    @Transactional
    public void setEnrollment(long actor, long courseId, long studentId, boolean active) {
        State state = lockCourse(courseId);
        if (active) {
            if (state != State.PUBLISHED) throw conflict("Only published courses allow active enrollment.");
            requireAccount(studentId, "STUDENT", false);
        }
        int found = db.sql("SELECT COUNT(*) FROM enrollments WHERE course_id = ? AND student_id = ?")
                .params(courseId, studentId).query(Integer.class).single();
        if (found == 0) throw notFound();
        String update = active ? "SET revoked_at = NULL WHERE revoked_at IS NOT NULL"
                : "SET revoked_at = CURRENT_TIMESTAMP(6) WHERE revoked_at IS NULL";
        if (db.sql("UPDATE enrollments " + update + " AND course_id = ? AND student_id = ?")
                .params(courseId, studentId).update() == 1) {
            audit(courseId, actor, studentId, active ? "ENROLLMENT_RESTORED" : "ENROLLMENT_REVOKED");
            if (!active) notifications.courseAccessRevoked(studentId,courseId,"Course enrollment revoked");
        }
    }

    @Transactional(readOnly = true)
    public List<Assignment> assignments(long courseId, long after) {
        detail(Scope.ADMIN, null, courseId);
        return db.sql("""
                SELECT u.id,u.full_name,u.status,t.teacher_id IS NOT NULL AND t.revoked_at IS NULL AS assigned
                FROM users u LEFT JOIN teacher_courses t ON t.teacher_id = u.id AND t.course_id = ?
                WHERE u.role = 'TEACHER' AND u.deleted_at IS NULL AND u.id > ? AND (u.status <> 'DISABLED' OR t.revoked_at IS NULL
                AND t.teacher_id IS NOT NULL) ORDER BY u.id LIMIT 24
                """).params(courseId, after).query((row, index) -> new Assignment(
                        row.getLong("id"), row.getString("full_name"), row.getString("status"),
                        row.getBoolean("assigned"))).list();
    }

    @Transactional(readOnly = true)
    public List<Person> roster(long teacher, long courseId, long after, String query) {
        detail(Scope.TEACHER, teacher, courseId);
        return db.sql("""
                SELECT u.id,u.full_name,u.email,u.status,0 AS course_count
                FROM enrollments e JOIN users u ON u.id = e.student_id
                WHERE e.course_id = ? AND e.revoked_at IS NULL AND u.status = 'ACTIVE' AND u.id > ?
                    AND LOCATE(LOWER(?),LOWER(CONCAT_WS(' ',u.full_name,u.email,u.id)))>0
                ORDER BY u.id LIMIT 24
                """).params(courseId, after, query.strip()).query(CourseService::person).list();
    }

    List<Enrollment> enrollments() {
        return enrollmentList(null);
    }

    List<Enrollment> enrollmentList(Long studentId) {
        return enrollmentList(studentId, null);
    }

    List<Enrollment> enrollmentList(Long studentId, Long course) {
        return db.sql("""
                SELECT e.course_id,c.title,e.student_id,u.full_name,e.enrolled_at,
                    CASE WHEN e.revoked_at IS NOT NULL THEN 'REVOKED' WHEN c.status = 'ARCHIVED' THEN 'ARCHIVED'
                         WHEN u.status <> 'ACTIVE' THEN 'ACCOUNT_DISABLED' ELSE 'ACTIVE' END AS state
                FROM enrollments e JOIN courses c ON c.id = e.course_id JOIN users u ON u.id = e.student_id
                WHERE (:student IS NULL OR e.student_id = :student) AND (:course IS NULL OR e.course_id = :course)
                ORDER BY e.enrolled_at DESC, e.course_id DESC, e.student_id DESC
                """ + (studentId == null ? " LIMIT 50" : "")).param("student", studentId, Types.BIGINT)
                .param("course", course, Types.BIGINT)
                .query((row, index) -> new Enrollment(
                        row.getLong("course_id"), row.getString("title"), row.getLong("student_id"),
                        row.getString("full_name"), row.getTimestamp("enrolled_at").toInstant(),
                        row.getString("state"))).list();
    }

    List<Person> students(long after, String query, String status) {
        return db.sql("""
                SELECT u.id,u.full_name,u.email,u.status,
                """ + STUDENT_COURSE_COUNT + """
                AS course_count
                FROM users u WHERE u.role = 'STUDENT' AND u.id > ? AND u.deleted_at IS NULL
                    AND (? = '' OR u.status = ?)
                    AND LOCATE(LOWER(?),LOWER(CONCAT_WS(' ',u.full_name,u.email,u.id)))>0
                ORDER BY u.id LIMIT 24
                """).params(after, status, status, query.strip()).query(CourseService::person).list();
    }

    Person person(long id, String role) {
        String count = role.equals("TEACHER") ? TEACHER_COURSE_COUNT : STUDENT_COURSE_COUNT;
        return db.sql("""
                SELECT u.id,u.full_name,u.email,u.status,
                """ + count + """
                AS course_count FROM users u WHERE u.id=? AND u.role=? AND u.deleted_at IS NULL
                """).params(id, role).query(CourseService::person).optional().orElseThrow(CourseService::notFound);
    }

    List<Assignment> teacherAssignments(long teacher, long after) {
        person(teacher, "TEACHER");
        return db.sql("""
                SELECT c.id,c.title,c.status,t.teacher_id IS NOT NULL
                FROM courses c LEFT JOIN teacher_courses t ON t.course_id=c.id AND t.teacher_id=? AND t.revoked_at IS NULL
                WHERE c.id>? AND c.deleted_at IS NULL ORDER BY c.id LIMIT 24
                """).params(teacher, after).query((row,index) -> new Assignment(
                        row.getLong(1),row.getString(2),row.getString(3),row.getBoolean(4))).list();
    }

    @Transactional(readOnly = true)
    public Dashboard dashboard(Scope scope, long actor, ZoneId zone) {
        var sample = list(scope, actor, 0, "", 3);
        return switch (scope) {
            case STUDENT -> new Dashboard(count("""
                    SELECT COUNT(*) FROM enrollments e JOIN courses c ON c.id=e.course_id
                    WHERE e.student_id=? AND e.revoked_at IS NULL AND c.status='PUBLISHED'
                    """, actor), null, null, sample, List.of(), List.of(), upcomingStudentLectures(actor), studentMetrics(actor), null);
            case TEACHER -> new Dashboard(count("""
                    SELECT COUNT(*) FROM teacher_courses t JOIN courses c ON c.id=t.course_id
                    WHERE t.teacher_id=? AND t.revoked_at IS NULL AND c.status<>'ARCHIVED'
                    """, actor), count("""
                    SELECT COUNT(DISTINCT e.student_id) FROM teacher_courses t
                    JOIN courses c ON c.id=t.course_id AND c.status<>'ARCHIVED'
                    JOIN enrollments e ON e.course_id=c.id AND e.revoked_at IS NULL
                    JOIN users u ON u.id=e.student_id AND u.status='ACTIVE'
                    WHERE t.teacher_id=? AND t.revoked_at IS NULL
                    """, actor), null, sample, List.of(), List.of(), List.of(), null, teacherLecturesToday(actor, zone));
            case ADMIN -> new Dashboard(count("SELECT COUNT(*) FROM courses WHERE status <> 'ARCHIVED'"),
                    count("SELECT COUNT(*) FROM users WHERE role='STUDENT' AND status='ACTIVE'"),
                    count("SELECT COUNT(*) FROM users WHERE role='TEACHER' AND status='ACTIVE'"),
                    sample, db.sql("""
                        SELECT u.id,u.full_name,NULL AS email,u.status,
                        """ + TEACHER_COURSE_COUNT + """
                        AS course_count
                        FROM users u WHERE u.role='TEACHER' AND u.status<>'DISABLED' AND u.deleted_at IS NULL ORDER BY u.id DESC LIMIT 3
                        """).query(CourseService::person).list(),
                    db.sql("""
                            SELECT a.action, c.title, a.occurred_at FROM course_activity a
                            JOIN courses c ON c.id=a.course_id ORDER BY a.id DESC LIMIT 4
                            """).query((row, index) -> new Activity(row.getString("action"), row.getString("title"),
                            row.getTimestamp("occurred_at").toInstant())).list(), List.of(), null, null);
            case PUBLIC -> throw new IllegalArgumentException("No public dashboard.");
        };
    }

    @Transactional(readOnly = true)
    public PlatformSummary platformSummary() {
        var courseTotals = db.sql("""
                SELECT COUNT(CASE WHEN status='PUBLISHED' THEN 1 END), COUNT(CASE WHEN status='DRAFT' THEN 1 END),
                       COUNT(CASE WHEN status='ARCHIVED' THEN 1 END) FROM courses WHERE deleted_at IS NULL
                """).query((row, index) -> new CourseTotals(row.getLong(1), row.getLong(2), row.getLong(3))).single();
        var teachers = db.sql("""
                SELECT COUNT(CASE WHEN status='ACTIVE' THEN 1 END), COUNT(CASE WHEN status='DISABLED' THEN 1 END),
                       COUNT(CASE WHEN status='PENDING' THEN 1 END) FROM users WHERE role='TEACHER' AND deleted_at IS NULL
                """).query((row, index) -> new TeamTotals(row.getLong(1), row.getLong(2), row.getLong(3))).single();
        var active = """
                FROM enrollments e JOIN courses c ON c.id=e.course_id AND c.status='PUBLISHED' AND c.deleted_at IS NULL
                JOIN users u ON u.id=e.student_id AND u.status='ACTIVE' WHERE e.revoked_at IS NULL
                """;
        var firstDay = LocalDate.now(IndiaTime.ZONE).minusDays(89);
        var recent = db.sql("SELECT DATE(TIMESTAMPADD(MINUTE,330,e.enrolled_at)) AS day_ist, COUNT(*) " + active
                + " AND e.enrolled_at>=? GROUP BY day_ist ORDER BY day_ist")
                .param(Timestamp.from(firstDay.atStartOfDay(IndiaTime.ZONE).toInstant()))
                .query((row, index) -> new EnrollmentDay(row.getObject(1, LocalDate.class), row.getLong(2))).list();
        var top = db.sql("SELECT c.id,c.title,c.status,COUNT(*) AS total " + active
                + " GROUP BY c.id,c.title,c.status ORDER BY total DESC,c.id DESC LIMIT 5")
                .query((row, index) -> new CourseInsights.Workload(row.getLong(1), row.getString(2),
                        row.getString(3), row.getLong(4))).list();
        return new PlatformSummary(courseTotals, teachers, count("SELECT COUNT(*) " + active), recent, top);
    }

    private long teacherLecturesToday(long teacher, ZoneId zone) {
        var today = LocalDate.now(zone);
        return db.sql("""
                SELECT COUNT(*) FROM live_lectures l
                JOIN courses c ON c.id=l.course_id AND c.status<>'ARCHIVED'
                WHERE l.teacher_id=:actor AND l.status<>'CANCELLED' AND l.begins_at>=:start AND l.begins_at<:end
                  AND
                """ + ASSIGNED)
                .param("actor", teacher)
                .param("start", Timestamp.from(today.atStartOfDay(zone).toInstant()))
                .param("end", Timestamp.from(today.plusDays(1).atStartOfDay(zone).toInstant()))
                .query(Long.class).single();
    }

    private StudentMetrics studentMetrics(long student) {
        var weeklyActivity = weeklyActivity(student);
        return db.sql("""
                WITH active_courses AS (
                    SELECT e.course_id FROM enrollments e JOIN courses c ON c.id=e.course_id
                    WHERE e.student_id=:student AND e.revoked_at IS NULL AND c.status='PUBLISHED'
                ), completion AS (
                    SELECT COUNT(*) AS completed FROM lesson_progress p
                    JOIN lessons l ON l.id=p.lesson_id JOIN active_courses c ON c.course_id=l.course_id
                    WHERE p.student_id=:student AND p.completed_at IS NOT NULL
                      AND l.kind='LESSON' AND l.published_at IS NOT NULL AND l.deleted_at IS NULL
                ), attendance AS (
                    SELECT COUNT(CASE WHEN a.status='PRESENT' THEN 1 END) AS present_count,
                           COUNT(CASE WHEN a.status='ABSENT' THEN 1 END) AS absent_count
                    FROM attendance_records a JOIN live_lectures l ON l.id=a.lecture_id
                    JOIN active_courses c ON c.course_id=l.course_id
                    WHERE a.student_id=:student AND l.status<>'CANCELLED'
                )
                SELECT completed,present_count,absent_count FROM completion CROSS JOIN attendance
                """).param("student",student).query((row,index)->new StudentMetrics(row.getLong("completed"),
                row.getLong("present_count"),row.getLong("absent_count"),weeklyActivity)).single();
    }

    private List<DailyActivity> weeklyActivity(long student) {
        var monday = LocalDate.now(IndiaTime.ZONE).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        var nextMonday = monday.plusWeeks(1);
        var counts = db.sql("""
                SELECT p.completed_at FROM lesson_progress p
                JOIN lessons l ON l.id=p.lesson_id
                JOIN courses c ON c.id=l.course_id AND c.status='PUBLISHED'
                WHERE p.student_id=:actor AND p.completed_at>=:start AND p.completed_at<:end
                  AND l.kind='LESSON' AND l.published_at IS NOT NULL AND l.deleted_at IS NULL
                  AND
                """ + ACTIVE_ENROLLMENT)
                .param("actor", student)
                .param("start", Timestamp.from(monday.atStartOfDay(IndiaTime.ZONE).toInstant()))
                .param("end", Timestamp.from(nextMonday.atStartOfDay(IndiaTime.ZONE).toInstant()))
                .query((row, index) -> row.getTimestamp("completed_at").toInstant().atZone(IndiaTime.ZONE).toLocalDate())
                .list().stream().collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
        return monday.datesUntil(nextMonday).map(day -> new DailyActivity(day, counts.getOrDefault(day, 0L))).toList();
    }

    private List<UpcomingLecture> upcomingStudentLectures(long student) {
        return db.sql("""
                SELECT l.id,l.course_id,c.title AS course_title,l.title,l.begins_at,l.duration_minutes
                FROM enrollments e
                JOIN courses c ON c.id=e.course_id AND c.status='PUBLISHED'
                JOIN live_lectures l ON l.course_id=c.id
                WHERE e.student_id=? AND e.revoked_at IS NULL
                  AND l.status IN ('SCHEDULED','ACTIVE')
                  AND l.begins_at>CURRENT_TIMESTAMP(6)
                ORDER BY l.begins_at,l.id
                """).param(student).query((row,index)->new UpcomingLecture(row.getLong("id"), row.getLong("course_id"),
                row.getString("course_title"),row.getString("title"),row.getTimestamp("begins_at").toInstant(),
                row.getInt("duration_minutes"))).list();
    }

    private static Person person(ResultSet row, int index) throws SQLException {
        return new Person(row.getLong("id"), row.getString("full_name"), row.getString("email"),
                row.getString("status"), row.getLong("course_count"));
    }

    private long count(String query, Object... params) {
        return db.sql(query).params(params).query(Long.class).single();
    }

    private State lockCourse(long id) {
        return db.sql("SELECT status FROM courses WHERE id = ? AND deleted_at IS NULL FOR UPDATE").param(id)
                .query(String.class).optional().map(State::valueOf).orElseThrow(CourseService::notFound);
    }

    private void requireAccount(long id, String role, boolean allowPending) {
        String status = db.sql("SELECT status FROM users WHERE id = ? AND role = ? FOR SHARE").params(id, role)
                .query(String.class).optional().orElseThrow(CourseService::notFound);
        if (!status.equals("ACTIVE") && !(allowPending && status.equals("PENDING"))) {
            throw conflict("This account is not eligible for the operation.");
        }
    }

    private static JdbcClient.StatementSpec fields(JdbcClient.StatementSpec sql, Input input) {
        return sql.param("code", input.code().toUpperCase(Locale.ROOT)).param("title", input.title().strip())
                .param("description", input.description().strip()).param("category", input.category().strip())
                .param("cover", input.cover().name()).param("status", input.status().name())
                .param("open", input.enrollmentOpen());
    }

    private void audit(long course, long actor, Long subject, String action) {
        db.sql("INSERT INTO course_activity (course_id, actor_id, subject_id, action) VALUES (:c, :a, :s, :action)")
                .param("c", course).param("a", actor).param("s", subject, Types.BIGINT).param("action", action)
                .update();
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Course or account not found.");
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
