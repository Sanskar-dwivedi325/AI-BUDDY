package com.aibuddy.lms.assessment;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import com.aibuddy.lms.course.CourseAccess;
import com.aibuddy.lms.identity.IdentitySecurity.SessionIdentity;

@RestController
@RequestMapping("/api/v1")
class AssessmentController {
    private static final String T = "/teacher/courses/{course}";
    private static final String S = "/student/courses/{course}";
    private static final String A = "/admin/courses/{course}";
    record Edit(@NotNull @Min(0) Long version, @NotNull @Valid QuizService.Draft quiz) {}

    private final QuizService quizzes;
    private final AssignmentService work;
    private final JdbcClient db;
    private final CourseAccess access;

    AssessmentController(QuizService quizzes, AssignmentService work, JdbcClient db, CourseAccess access) {
        this.quizzes=quizzes;
        this.work=work;
        this.db=db;
        this.access=access;
    }

    @GetMapping(T + "/quizzes")
    List<QuizService.Summary> teacherQuizzes(@PathVariable long course, @AuthenticationPrincipal SessionIdentity actor) {
        return quizzes.list(course,actor.id(),true);
    }

    @GetMapping(S + "/quizzes")
    List<QuizService.Summary> studentQuizzes(@PathVariable long course, @AuthenticationPrincipal SessionIdentity actor) {
        return quizzes.list(course,actor.id(),false);
    }

    @GetMapping(A + "/quizzes")
    List<QuizService.Summary> adminQuizzes(@PathVariable long course,@AuthenticationPrincipal SessionIdentity actor) {
        return quizzes.list(course,actor.id(),true);
    }

    @PostMapping({T + "/quizzes", A + "/quizzes"})
    QuizService.Summary createQuiz(@PathVariable long course, @AuthenticationPrincipal SessionIdentity actor,
                                   @Valid @RequestBody QuizService.Draft input) {
        return quizzes.create(course,actor.id(),input);
    }

    @GetMapping({T + "/quizzes/{id}", A + "/quizzes/{id}"})
    QuizService.Editor editor(@PathVariable long course,@PathVariable long id,@AuthenticationPrincipal SessionIdentity actor) {
        return quizzes.editor(course,id,actor.id());
    }

    @PutMapping({T + "/quizzes/{id}", A + "/quizzes/{id}"})
    QuizService.Summary edit(@PathVariable long course,@PathVariable long id,
                             @AuthenticationPrincipal SessionIdentity actor,@Valid @RequestBody Edit input) {
        return quizzes.edit(course,id,actor.id(),input.version(),input.quiz());
    }

    @PostMapping({T + "/quizzes/{id}/publish", A + "/quizzes/{id}/publish"})
    QuizService.Summary publishQuiz(@PathVariable long course,@PathVariable long id,@AuthenticationPrincipal SessionIdentity actor) {
        return quizzes.publish(course,id,actor.id());
    }

    record QuizTitle(@jakarta.validation.constraints.NotBlank @Size(max=160) String title) {}

    @PutMapping(A + "/quizzes/{id}/title")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void renameQuiz(@PathVariable long course,@PathVariable long id,@AuthenticationPrincipal SessionIdentity actor,
                    @Valid @RequestBody QuizTitle input) {
        quizzes.rename(course,id,actor.id(),input.title());
    }

    @DeleteMapping(A + "/quizzes/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteQuiz(@PathVariable long course,@PathVariable long id,@AuthenticationPrincipal SessionIdentity actor) {
        quizzes.remove(course,id,actor.id());
    }

    @GetMapping(S + "/quizzes/{id}")
    QuizService.StartDetails quizStartDetails(@PathVariable long course,@PathVariable long id,
                                             @AuthenticationPrincipal SessionIdentity actor) {
        return quizzes.startDetails(course,id,actor.id());
    }

    record QuizDuration(@Min(0) long version, @Min(1) @jakarta.validation.constraints.Max(180) int durationMinutes) {}

    @PutMapping({T + "/quizzes/{id}/duration", A + "/quizzes/{id}/duration"})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void updateDuration(@PathVariable long course,@PathVariable long id,@AuthenticationPrincipal SessionIdentity actor,
                        @Valid @RequestBody QuizDuration input) {
        quizzes.updateDuration(course,id,actor.id(),input.version(),input.durationMinutes());
    }

    @PostMapping(S + "/quizzes/{id}/attempts")
    QuizService.Attempt start(@PathVariable long course,@PathVariable long id,@AuthenticationPrincipal SessionIdentity actor) {
        return quizzes.start(course,id,actor.id());
    }

    @GetMapping(S + "/attempts/{id}")
    QuizService.Attempt readAttempt(@PathVariable long course,@PathVariable long id,@AuthenticationPrincipal SessionIdentity actor) {
        return quizzes.attempt(course,id,actor.id(),null,false);
    }

    @PutMapping(S + "/attempts/{id}/answers")
    QuizService.Attempt save(@PathVariable long course,@PathVariable long id,
                             @AuthenticationPrincipal SessionIdentity actor,@Valid @RequestBody QuizService.Answer input) {
        return quizzes.attempt(course,id,actor.id(),input,false);
    }

