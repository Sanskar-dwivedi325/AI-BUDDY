package com.aibuddy.lms.assessment;

import java.io.IOException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.apache.pdfbox.Loader;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import com.aibuddy.lms.course.CourseAccess;
import com.aibuddy.lms.community.CourseNotifications;
import com.aibuddy.lms.media.PrivateStorage;

@Service
public class AssignmentService {
    record Draft(@NotBlank @Size(max=160) String title, @NotBlank @Size(max=8000) String instructions,
                 @NotNull Instant dueAt, @Min(1) @Max(1000) int maxMarks, boolean allowResubmission) {}
    record Assignment(long id, String title, String instructions, Instant dueAt, int maxMarks,
                      boolean allowResubmission, boolean published) {}
    record Grade(@Min(0) int marks, @NotNull @Size(max=4000) String feedback) {}
    record Submission(long id, long studentId, int number, Instant submittedAt, Integer marks,
                      String feedback, boolean released) {}
    record Download(String url) {}

    private final JdbcClient db;
    private final CourseAccess access;
    private final PrivateStorage storage;
    private final CourseNotifications notifications;

    AssignmentService(JdbcClient db, CourseAccess access, PrivateStorage storage, CourseNotifications notifications) {
        this.db = db;
        this.access = access;
        this.storage = storage;
        this.notifications = notifications;
    }

    List<Assignment> list(long course, long actor, boolean teacher) {
        scope(course,actor,teacher);
        return db.sql("SELECT * FROM assignments WHERE course_id=? AND (? OR published_at IS NOT NULL) ORDER BY id DESC LIMIT 100")
                .params(course,teacher).query(AssignmentService::assignment).list();
    }

    @Transactional
    public Assignment create(long course, long teacher, Draft input) {
        access.teacher(course,teacher);
        if (!input.dueAt().isAfter(Instant.now())) throw QuizService.conflict("Choose a future deadline.");
        var key = new GeneratedKeyHolder();
        db.sql("""
                INSERT INTO assignments (course_id,title,instructions,due_at,max_marks,allow_resubmission)
                VALUES (?,?,?,?,?,?)
                """).params(course,input.title().strip(),input.instructions().strip(),Timestamp.from(input.dueAt()),
                input.maxMarks(),input.allowResubmission()).update(key,"id");
        return get(course,key.getKey().longValue(),true,false);
    }

    @Transactional
    public Assignment publish(long course, long id, long teacher) {
        access.teacher(course,teacher);
        var item = get(course,id,true,true);
        if (!item.published()) {
            if (!item.dueAt().isAfter(Instant.now())) throw QuizService.conflict("The deadline has passed.");
            db.sql("UPDATE assignments SET published_at=CURRENT_TIMESTAMP(6) WHERE id=?").param(id).update();
            notifications.students(course, "ASSIGNMENT_PUBLISHED", "New assignment", item.title(),
                    "/assessments#assignments");
        }
        return get(course,id,true,false);
    }

    @Transactional
    public List<Submission> submit(long course, long id, long student, byte[] file) {
        access.student(course,student);
        var item = get(course,id,false,true);
        if (!item.dueAt().isAfter(Instant.now())) throw QuizService.conflict("The assignment deadline has passed.");
        int previous = db.sql("SELECT COUNT(*) FROM assignment_submissions WHERE assignment_id=? AND student_id=?")
                .params(id,student).query(Integer.class).single();
        if ((previous > 0 && !item.allowResubmission()) || previous >= 10) {
            throw QuizService.conflict("No submission versions remain.");
        }
        validatePdf(file);
        if (!item.dueAt().isAfter(Instant.now())) throw QuizService.conflict("The assignment deadline has passed.");
        String key = "submissions/" + UUID.randomUUID() + ".pdf";
        storage.store(key,"application/octet-stream",file);
        if (!item.dueAt().isAfter(Instant.now())) throw QuizService.conflict("The assignment deadline has passed.");
        db.sql("INSERT INTO assignment_submissions (assignment_id,student_id,number,object_key) VALUES (?,?,?,?)")
                .params(id,student,previous+1,key).update();
        notifications.teachers(course, "ASSIGNMENT_SUBMITTED", "Assignment submitted", item.title(),
                "/assessments#assignments");
        return submissions(course,id,student,false);
    }

