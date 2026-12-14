package com.aibuddy.lms.assessment;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import com.aibuddy.lms.course.CourseAccess;
import com.aibuddy.lms.community.CourseNotifications;

@Service
public class QuizService {
    record Question(@NotBlank @Size(max=500) String prompt,
                    @NotNull @Size(min=2,max=8) List<@NotBlank @Size(max=240) String> options, @Min(0) int correct,
                    @Min(1) @Max(100) Integer points) {
        Question { if (points == null) points = 1; }
    }
    record Prompt(String prompt, List<String> options) {}
    record Draft(@NotBlank @Size(max=160) String title, @Min(1) @Max(180) int durationMinutes,
                 @Min(1) @Max(5) int maxAttempts, @NotNull Instant opensAt, @NotNull Instant closesAt,
                 @NotNull @Size(min=1,max=50) List<@NotNull @Valid Question> questions) {}
    record Summary(long id, String title, int durationMinutes, int maxAttempts, Instant opensAt, Instant closesAt,
                   boolean published, long version) {}
    record Editor(Summary quiz, List<Question> questions) {}
    record Answer(@Min(0) int question, @Min(0) int option) {}
    record Attempt(long id, Instant deadline, boolean submitted, Integer score, int total, List<Prompt> questions,
                   Map<Integer,Integer> answers) {}
    private record Stored(Summary quiz, List<Question> questions) {}
    private record Record(long id, long quiz, Instant deadline, Instant submittedAt, Integer score) {}
    private final JdbcClient db;
    private final CourseAccess access;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final CourseNotifications notifications;

    QuizService(JdbcClient db, CourseAccess access, ObjectMapper json, TransactionTemplate tx,
                CourseNotifications notifications) {
        this.db = db;
        this.access = access;
        this.json = json;
        this.tx = tx;
        this.notifications = notifications;
    }

    List<Summary> list(long course, long actor, boolean teach) {
        if (teach) access.staff(course, actor, false);
        else access.student(course, actor);
        return list(course, teach);
    }

    List<Summary> list(long course, boolean teach) {
        return db.sql("SELECT * FROM quizzes WHERE course_id=? AND deleted_at IS NULL AND (? OR published_at IS NOT NULL) ORDER BY id DESC LIMIT 100")
                .params(course, teach).query(QuizService::summary).list();
    }

    Editor editor(long course, long quiz, long teacher) {
        access.staff(course, teacher, false);
        var item = quiz(course, quiz, false);
        return new Editor(item.quiz(), item.questions());
    }

    @Transactional
    public Summary create(long course, long teacher, Draft input) {
        access.staff(course, teacher, true);
        validate(input);
        var key = new GeneratedKeyHolder();
        db.sql("""
                INSERT INTO quizzes (course_id,title,duration_minutes,max_attempts,opens_at,closes_at,questions,max_points)
                VALUES (?,?,?,?,?,?,?,?)
                """).params(course,input.title().strip(),input.durationMinutes(),input.maxAttempts(),
                Timestamp.from(input.opensAt()),Timestamp.from(input.closesAt()),json.writeValueAsString(input.questions()),total(input.questions()))
                .update(key,"id");
        return quiz(course,key.getKey().longValue(),false).quiz();
    }

    @Transactional
    public Summary edit(long course, long id, long teacher, long version, Draft input) {
        access.staff(course, teacher, true);
        validate(input);
        if (db.sql("""
                UPDATE quizzes SET title=?,duration_minutes=?,max_attempts=?,opens_at=?,closes_at=?,questions=?,max_points=?,version=version+1
                WHERE id=? AND course_id=? AND version=? AND published_at IS NULL AND deleted_at IS NULL
                """).params(input.title().strip(),input.durationMinutes(),input.maxAttempts(),Timestamp.from(input.opensAt()),
                Timestamp.from(input.closesAt()),json.writeValueAsString(input.questions()),total(input.questions()),id,course,version).update() != 1) {
            throw conflict("This quiz changed or was published. Reload the draft.");
        }
        return quiz(course,id,false).quiz();
    }