    @PostMapping(S + "/attempts/{id}/submit")
    QuizService.Attempt submitQuiz(@PathVariable long course,@PathVariable long id,@AuthenticationPrincipal SessionIdentity actor) {
        return quizzes.attempt(course,id,actor.id(),null,true);
    }

    @GetMapping(T + "/assignments")
    List<AssignmentService.Assignment> teacherWork(@PathVariable long course,@AuthenticationPrincipal SessionIdentity actor) {
        return work.list(course,actor.id(),true);
    }

    @GetMapping(S + "/assignments")
    List<AssignmentService.Assignment> studentWork(@PathVariable long course,@AuthenticationPrincipal SessionIdentity actor) {
        return work.list(course,actor.id(),false);
    }

    @GetMapping(A + "/assignments")
    List<AssignmentService.Assignment> adminWork(@PathVariable long course,@AuthenticationPrincipal SessionIdentity actor) {
        return work.list(course,actor.id(),true);
    }

    @PostMapping(value={T + "/assignments", A + "/assignments"}, consumes="application/json")
    AssignmentService.Assignment createWork(@PathVariable long course,@AuthenticationPrincipal SessionIdentity actor,
                                            @Valid @RequestBody AssignmentService.Draft input) {
        return work.create(course,actor.id(),input,null);
    }

    @PostMapping(value={T + "/assignments", A + "/assignments"}, consumes="multipart/form-data")
    AssignmentService.Assignment uploadWork(@PathVariable long course,@AuthenticationPrincipal SessionIdentity actor,
                                            @Valid @RequestPart("draft") AssignmentService.Draft input,
                                            @RequestPart(value="file",required=false) MultipartFile file) throws IOException {
        return work.create(course,actor.id(),input,file == null ? null : pdfBytes(file));
    }

    @GetMapping("/{scope:teacher|student|admin}/courses/{course}/assignments/{id}/attachment")
    AssignmentService.Download workAttachment(@PathVariable String scope,@PathVariable long course,@PathVariable long id,
                                              @AuthenticationPrincipal SessionIdentity actor) {
        return work.attachment(course,id,actor.id(),scope);
    }

    @PostMapping({T + "/assignments/{id}/publish", A + "/assignments/{id}/publish"})
    AssignmentService.Assignment publishWork(@PathVariable long course,@PathVariable long id,@AuthenticationPrincipal SessionIdentity actor) {
        return work.publish(course,id,actor.id());
    }

    @PutMapping(path=A + "/assignments/{id}", consumes="application/json")
    AssignmentService.Assignment editWork(@PathVariable long course,@PathVariable long id,
            @AuthenticationPrincipal SessionIdentity actor,@Valid @RequestBody AssignmentService.Draft input) {
        return work.edit(course,id,actor.id(),input,null);
    }

    @PutMapping(path=A + "/assignments/{id}", consumes="multipart/form-data")
    AssignmentService.Assignment replaceWork(@PathVariable long course,@PathVariable long id,
            @AuthenticationPrincipal SessionIdentity actor,@Valid @RequestPart("draft") AssignmentService.Draft input,
            @RequestPart("file") MultipartFile file) throws IOException {
        return work.edit(course,id,actor.id(),input,pdfBytes(file));
    }

    @DeleteMapping(A + "/assignments/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteWork(@PathVariable long course,@PathVariable long id,@AuthenticationPrincipal SessionIdentity actor) {
        work.remove(course,id,actor.id());
    }

    @PostMapping(value=S + "/assignments/{id}/submissions",consumes="multipart/form-data")
    List<AssignmentService.Submission> submitWork(@PathVariable long course,@PathVariable long id,
                                                  @AuthenticationPrincipal SessionIdentity actor,
                                                  @RequestParam MultipartFile file) throws IOException {
        return work.submit(course,id,actor.id(),pdfBytes(file));
    }

    @PostMapping(S + "/assignments/{id}/confirm-form")
    List<AssignmentService.Submission> confirmForm(@PathVariable long course,@PathVariable long id,
                                                   @AuthenticationPrincipal SessionIdentity actor) {
        return work.submit(course,id,actor.id(),null);
    }

    @GetMapping(S + "/assignments/{id}/quiz-attempt")
    ManualQuizTimer.Attempt readManualQuiz(@PathVariable long course,@PathVariable long id,
                                           @AuthenticationPrincipal SessionIdentity actor) {
        return work.timedAttempt(course,id,actor.id(),false);
    }

    @PostMapping(S + "/assignments/{id}/quiz-attempt")
    ManualQuizTimer.Attempt startManualQuiz(@PathVariable long course,@PathVariable long id,
                                            @AuthenticationPrincipal SessionIdentity actor) {
        return work.timedAttempt(course,id,actor.id(),true);
    }

    record ManualQuizDuration(@Min(1) @jakarta.validation.constraints.Max(180) int durationMinutes) {}

