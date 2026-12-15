package com.aibuddy.lms.attendance;

import java.sql.Types;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.aibuddy.lms.course.CourseAccess;
import com.aibuddy.lms.community.CourseNotifications;
import com.aibuddy.lms.live.LiveLectures;

@Service
public class AttendanceService {
    private static final Set<String> STATUS = Set.of("PRESENT", "ABSENT", "UNMARKED");
    record Row(int row, String identifier, Long studentId, String previous, String proposed, String resolution, String issue,
               long expected) {}
    record Preview(long id, long lectureId, long version, String state, List<Row> rows) {}
    record Mark(long studentId, String name, String email, String status) {}
    record ManualMark(long studentId, String status) {}
    record Correction(long id,long studentId,String studentName,String previous,String requested,String reason,
                      String state,String reviewerNote,long baseVersion) {}
    private record State(long id, long lecture, long version, String state) {}
    private record Previous(String status, long version) {}
    private final JdbcClient db;
    private final CourseAccess access;
    private final LiveLectures lectures;
    private final CourseNotifications notifications;

    AttendanceService(JdbcClient db, CourseAccess access, LiveLectures lectures, CourseNotifications notifications) {
        this.db = db;
        this.access = access;
        this.lectures = lectures;
        this.notifications = notifications;
    }

    @Transactional
    public Preview stage(long course, long lecture, long teacher, byte[] file) {
        check(course, lecture, teacher);
        return stageRows(course, lecture, teacher, AttendanceWorkbook.parse(file));
    }

    @Transactional
    public Preview stageManual(long course, long lecture, long teacher, List<ManualMark> submitted) {
        check(course, lecture, teacher);
        return stageRows(course, lecture, teacher, new AttendanceWorkbook.Parsed(false,
                IntStream.range(0, submitted.size()).mapToObj(index -> {
                    var mark = submitted.get(index);
                    return new AttendanceWorkbook.Entry(index + 1, Long.toString(mark.studentId()), mark.status(), null);
                }).toList()));
    }

    List<Mark> manualRoster(long course, long lecture, long teacher, long after, String query) {
        access.staff(course, teacher, false);
        lectures.requireLecture(course, lecture);
        return db.sql("""
                SELECT u.id,u.full_name,u.email,COALESCE(a.status,'UNMARKED')
                FROM enrollments e JOIN users u ON u.id=e.student_id AND u.status='ACTIVE' AND u.role='STUDENT'
                LEFT JOIN attendance_records a ON a.student_id=u.id AND a.lecture_id=:lecture
                WHERE e.course_id=:course AND e.revoked_at IS NULL AND u.id>:after
                    AND LOCATE(LOWER(:query),LOWER(CONCAT_WS(' ',u.full_name,u.email,u.id)))>0
                ORDER BY u.id LIMIT 50
                """).param("lecture", lecture).param("course", course).param("after", after).param("query", query.strip())
                .query((row, index) -> new Mark(row.getLong(1),row.getString(2),row.getString(3),row.getString(4))).list();
    }

    byte[] template(long course, long lecture, long actor) {
        access.staff(course, actor, false);
        lectures.requireLecture(course, lecture);
        return AttendanceWorkbook.template(roster(course, true).keySet().stream().sorted().toList());
    }

