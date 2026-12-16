package com.aibuddy.lms.live;

import com.aibuddy.lms.IndiaTime;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.aibuddy.lms.course.CourseAccess;
import com.aibuddy.lms.community.CourseNotifications;

@Service
public class LiveLectures {
    record Draft(@NotBlank @Size(max = 160) String title, @NotNull @Size(max = 4000) String description,
                 @NotNull Instant beginsAt, @Min(5) @Max(480) int durationMinutes,
                 Boolean createInZoom, Boolean cloudRecording, @Size(max = 2048) String manualJoinUrl) {}
    record Lecture(long id, long courseId, String title, String description, Instant beginsAt,
                   int durationMinutes, String status, boolean zoomConnected, boolean joinConfigured) {}
    record Link(String url) {}
    record HostChoice(long id,String name) {}
    record ManagedLecture(Lecture lecture, long teacherId, String manualJoinUrl) {}
    record AdminDraft(@NotNull @Min(1) Long teacherId, @jakarta.validation.Valid @NotNull Draft lecture) {}
    record AttendanceLecture(long id, long courseId, String courseTitle, String title, Instant beginsAt,
                             int durationMinutes, String status) {}
    record TeachingSchedule(long id, long courseId, String courseTitle, String title, Instant beginsAt, String status) {}
    private record Schedule(long id, long teacher, String meeting, String join, Instant begins, int minutes, String status) {}
    private final JdbcClient db;
    private final CourseAccess access;
    private final ZoomClient zoom;
    private final CourseNotifications notifications;

    LiveLectures(JdbcClient db, CourseAccess access, ZoomClient zoom, CourseNotifications notifications) {
        this.db = db;
        this.access = access;
        this.zoom = zoom;
        this.notifications = notifications;
    }

    public void requireLecture(long course, long lecture) {
        if (!db.sql("SELECT EXISTS(SELECT 1 FROM live_lectures WHERE id=? AND course_id=?)")
                .params(lecture, course).query(Boolean.class).single()) throw missing();
    }

    List<Lecture> list(long course, long actor, boolean teacher) {
        scope(course, actor, teacher);
        return db.sql("""
                SELECT * FROM live_lectures WHERE course_id=? AND IF(?, teacher_id=?, status<>'CANCELLED')
                ORDER BY begins_at DESC,id DESC LIMIT 100
                """).params(course, teacher, actor).query(LiveLectures::view).list();
    }

    List<TeachingSchedule> teachingSchedule(long teacher, long course, long before) {
        if (course != 0) access.teacher(course, teacher);
        return db.sql("""
                SELECT l.id,l.course_id,c.title AS course_title,l.title,l.begins_at,l.status
                FROM live_lectures l JOIN courses c ON c.id=l.course_id AND c.status<>'ARCHIVED'
                JOIN teacher_courses t ON t.course_id=c.id AND t.teacher_id=l.teacher_id AND t.revoked_at IS NULL
                WHERE l.teacher_id=:teacher AND (:course=0 OR l.course_id=:course) AND (:before=0 OR l.id<:before)
                ORDER BY l.id DESC LIMIT 50
                """).param("teacher", teacher).param("course", course).param("before", before).query((row, index) -> new TeachingSchedule(
                row.getLong("id"), row.getLong("course_id"), row.getString("course_title"), row.getString("title"),
                row.getTimestamp("begins_at").toInstant(), row.getString("status"))).list();
    }

    Lecture teachingLecture(long course, long id, long teacher) {
        access.teacher(course, teacher);
        return db.sql("SELECT * FROM live_lectures WHERE course_id=? AND id=? AND teacher_id=?")
                .params(course, id, teacher).query(LiveLectures::view).optional().orElseThrow(LiveLectures::missing);
    }

    List<HostChoice> activeHosts(long course,long admin) {
        access.staff(course,admin,false);
        return db.sql("""
                SELECT u.id,u.full_name FROM teacher_courses t JOIN users u ON u.id=t.teacher_id
                WHERE t.course_id=? AND t.revoked_at IS NULL AND u.status='ACTIVE' AND u.role='TEACHER'
                ORDER BY u.full_name,u.id
                """).param(course).query((row,index)->new HostChoice(row.getLong(1),row.getString(2))).list();
    }

    List<Lecture> adminList(long course,long admin) {
        access.staff(course,admin,false);
        return db.sql("SELECT * FROM live_lectures WHERE course_id=? ORDER BY begins_at DESC,id DESC LIMIT 100")
                .param(course).query(LiveLectures::view).list();
    }

