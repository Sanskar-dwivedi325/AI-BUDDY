package com.aibuddy.lms.media;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Set;
import java.util.UUID;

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
public class Lessons {
    static final long MAX_SIZE = 250L * 1024 * 1024;
    private static final Set<String> VIDEO_TYPES = Set.of("video/mp4", "video/quicktime");
    record Input(@NotBlank @Size(max = 160) String title, @NotNull @Size(max = 4000) String description) {}
    record Update(@NotNull @Min(0) Long version, @NotBlank @Size(max = 160) String title,
                  @NotNull @Size(max = 4000) String description) {}
    record Upload(@NotBlank String contentType, @Min(1) @Max(MAX_SIZE) long size) {}
    record Position(@Min(0) @Max(86400) int seconds, boolean completed) {}
    record Lesson(long id, long courseId, String title, String description, long version, String kind, String status,
                  String failure, int seconds, boolean completed) {}
    record UploadGrant(long id, String url, String contentType, int expiresInSeconds) {}
    record Playback(String url, String posterUrl, int expiresInSeconds) {}
    private record Asset(String video,String poster) {}
    private record Stored(long id, long course, long version, Long media, boolean published) {}
    private record Incoming(String key, String type, long size, String status, boolean unexpired) {}

    private final JdbcClient db;
    private final CourseAccess access;
    private final PrivateStorage storage;
    private final CourseNotifications notifications;

    public Lessons(JdbcClient db, CourseAccess access, PrivateStorage storage, CourseNotifications notifications) {
        this.db = db;
        this.access = access;
        this.storage = storage;
        this.notifications = notifications;
    }

    List<Lesson> list(long course, long actor, boolean teacher, long after) {
        require(course, actor, teacher);
        return db.sql("""
                SELECT l.*, m.status AS media_status, m.failure_code,
                  COALESCE(p.position_seconds,0) AS seconds,p.completed_at
                FROM lessons l LEFT JOIN media_uploads m ON m.id=l.media_id
                  LEFT JOIN lesson_progress p ON p.lesson_id=l.id AND p.student_id=?
                WHERE l.course_id=? AND l.id>? AND l.kind='LESSON' AND l.deleted_at IS NULL
                  AND (? OR l.published_at IS NOT NULL)
                ORDER BY l.id LIMIT 50
                """).params(actor, course, after, teacher).query(Lessons::view).list();
    }

    Lesson detail(long course, long id, long actor, boolean teacher) {
        require(course, actor, teacher);
        return db.sql("""
                SELECT l.*, m.status AS media_status, m.failure_code,
                  COALESCE(p.position_seconds,0) AS seconds,p.completed_at
                FROM lessons l LEFT JOIN media_uploads m ON m.id=l.media_id
                  LEFT JOIN lesson_progress p ON p.lesson_id=l.id AND p.student_id=?
                WHERE l.course_id=? AND l.id=? AND l.deleted_at IS NULL AND (? OR l.published_at IS NOT NULL)
                """).params(actor, course, id, teacher).query(Lessons::view).optional().orElseThrow(Lessons::missing);
    }

    @Transactional
    public Lesson create(long course, long actor, Input input) {
        access.staff(course, actor, true);
        var key = new GeneratedKeyHolder();
        db.sql("INSERT INTO lessons (course_id,title,description) VALUES (?,?,?)")
                .params(course, input.title().strip(), input.description().strip()).update(key, "id");
        return detail(course, key.getKey().longValue(), actor, true);
    }

    @Transactional
    public long createRecording(long course, long lecture, long actor, String title) {
        access.staff(course, actor, true);
        if (!db.sql("SELECT EXISTS(SELECT 1 FROM live_lectures WHERE id=? AND course_id=?)")
                .params(lecture, course).query(Boolean.class).single()) throw missing();
        var key = new GeneratedKeyHolder();
        db.sql("INSERT INTO lessons (course_id,title,description,kind) VALUES (?,?,?,'RECORDING')")
                .params(course,title.strip(),"Lecture recording").update(key,"id");
        long id = key.getKey().longValue();
        db.sql("INSERT INTO live_recordings (lecture_id,lesson_id) VALUES (?,?)").params(lecture,id).update();
        return id;
    }

    public List<Lesson> recordings(long course, long lecture, long actor, boolean teacher) {
        require(course,actor,teacher);
        if (!db.sql("SELECT EXISTS(SELECT 1 FROM live_lectures WHERE id=? AND course_id=?)")
                .params(lecture, course).query(Boolean.class).single()) throw missing();
        return db.sql("""
                SELECT l.*,m.status AS media_status,m.failure_code,0 AS seconds,NULL AS completed_at
                FROM live_recordings r JOIN lessons l ON l.id=r.lesson_id
                  LEFT JOIN media_uploads m ON m.id=l.media_id
                  WHERE r.lecture_id=? AND l.course_id=? AND l.deleted_at IS NULL AND (? OR l.published_at IS NOT NULL)
                ORDER BY l.id DESC LIMIT 50
                """).params(lecture,course,teacher).query(Lessons::view).list();
    }