    private Preview stageRows(long course, long lecture, long teacher, AttendanceWorkbook.Parsed workbook) {
        var roster = roster(course, workbook.email());
        var marks = new HashMap<Long, Previous>();
        db.sql("SELECT student_id,status,version FROM attendance_records WHERE lecture_id=?").param(lecture)
                .query((row, index) -> Map.entry(row.getLong(1), new Previous(row.getString(2),row.getLong(3))))
                .list().forEach(entry -> marks.put(entry.getKey(), entry.getValue()));
        var key = new GeneratedKeyHolder();
        db.sql("INSERT INTO attendance_imports (lecture_id,teacher_id) VALUES (?,?)")
                .params(lecture, teacher).update(key, "id");
        long id = key.getKey().longValue();
        var used = new HashSet<Long>();
        for (var entry : workbook.entries()) {
            Long student = roster.get(entry.id().toLowerCase(Locale.ROOT));
            String issue = entry.problem();
            if (issue == null) {
                if (student == null) issue = "Student is not on the active roster.";
                else if (!STATUS.contains(entry.status())) issue = "Use p (Present), a (Absent), or um (Unmarked).";
                else if (!used.add(student)) issue = "Duplicate student row. Exclude the duplicate or re-upload.";
            }
            Previous previous = student == null ? null : marks.get(student);
            db.sql("""
                    INSERT INTO attendance_import_rows
                    (import_id,sheet_row,identifier,student_id,proposed,previous_status,expected_version,resolution,issue)
                    VALUES (:id,:number,:identifier,:student,:proposed,:previous,:expected,:resolution,:issue)
                    """).param("id", id).param("number", entry.row()).param("identifier", entry.id())
                    .param("student", student, Types.BIGINT)
                    .param("proposed", STATUS.contains(entry.status()) ? entry.status() : null, Types.VARCHAR)
                    .param("previous", previous == null ? null : previous.status(), Types.VARCHAR)
                    .param("expected", previous == null ? -1 : previous.version())
                    .param("resolution", issue == null ? "MATCHED" : "UNRESOLVED").param("issue", issue, Types.VARCHAR).update();
        }
        return preview(course, lecture, id, teacher);
    }

    Preview preview(long course, long lecture, long id, long teacher) {
        access.staff(course, teacher, false);
        lectures.requireLecture(course, lecture);
        State state = requireImport(lecture, id, teacher, false);
        return new Preview(state.id(), state.lecture(), state.version(), state.state(), rows(id));
    }

    @Transactional
    public Preview exclude(long course, long lecture, long id, long teacher, int row, long version) {
        check(course, lecture, teacher);
        requireVersion(requireImport(lecture, id, teacher, true), version);
        int changed = db.sql("""
                UPDATE attendance_import_rows SET resolution='EXCLUDED'
                WHERE import_id=? AND sheet_row=? AND resolution <> 'EXCLUDED'
                """).params(id, row).update();
        if (changed == 0) throw conflict("No attendance row was changed.");
        db.sql("UPDATE attendance_imports SET version=version+1 WHERE id=?").param(id).update();
        return preview(course, lecture, id, teacher);
    }

    @Transactional
    public Preview publish(long course, long lecture, long id, long teacher, long version) {
        check(course, lecture, teacher);
        db.sql("SELECT id FROM live_lectures WHERE id=? FOR UPDATE").param(lecture).query(Long.class).single();
        State state = requireImport(lecture, id, teacher, true);
        if (state.state().equals("PUBLISHED")) return preview(course, lecture, id, teacher);
        requireVersion(state, version);
        List<Row> staged = rows(id);
        if (staged.stream().anyMatch(row -> row.resolution().equals("UNRESOLVED"))) {
            throw conflict("Resolve or explicitly exclude flagged rows before publishing.");
        }
        var active = new HashSet<>(roster(course, false).values());
        var matched = staged.stream().filter(row -> row.resolution().equals("MATCHED")).toList();
        if (matched.isEmpty()) throw conflict("No matched rows remain to publish.");
        String title = lectureTitle(lecture);
        for (var row : matched) {
            if (!active.contains(row.studentId())) throw conflict("The roster changed. Re-upload and review.");
            int changed;
            if (row.expected() < 0) {
                try {
                    changed = db.sql("INSERT INTO attendance_records (lecture_id,student_id,status) VALUES (?,?,?)")
                            .params(lecture, row.studentId(), row.proposed()).update();
                } catch (org.springframework.dao.DuplicateKeyException concurrent) {
                    throw conflict("Attendance changed. Re-upload and review.");
                }
            } else {
                changed = db.sql("""
                        UPDATE attendance_records SET status=?,version=version+1 WHERE lecture_id=? AND student_id=? AND version=?
                        """).params(row.proposed(), lecture, row.studentId(), row.expected()).update();
            }
            if (changed != 1) throw conflict("Attendance changed. Re-upload and review.");
            if (!Objects.requireNonNullElse(row.previous(), "UNMARKED").equals(row.proposed())) {
                notifications.student(course, row.studentId(), "ATTENDANCE_UPDATED", "Attendance updated",
                        title + " — " + row.proposed(), attendancePath(lecture));
            }
        }
        db.sql("""
                UPDATE attendance_imports SET state='PUBLISHED',version=version+1,published_at=CURRENT_TIMESTAMP(6) WHERE id=?
                """).param(id).update();
        db.sql("""
                INSERT INTO outbox_events (id,event_type,aggregate_id,payload,occurred_at,available_at)
                VALUES (?,'ATTENDANCE_PUBLISHED',?,JSON_OBJECT('courseId',?,'lectureId',?,'importId',?),
                    UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                """).params(UUID.randomUUID().toString(), Long.toString(lecture), course, lecture, id).update();
        return preview(course, lecture, id, teacher);
    }