    List<AttendanceLecture> attendanceLectures(String scope, long actor) {
        return db.sql("""
                SELECT l.id,c.id AS course_id,c.title AS course_title,l.title,l.begins_at,l.duration_minutes,l.status
                FROM live_lectures l JOIN courses c ON c.id=l.course_id
                WHERE l.status<>'CANCELLED' AND c.status<>'ARCHIVED' AND (
                    :scope='admin' OR (:scope='teacher' AND l.teacher_id=:actor AND EXISTS (
                        SELECT 1 FROM teacher_courses t WHERE t.course_id=c.id AND t.teacher_id=:actor AND t.revoked_at IS NULL
                    )) OR (:scope='student' AND c.status='PUBLISHED' AND EXISTS (
                        SELECT 1 FROM enrollments e WHERE e.course_id=c.id AND e.student_id=:actor AND e.revoked_at IS NULL
                    ))
                )
                ORDER BY l.begins_at DESC,l.id DESC LIMIT 24
                """).param("scope", scope).param("actor", actor).query((row, index) -> new AttendanceLecture(
                row.getLong("id"), row.getLong("course_id"), row.getString("course_title"), row.getString("title"),
                row.getTimestamp("begins_at").toInstant(), row.getInt("duration_minutes"), row.getString("status"))).list();
    }

    @Transactional
    public Lecture schedule(long course, long actor, Draft input) {
        access.staff(course, actor, true);
        return scheduleForTeacher(course,actor,input);
    }

    @Transactional
    public Lecture adminSchedule(long course,long admin,AdminDraft input) {
        access.staff(course,admin,true);
        access.teacher(course,input.teacherId());
        return scheduleForTeacher(course,input.teacherId(),input.lecture());
    }

    private Lecture scheduleForTeacher(long course,long actor,Draft input) {
        validateSchedule(input);
        Instant start = input.beginsAt();
        String join = input.manualJoinUrl().strip();
        var key = new GeneratedKeyHolder();
        db.sql("""
                INSERT INTO live_lectures (course_id,teacher_id,title,description,begins_at,duration_minutes,join_url)
                VALUES (:course,:teacher,:title,:description,:start,:duration,:join)
                """).param("course", course).param("teacher", actor).param("title", input.title().strip())
                .param("description", input.description().strip()).param("start", Timestamp.from(start))
                .param("duration", input.durationMinutes()).param("join", join).update(key, "id");
        notifications.students(course,"LECTURE_SCHEDULED","Live lecture scheduled",
                input.title().strip() + "\n" + IndiaTime.DATE_TIME.format(start) + ", " + input.durationMinutes() + " minutes",
                "/live","lecture:" + key.getKey().longValue());
        return db.sql("SELECT * FROM live_lectures WHERE id=?").param(key.getKey().longValue())
                .query(LiveLectures::view).single();
    }

    private static void validateSchedule(Draft input) {
        Instant start = input.beginsAt();
        Instant now = Instant.now();
        if (!start.isAfter(now) || start.isAfter(now.plus(Duration.ofDays(366)))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a future date within one year.");
        }
        String join = input.manualJoinUrl() == null ? "" : input.manualJoinUrl().strip();
        if (Boolean.TRUE.equals(input.createInZoom()) || Boolean.TRUE.equals(input.cloudRecording()) || !validMeetingLink(join)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use an HTTPS meeting link from Zoom, Google Meet, or Microsoft Teams.");
        }
    }

    ManagedLecture adminLecture(long course,long id,long actor) {
        access.staff(course,actor,false);
        return db.sql("SELECT * FROM live_lectures WHERE course_id=? AND id=?")
                .params(course,id).query((row,index)->new ManagedLecture(view(row,index),row.getLong("teacher_id"),
                        row.getString("zoom_meeting_id")==null ? row.getString("join_url") : null))
                .optional().orElseThrow(LiveLectures::missing);
    }

    @Transactional
    public void adminEdit(long course,long id,long actor,AdminDraft input) {
        access.staff(course,actor,true);
        var existing = adminLecture(course,id,actor);
        var draft = input.lecture();
        if (existing.lecture().status().equals("CANCELLED")) throw missing();
        if (existing.lecture().zoomConnected() || !existing.lecture().beginsAt().isAfter(Instant.now())
                || !existing.lecture().status().equals("SCHEDULED")) {
            db.sql("UPDATE live_lectures SET title=?,description=? WHERE course_id=? AND id=?")
                    .params(draft.title().strip(),draft.description().strip(),course,id).update();
            return;
        }
        access.teacher(course,input.teacherId());
        validateSchedule(draft);
        db.sql("""
                UPDATE live_lectures SET title=?,description=?,begins_at=?,duration_minutes=?,join_url=?,teacher_id=?
                WHERE course_id=? AND id=? AND status='SCHEDULED' AND zoom_meeting_id IS NULL
                """).params(draft.title().strip(),draft.description().strip(),Timestamp.from(draft.beginsAt()),
                        draft.durationMinutes(),draft.manualJoinUrl().strip(),input.teacherId(),course,id).update();
    }

