package com.aibuddy.lms.assessment;

import java.io.IOException;
import java.net.URI;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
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
    enum Kind { ASSIGNMENT, QUIZ }
    record Draft(@NotBlank @Size(max=160) String title, @NotBlank @Size(max=8000) String instructions,
                 Instant dueAt, @Min(1) @Max(1000) int maxMarks, Boolean allowResubmission,
                 Kind kind, @Size(max=2048) String formUrl,@Min(1) @Max(180) Integer durationMinutes) {}
    record Assignment(long id, String title, String instructions, Instant dueAt, int maxMarks,
                      boolean allowResubmission, boolean published, Kind kind, String formUrl, boolean hasAttachment,
                      Integer durationMinutes) {}
    record Grade(@Min(0) int marks, @NotNull @Size(max=4000) String feedback) {}
    record Submission(long id, long studentId, String studentName, String studentEmail, int number, Instant submittedAt, Integer marks,
                      String feedback, boolean released, boolean hasFile, boolean timedOut) {}
    record Download(String url) {}

    private final JdbcClient db;
    private final CourseAccess access;
    private final PrivateStorage storage;
    private final CourseNotifications notifications;
    private final ManualQuizTimer timers;

    AssignmentService(JdbcClient db, CourseAccess access, PrivateStorage storage, CourseNotifications notifications,
                      ManualQuizTimer timers) {
        this.db = db;
        this.access = access;
        this.storage = storage;
        this.notifications = notifications;
        this.timers = timers;
    }

    List<Assignment> list(long course, long actor, boolean teacher) {
        if (teacher) access.staff(course,actor,false);
        else access.student(course,actor);
        return list(course, teacher);
    }

    List<Assignment> list(long course, boolean teacher) {
        return db.sql("SELECT * FROM assignments WHERE course_id=? AND deleted_at IS NULL AND (? OR published_at IS NOT NULL) ORDER BY id DESC LIMIT 100")
                .params(course,teacher).query((row,index) -> assignment(row,teacher)).list();
    }

    @Transactional
    public Assignment create(long course, long teacher, Draft input, byte[] attachment) {
        access.staff(course,teacher,true);
        String form = googleForm(input.formUrl());
        Kind kind = input.kind() == null ? Kind.ASSIGNMENT : input.kind();
        Instant due = deadline(input,kind);
        if (due!=null && !due.isAfter(Instant.now())) throw QuizService.conflict("Choose a future deadline.");
        var key = new GeneratedKeyHolder();
        db.sql("""
                INSERT INTO assignments (course_id,title,instructions,due_at,max_marks,allow_resubmission,assessment_kind,
                    form_url,attachment_key,duration_minutes)
                VALUES (:course,:title,:instructions,:due,:marks,:resubmit,:kind,:form,:key,:duration)
                """).param("course",course).param("title",input.title().strip()).param("instructions",input.instructions().strip())
                .param("due",timestamp(due),Types.TIMESTAMP).param("marks",input.maxMarks())
                .param("resubmit",Boolean.TRUE.equals(input.allowResubmission())).param("kind",kind.name())
                .param("form",form,Types.VARCHAR).param("key",attachment==null ? null : storePdf("assessment-materials/",attachment),Types.VARCHAR)
                .param("duration",input.durationMinutes(),Types.INTEGER).update(key,"id");
        return get(course,key.getKey().longValue(),true,false);
    }

    @Transactional
    public Assignment publish(long course, long id, long teacher) {
        access.staff(course,teacher,true);
        var item = get(course,id,true,true);
        if (!item.published()) {
            if (item.dueAt()!=null && !item.dueAt().isAfter(Instant.now())) throw QuizService.conflict("The deadline has passed.");
            db.sql("UPDATE assignments SET published_at=CURRENT_TIMESTAMP(6) WHERE id=?").param(id).update();
            notifications.students(course, "ASSIGNMENT_PUBLISHED", item.kind() == Kind.QUIZ ? "New quiz" : "New assignment",
                    item.title(), assessmentLink(item), "assignment:" + id);
        }
        return get(course,id,true,false);
    }

    @Transactional
    public Assignment edit(long course,long id,long actor,Draft input,byte[] attachment) {
        access.staff(course,actor,true);
        var current=get(course,id,true,true);
        if (current.durationMinutes()!=null && input.durationMinutes()==null) {
            throw QuizService.conflict("Keep a duration for timed quizzes.");
        }
        Instant due=deadline(input,current.kind());
        String form=googleForm(input.formUrl());
        boolean started=db.sql("""
                SELECT EXISTS(SELECT 1 FROM assignment_submissions WHERE assignment_id=?)
                    OR EXISTS(SELECT 1 FROM manual_quiz_attempts WHERE assignment_id=?)
                """).params(id,id).query(Boolean.class).single();
        if (started && (current.maxMarks()!=input.maxMarks()
                || !java.util.Objects.equals(current.formUrl(),form))) {
            throw QuizService.conflict("Marks and submission method cannot change after students submit.");
        }
        String key=attachment==null ? null : storePdf("assessment-materials/",attachment);
        db.sql("""
                UPDATE assignments SET title=:title,instructions=:instructions,due_at=:due,max_marks=:marks,
                    allow_resubmission=:resubmit,form_url=:form,attachment_key=COALESCE(:attachment,attachment_key),
                    duration_minutes=:duration
                WHERE id=:id
                """).param("title",input.title().strip()).param("instructions",input.instructions().strip())
                .param("due",timestamp(due),Types.TIMESTAMP).param("marks",input.maxMarks())
                .param("resubmit",Boolean.TRUE.equals(input.allowResubmission()))
                .param("form",form,java.sql.Types.VARCHAR).param("attachment",key,java.sql.Types.VARCHAR)
                .param("id",id).param("duration",input.durationMinutes(),Types.INTEGER).update();
        return get(course,id,true,false);
    }

    @Transactional
    public void remove(long course,long id,long actor) {
        access.staff(course,actor,true);
        get(course,id,true,true);
        db.sql("UPDATE assignments SET deleted_at=CURRENT_TIMESTAMP(6) WHERE id=?").param(id).update();
    }

    @Transactional
    public ManualQuizTimer.Attempt timedAttempt(long course,long id,long student,boolean start) {
        access.student(course,student);
        var item=get(course,id,false,true);
        if (item.durationMinutes()==null) throw QuizService.missing();
        return timers.view(item,student,start);
    }

    @Transactional
    public void updateDuration(long course,long id,long actor,int minutes) {
        access.staff(course,actor,true);
        var item=get(course,id,true,true);
        if (item.kind()!=Kind.QUIZ) throw QuizService.missing();
        db.sql("UPDATE assignments SET due_at=NULL,duration_minutes=? WHERE id=?").params(minutes,id).update();
    }

    @Transactional
    public List<Submission> submit(long course, long id, long student, byte[] file) {
        access.student(course,student);
        var item = get(course,id,false,true);
        if ((file == null) != (item.formUrl() != null)) throw QuizService.conflict("Use the submission method for this assessment.");
        int number = item.durationMinutes()==null ? nextSubmission(item,student) : timers.activeNumber(id,student);
        String key = file == null ? null : storePdf("submissions/", file);
        if (item.durationMinutes()==null) requireOpen(item);
        else timers.activeNumber(id,student);
        db.sql("INSERT INTO assignment_submissions (assignment_id,student_id,number,object_key) VALUES (?,?,?,?)")
                .params(id,student,number,key).update();
        if (item.durationMinutes()!=null) timers.complete(id,student,number,false);
        notifications.teachers(course, "ASSIGNMENT_SUBMITTED", item.kind() == Kind.QUIZ ? "Quiz submitted" : "Assignment submitted",
                item.title(), assessmentLink(item));
        return submissions(course,id,student,false);
    }

    List<Submission> submissions(long course, long assignment, long actor, boolean teacher) {
        scope(course,actor,teacher);
        get(course,assignment,teacher,false);
        return db.sql("""
                SELECT s.*,u.full_name,u.email FROM assignment_submissions s JOIN users u ON u.id=s.student_id
                WHERE s.assignment_id=? AND (? OR s.student_id=?) ORDER BY s.submitted_at DESC,s.id DESC LIMIT 100
                """).params(assignment,teacher,actor).query((row,index) -> {
                    boolean released = row.getTimestamp("released_at") != null;
                    return new Submission(row.getLong("id"),row.getLong("student_id"),
                            teacher ? row.getString("full_name") : null, teacher ? row.getString("email") : null,row.getInt("number"),
                            row.getTimestamp("submitted_at").toInstant(),
                            teacher || released ? row.getObject("marks",Integer.class) : null,
                            teacher || released ? row.getString("feedback") : null,released,row.getString("object_key") != null,
                            row.getBoolean("timed_out"));
                }).list();
    }

    Download download(long course, long assignment, long id, long actor, boolean teacher) {
        scope(course,actor,teacher);
        get(course,assignment,teacher,false);
        String key = db.sql("""
                SELECT object_key FROM assignment_submissions WHERE id=? AND assignment_id=? AND (? OR student_id=?) AND object_key IS NOT NULL
                """).params(id,assignment,teacher,actor).query(String.class).optional().orElseThrow(QuizService::missing);
        return new Download(storage.submissionUrl(key));
    }

    @Transactional
    public Download attachment(long course, long id, long actor, String scope) {
        boolean staff = !scope.equals("student");
        if (staff) access.staff(course,actor,false);
        else access.student(course,actor);
        var item=get(course,id,staff,!staff);
        if (!staff && item.durationMinutes()!=null) timers.activeNumber(id,actor);
        String key = db.sql("SELECT attachment_key FROM assignments WHERE id=? AND attachment_key IS NOT NULL")
                .param(id).query(String.class).optional().orElseThrow(QuizService::missing);
        return new Download(storage.submissionUrl(key, "assessment.pdf"));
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
            notifications.student(course, student, "ASSIGNMENT_GRADED", item.kind() == Kind.QUIZ ? "Quiz feedback released" : "Assignment feedback released",
                    item.title(), assessmentLink(item));
        }
    }

    private Assignment get(long course,long id,boolean teacher,boolean lock) {
        return db.sql("SELECT * FROM assignments WHERE course_id=? AND id=? AND deleted_at IS NULL AND (? OR published_at IS NOT NULL)"
                        + (lock ? " FOR UPDATE" : ""))
                .params(course,id,teacher).query((row,index) -> assignment(row,true)).optional().orElseThrow(QuizService::missing);
    }

    private static Assignment assignment(ResultSet row, boolean showFormUrl) throws SQLException {
        var due=row.getTimestamp("due_at");
        var duration=row.getObject("duration_minutes",Integer.class);
        return new Assignment(row.getLong("id"),row.getString("title"),
                showFormUrl || duration==null ? row.getString("instructions") : "",
                due==null ? null : due.toInstant(),row.getInt("max_marks"),row.getBoolean("allow_resubmission"),
                row.getTimestamp("published_at") != null, Kind.valueOf(row.getString("assessment_kind")),
                showFormUrl || duration==null ? row.getString("form_url") : null,row.getString("attachment_key") != null,duration);
    }

    private int nextSubmission(Assignment item,long student) {
        requireOpen(item);
        int previous=db.sql("SELECT COUNT(*) FROM assignment_submissions WHERE assignment_id=? AND student_id=?")
                .params(item.id(),student).query(Integer.class).single();
        if ((previous>0 && !item.allowResubmission()) || previous>=10) throw QuizService.conflict("No submission versions remain.");
        return previous+1;
    }

    private static void requireOpen(Assignment item) {
        if (item.dueAt()==null || !item.dueAt().isAfter(Instant.now())) {
            throw QuizService.conflict("The assessment deadline has passed.");
        }
    }

    private static Instant deadline(Draft input,Kind kind) {
        if (kind==Kind.QUIZ && input.durationMinutes()!=null) return null;
        if (input.durationMinutes()!=null || input.dueAt()==null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,kind==Kind.QUIZ
                    ? "Enter a quiz duration." : "Enter an assignment deadline.");
        }
        return input.dueAt();
    }

    private static Timestamp timestamp(Instant value) { return value==null ? null : Timestamp.from(value); }

    private static String assessmentLink(Assignment item) {
        return item.kind() == Kind.QUIZ ? "/assessments#quizzes" : "/assessments#assignments";
    }

    private String storePdf(String prefix, byte[] bytes) {
        validatePdf(bytes);
        String key = prefix + UUID.randomUUID() + ".pdf";
        storage.store(key, "application/octet-stream", bytes);
        return key;
    }

    private static String googleForm(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            URI uri = URI.create(value.strip());
            if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getUserInfo() == null
                    && (uri.getPort() == -1 || uri.getPort() == 443) && uri.getFragment() == null) {
                String host = uri.getHost();
                String path = uri.getRawPath();
                if (("forms.gle".equalsIgnoreCase(host) && path.matches("/[A-Za-z0-9_-]+/?"))
                        || ("docs.google.com".equalsIgnoreCase(host)
                        && path.matches("/forms/(?:u/[0-9]+/)?d/(?:e/)?[A-Za-z0-9_-]+/viewform/?"))) {
                    return uri.toASCIIString();
                }
            }
        } catch (IllegalArgumentException invalid) {
            // Reject malformed URLs with the same error as unsupported Google Forms URLs.
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a Google Forms responder link.");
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