    List<Mark> published(long course, long lecture, long actor, String scope) {
        lectures.requireLecture(course, lecture);
        switch (scope) {
            case "student" -> access.student(course, actor);
            case "teacher" -> access.teacher(course, actor);
            case "admin" -> access.staff(course, actor, false);
            default -> throw new IllegalArgumentException("Attendance role");
        }
        return db.sql("""
                SELECT u.id,u.full_name,IF(?,u.email,NULL),COALESCE(a.status,'UNMARKED')
                FROM enrollments e JOIN users u ON u.id=e.student_id AND u.status='ACTIVE'
                LEFT JOIN attendance_records a ON a.student_id=u.id AND a.lecture_id=?
                WHERE e.course_id=? AND e.revoked_at IS NULL AND (? OR u.id=?)
                ORDER BY u.id LIMIT 2000
                """).params(!scope.equals("student"), lecture, course, !scope.equals("student"), actor)
                .query((row, index) -> new Mark(row.getLong(1),row.getString(2),row.getString(3),row.getString(4))).list();
    }

    @Transactional
    public void requestCorrection(long course,long lecture,long student,String requested,String reason) {
        access.student(course,student);
        lectures.requireLecture(course,lecture);
        if (!STATUS.contains(requested)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid attendance status.");
        lockLecture(lecture);
        if (db.sql("""
                SELECT EXISTS(SELECT 1 FROM attendance_corrections WHERE lecture_id=? AND student_id=? AND state='PENDING')
                """).params(lecture,student).query(Boolean.class).single()) {
            throw conflict("You already have a pending request.");
        }
        Previous mark=mark(lecture,student);
        if (mark.status().equals(requested)) throw conflict("This is already your attendance status.");
        db.sql("""
                INSERT INTO attendance_corrections(lecture_id,student_id,old_status,requested_status,base_version,reason)
                VALUES (?,?,?,?,?,?)
                """).params(lecture,student,mark.status(),requested,mark.version(),reason.strip()).update();
        notifications.teachers(course, "ATTENDANCE_REQUESTED", "Attendance correction requested",
                lectureTitle(lecture), attendancePath(lecture));
    }

    List<Correction> corrections(long course,long lecture,long actor,boolean teacher) {
        lectures.requireLecture(course,lecture);
        if (teacher) access.teacher(course,actor);
        else access.student(course,actor);
        return db.sql("""
                SELECT c.*,u.full_name FROM attendance_corrections c JOIN users u ON u.id=c.student_id
                WHERE c.lecture_id=? AND (? OR c.student_id=?) ORDER BY c.id DESC LIMIT 100
                """).params(lecture,teacher,actor).query(AttendanceService::correction).list();
    }

    @Transactional
    public void decideCorrection(long course,long lecture,long teacher,long id,boolean approve,String note) {
        check(course,lecture,teacher);
        lockLecture(lecture);
        var item=db.sql("""
                SELECT c.*,u.full_name FROM attendance_corrections c JOIN users u ON u.id=c.student_id
                WHERE c.lecture_id=? AND c.id=? FOR UPDATE
                """).params(lecture,id).query(AttendanceService::correction).optional()
                .orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!item.state().equals("PENDING")) throw conflict("This correction was already decided.");
        if (approve) {
            access.student(course,item.studentId());
            Previous current=mark(lecture,item.studentId());
            if (current.version()!=item.baseVersion()) {
                throw conflict("The published attendance changed. Reject this request so the student can resubmit.");
            }
            if (current.version()<0) {
                db.sql("INSERT INTO attendance_records(lecture_id,student_id,status) VALUES (?,?,?)")
                        .params(lecture,item.studentId(),item.requested()).update();
            } else {
                db.sql("UPDATE attendance_records SET status=?,version=version+1 WHERE lecture_id=? AND student_id=?")
                        .params(item.requested(),lecture,item.studentId()).update();
            }
            db.sql("""
                    INSERT INTO outbox_events(id,event_type,aggregate_id,payload,occurred_at,available_at)
                    VALUES (?,'ATTENDANCE_PUBLISHED',?,JSON_OBJECT('courseId',?,'lectureId',?),UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                    """).params(UUID.randomUUID().toString(),Long.toString(lecture),course,lecture).update();
        }
        db.sql("""
                UPDATE attendance_corrections SET state=?,reviewer_id=?,reviewer_note=?,resolved_at=CURRENT_TIMESTAMP(6)
                WHERE id=?
                """).params(approve ? "APPROVED" : "REJECTED",teacher,note.strip(),id).update();
        notifications.student(course, item.studentId(), "ATTENDANCE_DECIDED",
                approve ? "Attendance correction approved" : "Attendance correction declined",
                lectureTitle(lecture), attendancePath(lecture));
    }