    @Transactional
    public void adminRemove(long course,long id,long actor) {
        access.staff(course,actor,true);
        int updated = db.sql("""
                UPDATE live_lectures SET status='CANCELLED' WHERE course_id=? AND id=? AND status<>'CANCELLED'
                """).params(course,id).update();
        if (updated == 0) throw missing();
        notifications.students(course,"LECTURE_CANCELLED","Live lecture removed",
                "The lecture is no longer on the course schedule.","/live");
    }

    private static boolean validMeetingLink(String url) {
        if (ZoomClient.validJoin(url)) return true;
        try {
            URI link = URI.create(url);
            if (!"https".equalsIgnoreCase(link.getScheme()) || link.getHost() == null || link.getUserInfo() != null
                    || (link.getPort() != -1 && link.getPort() != 443) || link.getFragment() != null) return false;
            String host = link.getHost().toLowerCase(Locale.ROOT);
            String path = link.getRawPath();
            if (host.equals("meet.google.com")) return path.matches("/[a-z]{3}-[a-z]{4}-[a-z]{3}/?");
            return (host.equals("teams.microsoft.com") || host.equals("teams.live.com") || host.equals("teams.cloud.microsoft"))
                    && path.matches("/(?:l/meetup-join|meet)/[^/]+(?:/[^/]+)*/?");
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    Link join(long course, long lecture, long actor) {
        access.student(course, actor);
        Schedule item = lookup(course, lecture);
        Instant now = Instant.now();
        if (item.join() == null || !List.of("SCHEDULED", "ACTIVE").contains(item.status())
                || now.isBefore(item.begins().minus(Duration.ofMinutes(15)))
                || now.isAfter(item.begins().plus(Duration.ofMinutes(item.minutes() + 15L)))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The attendee link is not available at this time.");
        }
        return new Link(item.join());
    }

    Link host(long course, long lecture, long actor) {
        access.teacher(course, actor);
        Schedule item = lookup(course, lecture);
        if (item.teacher() != actor) throw missing();
        if (!List.of("SCHEDULED", "ACTIVE").contains(item.status()) || item.join() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The meeting link is not available.");
        }
        return new Link(item.meeting() == null ? item.join() : zoom.hostAccess(item.meeting()));
    }

    @Transactional
    public void mapHost(long teacher, String host) {
        if (!db.sql("SELECT EXISTS(SELECT 1 FROM users WHERE id=? AND role='TEACHER' AND status<>'DISABLED')")
                .param(teacher).query(Boolean.class).single()) throw missing();
        try {
            int updated = db.sql("UPDATE zoom_hosts SET zoom_user=? WHERE teacher_id=?").params(host, teacher).update();
            if (updated == 0 && !db.sql("SELECT EXISTS(SELECT 1 FROM zoom_hosts WHERE teacher_id=?)")
                    .param(teacher).query(Boolean.class).single()) {
                db.sql("INSERT INTO zoom_hosts (teacher_id,zoom_user) VALUES (?,?)").params(teacher, host).update();
            }
        } catch (org.springframework.dao.DuplicateKeyException error) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This Zoom host is already mapped.");
        }
    }

    private Schedule lookup(long course, long lecture) {
        return db.sql("SELECT * FROM live_lectures WHERE course_id=? AND id=?").params(course, lecture)
                .query((row, index) -> new Schedule(row.getLong("id"), row.getLong("teacher_id"),
                        row.getString("zoom_meeting_id"), row.getString("join_url"),
                        row.getTimestamp("begins_at").toInstant(), row.getInt("duration_minutes"), row.getString("status")))
                .optional().orElseThrow(LiveLectures::missing);
    }

    private void scope(long course, long actor, boolean teacher) {
        if (teacher) access.teacher(course, actor);
        else access.student(course, actor);
    }

    private static Lecture view(java.sql.ResultSet row, int index) throws java.sql.SQLException {
        return new Lecture(row.getLong("id"), row.getLong("course_id"), row.getString("title"),
                row.getString("description"), row.getTimestamp("begins_at").toInstant(), row.getInt("duration_minutes"),
                row.getString("status"), row.getString("zoom_meeting_id") != null, row.getString("join_url") != null);
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Lecture or account not available.");
    }
}