    @PutMapping({T + "/assignments/{id}/duration", A + "/assignments/{id}/duration"})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void updateManualQuizDuration(@PathVariable long course,@PathVariable long id,@AuthenticationPrincipal SessionIdentity actor,
                                  @Valid @RequestBody ManualQuizDuration input) {
        work.updateDuration(course,id,actor.id(),input.durationMinutes());
    }

    private static byte[] pdfBytes(MultipartFile file) throws IOException {
        String name = file.getOriginalFilename();
        if (file.getSize() > 2 * 1024 * 1024 || name == null || !name.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose a PDF file up to 2 MiB.");
        }
        return file.getBytes();
    }

    @GetMapping(T + "/assignments/{id}/submissions")
    List<AssignmentService.Submission> teacherSubmissions(@PathVariable long course,@PathVariable long id,
                                                           @AuthenticationPrincipal SessionIdentity actor) {
        return work.submissions(course,id,actor.id(),true);
    }

    @GetMapping(S + "/assignments/{id}/submissions")
    List<AssignmentService.Submission> ownSubmissions(@PathVariable long course,@PathVariable long id,
                                                       @AuthenticationPrincipal SessionIdentity actor) {
        return work.submissions(course,id,actor.id(),false);
    }

    @GetMapping(T + "/assignments/{assignment}/submissions/{id}/download")
    AssignmentService.Download teacherDownload(@PathVariable long course,@PathVariable long assignment,@PathVariable long id,
                                                 @AuthenticationPrincipal SessionIdentity actor) {
        return work.download(course,assignment,id,actor.id(),true);
    }

    @GetMapping(S + "/assignments/{assignment}/submissions/{id}/download")
    AssignmentService.Download studentDownload(@PathVariable long course,@PathVariable long assignment,@PathVariable long id,
                                                 @AuthenticationPrincipal SessionIdentity actor) {
        return work.download(course,assignment,id,actor.id(),false);
    }

    @PutMapping(T + "/assignments/{assignment}/submissions/{id}/grade")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void grade(@PathVariable long course,@PathVariable long assignment,@PathVariable long id,
               @AuthenticationPrincipal SessionIdentity actor,@Valid @RequestBody AssignmentService.Grade input) {
        work.grade(course,assignment,id,actor.id(),input);
    }

    @PostMapping(T + "/assignments/{assignment}/submissions/{id}/release")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void release(@PathVariable long course,@PathVariable long assignment,@PathVariable long id,
                 @AuthenticationPrincipal SessionIdentity actor) {
        work.release(course,assignment,id,actor.id());
    }

    @GetMapping(S + "/progress")
    Map<String, Long> progress(@PathVariable long course,@AuthenticationPrincipal SessionIdentity actor) {
        access.student(course,actor.id());
        return db.sql("""
                WITH lesson_totals AS (
                    SELECT COUNT(*) AS lessons, COUNT(p.completed_at) AS completed
                    FROM lessons l LEFT JOIN lesson_progress p ON p.lesson_id=l.id AND p.student_id=:student
                    WHERE l.course_id=:course AND l.kind='LESSON' AND l.deleted_at IS NULL AND l.published_at IS NOT NULL
                ), quiz_totals AS (
                    SELECT COUNT(*) AS quizzes,
                        COUNT(CASE WHEN submitted THEN 1 END) AS quizzes_submitted
                    FROM (
                        SELECT EXISTS (
                            SELECT 1 FROM quiz_attempts a WHERE a.quiz_id=q.id AND a.student_id=:student
                              AND a.submitted_at IS NOT NULL
                        ) AS submitted FROM quizzes q WHERE q.course_id=:course AND q.published_at IS NOT NULL AND q.deleted_at IS NULL
                        UNION ALL
                        SELECT EXISTS (SELECT 1 FROM assignment_submissions s
                            WHERE s.assignment_id=m.id AND s.student_id=:student)
                        FROM assignments m WHERE m.course_id=:course AND m.published_at IS NOT NULL AND m.deleted_at IS NULL AND m.assessment_kind='QUIZ'
                    ) quiz_status
                ), attendance_totals AS (
                    SELECT COUNT(CASE WHEN a.status='PRESENT' THEN 1 END) AS present_count,
                        COUNT(CASE WHEN a.status='ABSENT' THEN 1 END) AS absent_count
                    FROM live_lectures l JOIN attendance_records a ON a.lecture_id=l.id AND a.student_id=:student
                    WHERE l.course_id=:course AND l.status<>'CANCELLED'
                )
                SELECT * FROM lesson_totals CROSS JOIN quiz_totals CROSS JOIN attendance_totals
                """).param("student",actor.id()).param("course",course).query((row,index) ->
                Map.of("lessons",row.getLong("lessons"),"completed",row.getLong("completed"),
                       "quizzes",row.getLong("quizzes"),"quizzesSubmitted",row.getLong("quizzes_submitted"),
                       "present",row.getLong("present_count"),"absent",row.getLong("absent_count"))).single();
    }
}