    @Transactional
    public Summary publish(long course, long id, long teacher) {
        access.staff(course, teacher, true);
        Stored row = quiz(course,id,true);
        if (!row.quiz().published()) {
            if (!row.quiz().closesAt().isAfter(Instant.now())) throw conflict("This quiz has already closed.");
            db.sql("UPDATE quizzes SET published_at=CURRENT_TIMESTAMP(6),version=version+1 WHERE id=?").param(id).update();
            notifications.students(course, "QUIZ_PUBLISHED", "New quiz", row.quiz().title(), "/assessments#quizzes");
        }
        return quiz(course,id,false).quiz();
    }

    @Transactional
    public void rename(long course,long id,long actor,String title) {
        access.staff(course,actor,true);
        quiz(course,id,true);
        db.sql("UPDATE quizzes SET title=?,version=version+1 WHERE id=?").params(title.strip(),id).update();
    }

    @Transactional
    public void remove(long course,long id,long actor) {
        access.staff(course,actor,true);
        quiz(course,id,true);
        db.sql("UPDATE quizzes SET deleted_at=CURRENT_TIMESTAMP(6),version=version+1 WHERE id=?").param(id).update();
    }

    @Transactional
    public Attempt start(long course, long id, long student) {
        access.student(course, student);
        Stored chosen = quiz(course,id,true);
        if (!chosen.quiz().published()) throw missing();
        Instant now = Instant.now();
        var active = db.sql("""
                SELECT * FROM quiz_attempts WHERE quiz_id=? AND student_id=? AND submitted_at IS NULL
                ORDER BY number DESC LIMIT 1 FOR UPDATE
                """).params(id,student).query(QuizService::row).optional();
        if (active.isPresent() && active.get().deadline().isAfter(now)) return view(active.get(), chosen);
        active.ifPresent(previous -> score(previous,chosen));
        if (now.isBefore(chosen.quiz().opensAt()) || !now.isBefore(chosen.quiz().closesAt())) {
            throw conflict("The quiz is not accepting attempts.");
        }
        int next = db.sql("SELECT COUNT(*) FROM quiz_attempts WHERE quiz_id=? AND student_id=?")
                .params(id,student).query(Integer.class).single() + 1;
        if (next > chosen.quiz().maxAttempts()) throw conflict("No attempts remain.");
        Instant deadline = now.plus(Duration.ofMinutes(chosen.quiz().durationMinutes()));
        if (chosen.quiz().closesAt().isBefore(deadline)) deadline = chosen.quiz().closesAt();
        var key = new GeneratedKeyHolder();
        db.sql("INSERT INTO quiz_attempts (quiz_id,student_id,number,deadline) VALUES (?,?,?,?)")
                .params(id,student,next,Timestamp.from(deadline)).update(key,"id");
        return view(new Record(key.getKey().longValue(),id,deadline,null,null),chosen);
    }

    @Transactional
    public Attempt attempt(long course, long id, long student, Answer answer, boolean submit) {
        access.student(course, student);
        Record current = db.sql("""
                SELECT a.* FROM quiz_attempts a JOIN quizzes q ON q.id=a.quiz_id
                WHERE a.id=? AND a.student_id=? AND q.course_id=? AND q.deleted_at IS NULL FOR UPDATE
                """).params(id,student,course).query(QuizService::row).optional().orElseThrow(QuizService::missing);
        Stored chosen = quiz(course,current.quiz(),false);
        if (current.submittedAt() == null) {
            if (!current.deadline().isAfter(Instant.now()) || submit) return view(score(current,chosen),chosen);
            if (answer != null) {
                if (answer.question() >= chosen.questions().size() ||
                        answer.option() >= chosen.questions().get(answer.question()).options().size()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid answer option.");
                }
                db.sql("""
                        INSERT INTO quiz_answers (attempt_id,question_index,option_index) VALUES (?,?,?) AS incoming
                        ON DUPLICATE KEY UPDATE option_index=incoming.option_index
                        """).params(id,answer.question(),answer.option()).update();
            }
        }
        return view(current,chosen);
    }

