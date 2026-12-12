package com.aibuddy.lms.assessment;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.aibuddy.lms.course.CourseAccess;
import com.aibuddy.lms.media.PrivateStorage;

@Service
class AcademicRecords {
    private static final String STYLED_CERTIFICATES = "certificates/v2/";
    record Points(long studentId,String studentName,int assignmentMarks,int assignmentMax,int quizMarks,int quizMax) {}
    record Certificate(String id,String courseTitle,Instant issuedAt,boolean revoked) {}
    record Candidate(long id,String name) {}
    private record DownloadCertificate(String key,String studentName,String courseTitle,Instant issuedAt) {}
    private final JdbcClient db;
    private final CourseAccess access;
    private final PrivateStorage storage;
    private final String font;

    AcademicRecords(JdbcClient db, CourseAccess access, PrivateStorage storage,
                    @Value("${ai-buddy.certificates.font:}") String font) {
        this.db=db;
        this.access=access;
        this.storage=storage;
        this.font=font;
    }

    List<Points> gradebook(long course,long teacher,long after) {
        access.teacher(course,teacher);
        return gradebook(course,after);
    }

    List<Points> gradebook(long course,long after) {
        return db.sql("""
                WITH manual_marks AS (
                    SELECT e.student_id,a.assessment_kind,SUM(a.max_marks) AS max_marks,SUM(s.marks) AS marks
                    FROM enrollments e JOIN assignments a ON a.course_id=e.course_id AND a.published_at IS NOT NULL
                    LEFT JOIN assignment_submissions s ON s.id=(SELECT latest.id FROM assignment_submissions latest
                        WHERE latest.assignment_id=a.id AND latest.student_id=e.student_id AND latest.released_at IS NOT NULL
                        ORDER BY latest.number DESC LIMIT 1)
                    WHERE e.course_id=:course AND e.revoked_at IS NULL AND e.student_id>:after
                    GROUP BY e.student_id,a.assessment_kind
                )
                SELECT u.id,u.full_name,
                    COALESCE(a.marks,0) AS assignment_marks,COALESCE(a.max_marks,0) AS assignment_max,
                    COALESCE(m.marks,0)+COALESCE((SELECT SUM((SELECT MAX(qa.score) FROM quiz_attempts qa
                      WHERE qa.quiz_id=q.id AND qa.student_id=u.id AND qa.submitted_at IS NOT NULL))
                      FROM quizzes q WHERE q.course_id=e.course_id AND q.published_at IS NOT NULL),0) AS quiz_marks,
                    COALESCE(m.max_marks,0)+COALESCE((SELECT SUM(COALESCE(q.max_points,JSON_LENGTH(q.questions))) FROM quizzes q
                      WHERE q.course_id=e.course_id AND q.published_at IS NOT NULL),0) AS quiz_max
                FROM enrollments e JOIN users u ON u.id=e.student_id AND u.status='ACTIVE'
                LEFT JOIN manual_marks a ON a.student_id=u.id AND a.assessment_kind='ASSIGNMENT'
                LEFT JOIN manual_marks m ON m.student_id=u.id AND m.assessment_kind='QUIZ'
                WHERE e.course_id=:course AND e.revoked_at IS NULL AND u.id>:after ORDER BY u.id LIMIT 100
                """).param("course",course).param("after",after).query((row,index)-> new Points(row.getLong(1),row.getString(2),
                row.getInt(3),row.getInt(4),row.getInt(5),row.getInt(6))).list();
    }

    List<Candidate> candidates(long course,long after) {
        return db.sql("""
                SELECT u.id,u.full_name FROM enrollments e JOIN users u ON u.id=e.student_id AND u.status='ACTIVE'
                WHERE e.course_id=? AND e.revoked_at IS NULL AND u.id>? ORDER BY u.id LIMIT 100
                """).params(course,after).query((row,index)->new Candidate(row.getLong(1),row.getString(2))).list();
    }

    @Transactional
    public void policy(long course,long admin,int minimum) {
        lock(course);
        db.sql("""
                INSERT INTO certificate_policies(course_id,quiz_pass_percent,updated_by) VALUES (?,?,?) AS incoming
                ON DUPLICATE KEY UPDATE quiz_pass_percent=incoming.quiz_pass_percent,updated_by=incoming.updated_by,
                    updated_at=CURRENT_TIMESTAMP(6)
                """).params(course,minimum,admin).update();
    }

    @Transactional
    public Certificate issue(long course,long student,long admin) {
        String title=lock(course);
        access.student(course,student);
        int pass = db.sql("SELECT quiz_pass_percent FROM certificate_policies WHERE course_id=?")
                .param(course).query(Integer.class).optional().orElseThrow(()->
                        QuizService.conflict("Set the institution's completion policy first."));
        if (!eligible(course,student,pass)) {
            throw QuizService.conflict("The student does not meet all published completion requirements.");
        }
        if (db.sql("SELECT EXISTS(SELECT 1 FROM certificates WHERE course_id=? AND student_id=?)")
                .params(course,student).query(Boolean.class).single()) throw QuizService.conflict("A certificate already exists.");
        String name = db.sql("SELECT full_name FROM users WHERE id=?").param(student).query(String.class).single();
        String id = UUID.randomUUID().toString();
        String key = STYLED_CERTIFICATES + UUID.randomUUID() + ".pdf";
        Instant issuedAt = Instant.now();
        storage.store(key,"application/pdf",CertificateArtwork.render(name,title,id,issuedAt,font));
        db.sql("""
                INSERT INTO certificates(public_id,course_id,student_id,issued_by,course_title,storage_key,issued_at)
                VALUES (?,?,?,?,?,?,?)
                """).params(id,course,student,admin,title,key,Timestamp.from(issuedAt)).update();
        return verify(id);
    }