    List<Submission> submissions(long course, long assignment, long actor, boolean teacher) {
        scope(course,actor,teacher);
        get(course,assignment,teacher,false);
        return db.sql("""
                SELECT * FROM assignment_submissions WHERE assignment_id=? AND (? OR student_id=?)
                ORDER BY submitted_at DESC,id DESC LIMIT 100
                """).params(assignment,teacher,actor).query((row,index) -> {
                    boolean released = row.getTimestamp("released_at") != null;
                    return new Submission(row.getLong("id"),row.getLong("student_id"),row.getInt("number"),
                            row.getTimestamp("submitted_at").toInstant(),
                            teacher || released ? row.getObject("marks",Integer.class) : null,
                            teacher || released ? row.getString("feedback") : null,released);
                }).list();
    }

    Download download(long course, long assignment, long id, long actor, boolean teacher) {
        scope(course,actor,teacher);
        get(course,assignment,teacher,false);
        String key = db.sql("""
                SELECT object_key FROM assignment_submissions WHERE id=? AND assignment_id=? AND (? OR student_id=?)
                """).params(id,assignment,teacher,actor).query(String.class).optional().orElseThrow(QuizService::missing);
        return new Download(storage.submissionUrl(key));
    }

    @Transactional
    public void grade(long course, long assignment, long id, long teacher, Grade input) {
        access.teacher(course,teacher);
        var item = get(course,assignment,true,false);
        if (input.marks() > item.maxMarks()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Grade exceeds the maximum marks.");
        }
        if (db.sql("""
                UPDATE assignment_submissions SET marks=?,feedback=? WHERE id=? AND assignment_id=? AND released_at IS NULL
                """).params(input.marks(),input.feedback(),id,assignment).update() != 1) {
            throw QuizService.conflict("This submission is unavailable or its grade is already released.");
        }
    }

    @Transactional
    public void release(long course, long assignment, long id, long teacher) {
        access.teacher(course,teacher);
        var item = get(course,assignment,true,false);
        int changed = db.sql("""
                UPDATE assignment_submissions SET released_at=CURRENT_TIMESTAMP(6)
                WHERE id=? AND assignment_id=? AND marks IS NOT NULL AND released_at IS NULL
                """).params(id,assignment).update();
        if (changed == 0 && !db.sql("""
                SELECT EXISTS(SELECT 1 FROM assignment_submissions WHERE id=? AND assignment_id=? AND released_at IS NOT NULL)
                """).params(id,assignment).query(Boolean.class).single()) {
            throw QuizService.conflict("Save a grade before releasing feedback.");
        }
        if (changed == 1) {
            long student = db.sql("SELECT student_id FROM assignment_submissions WHERE id=?")
                    .param(id).query(Long.class).single();
            notifications.student(course, student, "ASSIGNMENT_GRADED", "Assignment feedback released",
                    item.title(), "/assessments#assignments");
        }
    }

    private Assignment get(long course,long id,boolean teacher,boolean lock) {
        return db.sql("SELECT * FROM assignments WHERE course_id=? AND id=? AND (? OR published_at IS NOT NULL)"
                        + (lock ? " FOR UPDATE" : ""))
                .params(course,id,teacher).query(AssignmentService::assignment).optional().orElseThrow(QuizService::missing);
    }

    private static Assignment assignment(ResultSet row, int index) throws SQLException {
        return new Assignment(row.getLong("id"),row.getString("title"),row.getString("instructions"),
                row.getTimestamp("due_at").toInstant(),row.getInt("max_marks"),row.getBoolean("allow_resubmission"),
                row.getTimestamp("published_at") != null);
    }

    private void scope(long course,long actor,boolean teacher) {
        if (teacher) access.teacher(course,actor);
        else access.student(course,actor);
    }

    private static void validatePdf(byte[] bytes) {
        if (bytes.length == 0 || bytes.length > 2 * 1024 * 1024) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a PDF file up to 2 MiB.");
        }
        try (var pdf = Loader.loadPDF(bytes)) {
            if (pdf.isEncrypted() || pdf.getNumberOfPages() == 0 || pdf.getNumberOfPages() > 100) {
                throw new IOException("Unsupported PDF.");
            }
        } catch (IOException | RuntimeException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a valid, unencrypted PDF of up to 100 pages.");
        }
    }
}