    @Scheduled(fixedDelay = 30000)
    void finishExpired() {
        tx.executeWithoutResult(status -> {
            var records = db.sql("""
                    SELECT a.* FROM quiz_attempts a JOIN quizzes q ON q.id=a.quiz_id AND q.deleted_at IS NULL
                    WHERE a.submitted_at IS NULL AND a.deadline<=CURRENT_TIMESTAMP(6)
                    ORDER BY a.deadline LIMIT 30 FOR UPDATE SKIP LOCKED
                    """).query(QuizService::row).list();
            for (var row : records) {
                long course = db.sql("SELECT course_id FROM quizzes WHERE id=?").param(row.quiz()).query(Long.class).single();
                score(row,quiz(course,row.quiz(),false));
            }
        });
    }

    private Record score(Record row, Stored chosen) {
        var answers = answers(row.id());
        int score = 0;
        for (int index=0; index<chosen.questions().size(); index++) {
            var question = chosen.questions().get(index);
            if (answers.getOrDefault(index,-1) == question.correct()) score += question.points();
        }
        Instant now = Instant.now();
        db.sql("UPDATE quiz_attempts SET submitted_at=?,score=? WHERE id=? AND submitted_at IS NULL")
                .params(Timestamp.from(now),score,row.id()).update();
        return new Record(row.id(),row.quiz(),row.deadline(),now,score);
    }

    private Attempt view(Record row, Stored chosen) {
        var prompts = chosen.questions().stream().map(question -> new Prompt(question.prompt(),question.options())).toList();
        return new Attempt(row.id(),row.deadline(),row.submittedAt()!=null,row.score(),total(chosen.questions()),prompts,answers(row.id()));
    }

    private static int total(List<Question> questions) {
        return questions.stream().mapToInt(Question::points).sum();
    }

    private Map<Integer,Integer> answers(long id) {
        var result = new HashMap<Integer,Integer>();
        db.sql("SELECT question_index,option_index FROM quiz_answers WHERE attempt_id=?").param(id)
                .query((row,index) -> Map.entry(row.getInt(1),row.getInt(2))).list()
                .forEach(item -> result.put(item.getKey(),item.getValue()));
        return result;
    }

    private Stored quiz(long course, long id, boolean lock) {
        return db.sql("SELECT * FROM quizzes WHERE id=? AND course_id=? AND deleted_at IS NULL" + (lock ? " FOR UPDATE" : ""))
                .params(id,course).query((row,index) -> new Stored(summary(row,index), List.of(
                        json.readValue(row.getString("questions"), Question[].class))))
                .optional().orElseThrow(QuizService::missing);
    }

    private static Summary summary(ResultSet row, int index) throws SQLException {
        return new Summary(row.getLong("id"),row.getString("title"),row.getInt("duration_minutes"),row.getInt("max_attempts"),
                row.getTimestamp("opens_at").toInstant(),row.getTimestamp("closes_at").toInstant(),
                row.getTimestamp("published_at")!=null,row.getLong("version"));
    }

    private static Record row(ResultSet row, int index) throws SQLException {
        var finished = row.getTimestamp("submitted_at");
        return new Record(row.getLong("id"),row.getLong("quiz_id"),row.getTimestamp("deadline").toInstant(),
                finished == null ? null : finished.toInstant(),row.getObject("score",Integer.class));
    }

    private static void validate(Draft input) {
        if (!input.closesAt().isAfter(input.opensAt()) || input.questions().stream()
                .anyMatch(question -> question.correct() >= question.options().size())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Check the deadline and correct answer for each question.");
        }
    }

    static ResponseStatusException missing() { return new ResponseStatusException(HttpStatus.NOT_FOUND); }
    static ResponseStatusException conflict(String detail) { return new ResponseStatusException(HttpStatus.CONFLICT,detail); }
}