    List<Lesson> courseRecordings(long course, long actor, String scope, long after, boolean manage) {
        require(course, actor, !scope.equals("student"));
        return db.sql("""
                SELECT l.*,m.status AS media_status,m.failure_code,0 AS seconds,NULL AS completed_at
                FROM lessons l LEFT JOIN media_uploads m ON m.id=l.media_id
                WHERE l.course_id=? AND l.id>? AND l.kind='RECORDING' AND l.deleted_at IS NULL
                  AND (? OR l.published_at IS NOT NULL)
                ORDER BY l.id LIMIT 50
                """).params(course,after,scope.equals("teacher") || (scope.equals("admin") && manage)).query(Lessons::view).list();
    }

    @Transactional
    public long queueProviderRecording(long course,long lecture,long teacher,String title,String source,long size) {
        if (!source.matches("source/[a-f0-9-]{36}") || size < 1 || size > MAX_SIZE) throw missing();
        long lesson = createRecording(course,lecture,teacher,title);
        var key=new GeneratedKeyHolder();
        db.sql("""
                INSERT INTO media_uploads(lesson_id,uploader_id,source_key,content_type,byte_count,status,expires_at)
                VALUES (?,?,?,'video/mp4',?,'QUEUED',CURRENT_TIMESTAMP(6))
                """).params(lesson,teacher,source,size).update(key,"id");
        db.sql("UPDATE lessons SET media_id=? WHERE id=?").params(key.getKey().longValue(),lesson).update();
        return lesson;
    }

    @Transactional
    public Lesson edit(long course, long id, long actor, Update input) {
        access.staff(course, actor, true);
        int changed = db.sql("""
                UPDATE lessons SET title=?,description=?,version=version+1
                WHERE id=? AND course_id=? AND version=? AND deleted_at IS NULL
                """).params(input.title().strip(), input.description().strip(), id, course, input.version()).update();
        if (changed != 1) throw conflict("This lesson has changed. Reload it before saving.");
        return detail(course, id, actor, true);
    }

    @Transactional
    public void remove(long course, long id, long teacher) {
        access.staff(course, teacher, true);
        int removed = db.sql("""
                UPDATE lessons SET deleted_at=CURRENT_TIMESTAMP(6),deleted_by=?,version=version+1
                WHERE course_id=? AND id=? AND deleted_at IS NULL
                    AND (kind='LESSON' OR EXISTS(SELECT 1 FROM users WHERE id=? AND role='ADMIN'))
                """).params(teacher, course, id, teacher).update();
        if (removed != 1) throw missing();
        db.sql("""
                UPDATE media_uploads SET status='FAILED',failure_code='LESSON_REMOVED',
                    finished_at=CURRENT_TIMESTAMP(6)
                WHERE lesson_id=? AND status IN ('UPLOADING','QUEUED')
                """).param(id).update();
    }

    @Transactional
    public UploadGrant begin(long course, long id, long actor, Upload input) {
        access.staff(course, actor, true);
        if (!VIDEO_TYPES.contains(input.contentType())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose an MP4 or MOV video.");
        }
        Stored lesson = get(course, id, true);
        if (lesson.published()) throw conflict("Published media cannot be replaced.");
        if (lesson.media() != null && db.sql("""
                SELECT EXISTS(SELECT 1 FROM media_uploads WHERE id=? AND status IN ('QUEUED','PROCESSING'))
                """).param(lesson.media()).query(Boolean.class).single()) {
            throw conflict("This video is already processing.");
        }
        String source = "source/" + UUID.randomUUID();
        String url = storage.uploadUrl(source, input.contentType());
        var key = new GeneratedKeyHolder();
        db.sql("""
                INSERT INTO media_uploads (lesson_id,uploader_id,source_key,content_type,byte_count,status,expires_at)
                VALUES (?,?,?,?,?,'UPLOADING',TIMESTAMPADD(MINUTE,10,CURRENT_TIMESTAMP(6)))
                """).params(id, actor, source, input.contentType(), input.size()).update(key, "id");
        long uploadId = key.getKey().longValue();
        db.sql("UPDATE lessons SET media_id=?,version=version+1 WHERE id=?").params(uploadId, id).update();
        return new UploadGrant(uploadId, url, input.contentType(), 600);
    }

    @Transactional
    public Lesson complete(long course, long id, long upload, long actor) {
        access.staff(course, actor, true);
        Stored lesson = get(course, id, true);
        if (lesson.media() == null || lesson.media() != upload) throw missing();
        Incoming incoming = db.sql("""
                SELECT source_key,content_type,byte_count,status,expires_at > CURRENT_TIMESTAMP(6) AS unexpired
                FROM media_uploads WHERE id=? AND lesson_id=? AND uploader_id=?
                """).params(upload, id, actor).query((row, index) -> new Incoming(row.getString(1), row.getString(2),
                row.getLong(3), row.getString(4), row.getBoolean(5)))
                .optional().orElseThrow(Lessons::missing);
        if (!incoming.status().equals("UPLOADING")) return detail(course, id, actor, true);
        if (!incoming.unexpired()) throw conflict("This upload expired. Start a new upload.");
        var object = storage.inspect(incoming.key());
        if (object.contentLength() != incoming.size() || !incoming.type().equals(object.contentType())) {
            throw conflict("The uploaded file size or type did not match. Start a new upload.");
        }
        db.sql("UPDATE media_uploads SET status='QUEUED' WHERE id=?").param(upload).update();
        return detail(course, id, actor, true);
    }