    private String lectureTitle(long lecture) {
        return db.sql("SELECT title FROM live_lectures WHERE id=?").param(lecture).query(String.class).single();
    }

    private static String attendancePath(long lecture) {
        return "/live/" + lecture + "/attendance";
    }

    private void lockLecture(long lecture) {
        db.sql("SELECT id FROM live_lectures WHERE id=? FOR UPDATE").param(lecture).query(Long.class).single();
    }

    private Previous mark(long lecture,long student) {
        return db.sql("SELECT status,version FROM attendance_records WHERE lecture_id=? AND student_id=? FOR UPDATE")
                .params(lecture,student).query((row,index)->new Previous(row.getString(1),row.getLong(2)))
                .optional().orElse(new Previous("UNMARKED",-1));
    }

    private static Correction correction(java.sql.ResultSet row,int index) throws java.sql.SQLException {
        return new Correction(row.getLong("id"),row.getLong("student_id"),row.getString("full_name"),
                row.getString("old_status"),row.getString("requested_status"),row.getString("reason"),
                row.getString("state"),row.getString("reviewer_note"),row.getLong("base_version"));
    }

    private Map<String, Long> roster(long course, boolean email) {
        var roster = new HashMap<String, Long>();
        db.sql("""
                SELECT u.id,u.email,u.verified_at FROM enrollments e JOIN users u ON u.id=e.student_id
                WHERE e.course_id=? AND e.revoked_at IS NULL AND u.role='STUDENT' AND u.status='ACTIVE'
                """).param(course).query((row, index) -> Map.entry(
                        email ? row.getTimestamp(3) == null ? "" : row.getString(2) : Long.toString(row.getLong(1)),
                        row.getLong(1))).list().forEach(entry -> {
                    if (!entry.getKey().isBlank()) roster.put(entry.getKey(), entry.getValue());
                });
        return roster;
    }

    private List<Row> rows(long id) {
        return db.sql("""
                SELECT r.sheet_row,COALESCE(u.email,r.identifier),r.student_id,r.previous_status,r.proposed,
                    r.resolution,r.issue,r.expected_version
                FROM attendance_import_rows r LEFT JOIN users u ON u.id=r.student_id
                WHERE r.import_id=? ORDER BY r.sheet_row
                """).param(id).query((row, index) -> new Row(row.getInt(1),row.getString(2),row.getObject(3,Long.class),
                row.getString(4),row.getString(5),row.getString(6),row.getString(7),row.getLong(8))).list();
    }

    private State requireImport(long lecture, long id, long teacher, boolean lock) {
        return db.sql("SELECT id,lecture_id,version,state FROM attendance_imports WHERE id=? AND lecture_id=? AND teacher_id=?"
                        + (lock ? " FOR UPDATE" : "")).params(id, lecture, teacher)
                .query((row, index) -> new State(row.getLong(1),row.getLong(2),row.getLong(3),row.getString(4)))
                .optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private void check(long course, long lecture, long teacher) {
        access.staff(course, teacher, true);
        lectures.requireLecture(course, lecture);
    }

    private static void requireVersion(State state, long expected) {
        if (!state.state().equals("REVIEW") || state.version() != expected) {
            throw conflict("The review is stale. Reload it before continuing.");
        }
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }
}