    @Transactional
    public void revoke(long course,String id,long admin) {
        if (db.sql("""
                UPDATE certificates SET revoked_at=CURRENT_TIMESTAMP(6),revoked_by=?
                WHERE public_id=? AND course_id=? AND revoked_at IS NULL
                """).params(admin,id,course).update()==0) throw QuizService.missing();
    }

    Certificate verify(String id) {
        return db.sql("SELECT public_id,course_title,issued_at,revoked_at FROM certificates WHERE public_id=?")
                .param(id).query((row,index)-> new Certificate(row.getString(1),row.getString(2),
                        row.getTimestamp(3).toInstant(),row.getTimestamp(4)!=null))
                .optional().orElseThrow(QuizService::missing);
    }

    List<Certificate> list(long course,long student,boolean admin) {
        return db.sql("""
                SELECT public_id,course_title,issued_at,revoked_at FROM certificates
                WHERE course_id=? AND (? OR student_id=?) ORDER BY issued_at DESC LIMIT 100
                """).params(course,admin,student).query((row,index)-> new Certificate(row.getString(1),
                row.getString(2),row.getTimestamp(3).toInstant(),row.getTimestamp(4)!=null)).list();
    }

    @Transactional
    public String download(String id,long student) {
        var certificate=db.sql("""
                SELECT c.storage_key,u.full_name,c.course_title,c.issued_at
                FROM certificates c JOIN users u ON u.id=c.student_id
                WHERE c.public_id=? AND c.student_id=? AND c.revoked_at IS NULL
                FOR UPDATE
                """).params(id,student).query((row,index)->new DownloadCertificate(row.getString(1),
                row.getString(2),row.getString(3),row.getTimestamp(4).toInstant()))
                .optional().orElseThrow(QuizService::missing);
        String key=certificate.key();
        if (!key.startsWith(STYLED_CERTIFICATES)) {
            key=STYLED_CERTIFICATES+id+".pdf";
            storage.store(key,"application/pdf",CertificateArtwork.render(certificate.studentName(),
                    certificate.courseTitle(),id,certificate.issuedAt(),font));
            db.sql("UPDATE certificates SET storage_key=? WHERE public_id=?").params(key,id).update();
        }
        return storage.submissionUrl(key,"certificate.pdf");
    }

    private boolean eligible(long course,long student,int pass) {
        return db.sql("""
                SELECT EXISTS(SELECT 1 FROM lessons l WHERE l.course_id=:course AND l.kind='LESSON'
                    AND l.deleted_at IS NULL AND l.published_at IS NOT NULL)
                  AND NOT EXISTS(SELECT 1 FROM lessons l WHERE l.course_id=:course AND l.kind='LESSON'
                    AND l.deleted_at IS NULL AND l.published_at IS NOT NULL
                    AND NOT EXISTS(SELECT 1 FROM lesson_progress p WHERE p.lesson_id=l.id AND p.student_id=:student AND p.completed_at IS NOT NULL))
                  AND NOT EXISTS(SELECT 1 FROM assignments a WHERE a.course_id=:course AND a.published_at IS NOT NULL
                    AND COALESCE((SELECT s.released_at IS NOT NULL AND (a.assessment_kind='ASSIGNMENT' OR s.marks*100>=:pass*a.max_marks)
                        FROM assignment_submissions s
                        WHERE s.assignment_id=a.id AND s.student_id=:student ORDER BY s.number DESC LIMIT 1),FALSE)=FALSE)
                  AND NOT EXISTS(SELECT 1 FROM quizzes q WHERE q.course_id=:course AND q.published_at IS NOT NULL
                    AND NOT EXISTS(SELECT 1 FROM quiz_attempts a WHERE a.quiz_id=q.id AND a.student_id=:student
                        AND a.submitted_at IS NOT NULL AND a.score*100>=:pass*COALESCE(q.max_points,JSON_LENGTH(q.questions))))
                """).param("course",course).param("student",student).param("pass",pass).query(Boolean.class).single();
    }

    private String lock(long course) {
        return db.sql("SELECT title FROM courses WHERE id=? AND status='PUBLISHED' FOR UPDATE").param(course)
                .query(String.class).optional().orElseThrow(QuizService::missing);
    }

    static String csvValue(String field) {
        String trimmed=field.stripLeading();
        if ((!trimmed.isEmpty() && "=+-@".indexOf(trimmed.charAt(0))>=0)
                || field.startsWith("\t") || field.startsWith("\r") || field.startsWith("\n")) field="'"+field;
        return "\"" + field.replace("\"", "\"\"") + "\"";
    }
}