    @Transactional
    public Lesson publish(long course, long id, long actor) {
        access.staff(course, actor, true);
        Stored lesson = get(course, id, true);
        if (lesson.published()) return detail(course, id, actor, true);
        if (lesson.media() == null || !db.sql("""
                SELECT EXISTS(SELECT 1 FROM media_uploads WHERE id=? AND lesson_id=? AND status='READY')
                """).params(lesson.media(), id).query(Boolean.class).single()) {
            throw conflict("The video must finish processing before publication.");
        }
        db.sql("UPDATE lessons SET published_at=CURRENT_TIMESTAMP(6),version=version+1 WHERE id=?").param(id).update();
        db.sql("""
                INSERT INTO outbox_events (id,event_type,aggregate_id,payload,occurred_at,available_at)
                VALUES (?,'LESSON_PUBLISHED',?,JSON_OBJECT('courseId',?,'lessonId',?),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """).params(UUID.randomUUID().toString(), Long.toString(id), course, id).update();
        Lesson published = detail(course, id, actor, true);
        if (published.kind().equals("RECORDING")) {
            long lecture = db.sql("SELECT lecture_id FROM live_recordings WHERE lesson_id=?")
                    .param(id).query(Long.class).single();
            notifications.students(course, "RECORDING_PUBLISHED", "New lecture recording", published.title(),
                    "/live/" + lecture + "/recordings","recording:" + id);
        } else {
            notifications.students(course, "LESSON_PUBLISHED", "New lesson", published.title(), "/lessons/" + id,"lesson:" + id);
        }
        return published;
    }

    Playback playback(long course, long id, long actor, boolean teacher) {
        require(course, actor, teacher);
        return playback(course, id, teacher, false);
    }

    Playback recordingPlaybackForAdmin(long course, long id, long actor) {
        require(course,actor,true);
        return playback(course, id, false, true);
    }

    private Playback playback(long course, long id, boolean teacher, boolean recordingOnly) {
        Asset key = db.sql("""
                SELECT m.playback_key,m.thumbnail_key FROM lessons l JOIN media_uploads m ON m.id=l.media_id
                WHERE l.course_id=? AND l.id=? AND l.deleted_at IS NULL
                    AND m.status='READY' AND (? OR l.published_at IS NOT NULL) AND (NOT ? OR l.kind='RECORDING')
                  """).params(course, id, teacher, recordingOnly).query((row,index)->new Asset(row.getString(1),row.getString(2)))
                .optional().orElseThrow(Lessons::missing);
        return new Playback(storage.readUrl(key.video()),key.poster()==null ? null : storage.readUrl(key.poster()),180);
    }

    @Transactional
    public Lesson progress(long course, long id, long actor, Position input) {
        detail(course, id, actor, false);
        get(course,id,true);
        db.sql("""
                INSERT INTO lesson_progress (lesson_id,student_id,position_seconds,completed_at)
                VALUES (?,?,?,IF(?,CURRENT_TIMESTAMP(6),NULL)) AS incoming
                ON DUPLICATE KEY UPDATE position_seconds=incoming.position_seconds,
                    completed_at=COALESCE(lesson_progress.completed_at,incoming.completed_at),
                    updated_at=CURRENT_TIMESTAMP(6)
                """).params(id, actor, input.seconds(), input.completed()).update();
        return detail(course, id, actor, false);
    }

    private void require(long course, long actor, boolean teacher) {
        if (teacher) access.staff(course, actor, false);
        else access.student(course, actor);
    }

    private Stored get(long course, long id, boolean lock) {
        return db.sql("SELECT id,course_id,version,media_id,published_at FROM lessons WHERE course_id=? AND id=? AND deleted_at IS NULL"
                        + (lock ? " FOR UPDATE" : "")).params(course, id).query((row, index) ->
                new Stored(row.getLong(1), row.getLong(2), row.getLong(3),
                        row.getObject(4, Long.class), row.getTimestamp(5) != null))
                .optional().orElseThrow(Lessons::missing);
    }

    private static Lesson view(ResultSet row, int index) throws SQLException {
        Timestamp published = row.getTimestamp("published_at");
        String state = row.getString("media_status");
        return new Lesson(row.getLong("id"), row.getLong("course_id"), row.getString("title"),
                row.getString("description"), row.getLong("version"), row.getString("kind"),
                published != null ? "PUBLISHED" : state == null ? "DRAFT" : state,
                row.getString("failure_code"), row.getInt("seconds"), row.getTimestamp("completed_at") != null);
    }

    static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Lesson not available for this account.");
    }

    static ResponseStatusException conflict(String text) {
        return new ResponseStatusException(HttpStatus.CONFLICT, text);
    }
}
