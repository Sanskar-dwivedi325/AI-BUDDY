package com.aibuddy.lms.live;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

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
                 boolean createInZoom, boolean cloudRecording, @Size(max = 2048) String manualJoinUrl) {}
    record Lecture(long id, long courseId, String title, String description, Instant beginsAt,
                   int durationMinutes, String status, boolean zoomConnected, boolean joinConfigured) {}
    record Link(String url) {}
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
                SELECT * FROM live_lectures WHERE course_id=? AND (? OR status<>'CANCELLED')
                ORDER BY begins_at DESC,id DESC LIMIT 100
                """).params(course, teacher).query(LiveLectures::view).list();
    }

    List<Lecture> adminList(long course) {
        return db.sql("SELECT * FROM live_lectures WHERE course_id=? ORDER BY begins_at DESC,id DESC LIMIT 100")
                .param(course).query(LiveLectures::view).list();
    }

    @Transactional
    public Lecture schedule(long course, long actor, Draft input) {
        access.teacher(course, actor);
        Instant start = input.beginsAt();
        Instant now = Instant.now();
        if (!start.isAfter(now) || start.isAfter(now.plus(Duration.ofDays(366)))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a future date within one year.");
        }
        String meeting = null;
        String join = input.manualJoinUrl() == null || input.manualJoinUrl().isBlank() ? null : input.manualJoinUrl().strip();
        if (input.createInZoom()) {
            if (join != null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose one scheduling method.");
            String host = db.sql("SELECT zoom_user FROM zoom_hosts WHERE teacher_id=?").param(actor)
                    .query(String.class).optional().orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.CONFLICT, "Your administrator has not configured your Zoom host."));
            var result = zoom.schedule(host, input.title().strip(), start, input.durationMinutes(), input.cloudRecording());
            meeting = result.id();
            join = result.join();
        } else if (input.cloudRecording() || (join != null && !ZoomClient.validJoin(join))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a Zoom attendee link for manual scheduling.");
        }
        var key = new GeneratedKeyHolder();
        db.sql("""
                INSERT INTO live_lectures (course_id,teacher_id,title,description,begins_at,duration_minutes,zoom_meeting_id,join_url)
                VALUES (:course,:teacher,:title,:description,:start,:duration,:meeting,:join)
                """).param("course", course).param("teacher", actor).param("title", input.title().strip())
                .param("description", input.description().strip()).param("start", Timestamp.from(start))
                .param("duration", input.durationMinutes()).param("meeting", meeting, Types.VARCHAR)
                .param("join", join, Types.VARCHAR).update(key, "id");
        notifications.students(course, "LECTURE_SCHEDULED", "Live lecture scheduled", input.title().strip(), "/live");
        return db.sql("SELECT * FROM live_lectures WHERE id=?").param(key.getKey().longValue())
                .query(LiveLectures::view).single();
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
        if (item.meeting() == null || !List.of("SCHEDULED", "ACTIVE").contains(item.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Start manual meetings in your own Zoom account.");
        }
        return new Link(zoom.hostAccess(item.meeting()));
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
