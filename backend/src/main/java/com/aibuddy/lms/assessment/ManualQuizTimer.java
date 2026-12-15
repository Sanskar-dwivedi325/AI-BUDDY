package com.aibuddy.lms.assessment;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Manual quizzes finalize through the existing submission and grading path. */
@Service
class ManualQuizTimer {
    private record Key(long assignment,long student) {}
    private record Window(int number,Instant startedAt,Instant deadline,boolean submitted,boolean timedOut) {}
    record Attempt(Instant startedAt,Instant deadline,Instant serverTime,boolean submitted,
                   boolean timedOut,boolean canStart,String formUrl,String instructions) {}
    private final JdbcClient db;
    private final TransactionTemplate tx;

    ManualQuizTimer(JdbcClient db,TransactionTemplate tx) {
        this.db=db;
        this.tx=tx;
    }

    // The caller holds the assignment row lock before accessing a student's attempts.
    Attempt view(AssignmentService.Assignment quiz,long student,boolean start) {
        var latest=latest(quiz.id(),student);
        Instant now=Instant.now();
        if (latest.isPresent() && !latest.get().submitted() && !latest.get().deadline().isAfter(now)) {
            var expired=latest.get();
            complete(quiz.id(),student,expired.number(),true);
            latest=Optional.of(new Window(expired.number(),expired.startedAt(),expired.deadline(),true,true));
            start=false;
        }
        int used=latest.map(Window::number).orElseGet(() -> lastSubmission(quiz.id(),student));
        boolean eligible=(used==0 || quiz.allowResubmission()) && used<10
                && latest.map(Window::submitted).orElse(true);
        if (start && eligible) {
            var attempt=new Window(used+1,now,now.plus(quiz.durationMinutes(),ChronoUnit.MINUTES),false,false);
            db.sql("""
                    INSERT INTO manual_quiz_attempts(assignment_id,student_id,number,started_at,deadline) VALUES (?,?,?,?,?)
                    """).params(quiz.id(),student,attempt.number(),Timestamp.from(now),Timestamp.from(attempt.deadline())).update();
            latest=Optional.of(attempt);
            eligible=false;
        }
        if (latest.isEmpty()) return new Attempt(null,null,now,used>0,false,eligible,null,null);
        var window=latest.get();
        return new Attempt(window.startedAt(),window.deadline(),now,window.submitted(),window.timedOut(),eligible,
                window.submitted() ? null : quiz.formUrl(),window.submitted() ? null : quiz.instructions());
    }

    int activeNumber(long id,long student) {
        return latest(id,student).filter(window -> !window.submitted() && window.deadline().isAfter(Instant.now()))
                .orElseThrow(() -> QuizService.conflict("Start the quiz before submitting. The time limit may have expired."))
                .number();
    }

    void complete(long quiz,long student,int number,boolean timedOut) {
        db.sql("""
                UPDATE manual_quiz_attempts SET submitted_at=CURRENT_TIMESTAMP(6),timed_out=?
                WHERE assignment_id=? AND student_id=? AND number=? AND submitted_at IS NULL
                """).params(timedOut,quiz,student,number).update();
        if (timedOut) db.sql("""
                INSERT INTO assignment_submissions(assignment_id,student_id,number,timed_out) VALUES (?,?,?,TRUE)
                """).params(quiz,student,number).update();
    }

    @Scheduled(fixedDelay=5000)
    void finishExpired() {
        var due=db.sql("""
                SELECT a.assignment_id,a.student_id FROM manual_quiz_attempts a JOIN assignments w ON w.id=a.assignment_id
                WHERE a.submitted_at IS NULL AND a.deadline<=CURRENT_TIMESTAMP(6) AND w.deleted_at IS NULL
                ORDER BY a.deadline LIMIT 40
                """).query((row,index)->new Key(row.getLong(1),row.getLong(2))).list();
        for (var item:due) tx.executeWithoutResult(status -> {
            if (db.sql("SELECT id FROM assignments WHERE id=? AND deleted_at IS NULL FOR UPDATE")
                    .param(item.assignment()).query(Long.class).optional().isEmpty()) return;
            latest(item.assignment(),item.student()).filter(window -> !window.submitted() && !window.deadline().isAfter(Instant.now()))
                    .ifPresent(window -> complete(item.assignment(),item.student(),window.number(),true));
        });
    }

    private Optional<Window> latest(long quiz,long student) {
        return db.sql("""
                SELECT number,started_at,deadline,submitted_at,timed_out FROM manual_quiz_attempts
                WHERE assignment_id=? AND student_id=? ORDER BY number DESC LIMIT 1 FOR UPDATE
                """).params(quiz,student).query((row,index)->new Window(row.getInt(1),row.getTimestamp(2).toInstant(),
                row.getTimestamp(3).toInstant(),row.getTimestamp(4)!=null,row.getBoolean(5))).optional();
    }

    private int lastSubmission(long quiz,long student) {
        return db.sql("SELECT COALESCE(MAX(number),0) FROM assignment_submissions WHERE assignment_id=? AND student_id=?")
                .params(quiz,student).query(Integer.class).single();
    }
}
