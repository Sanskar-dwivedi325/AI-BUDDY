package com.aibuddy.lms.assessment;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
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
    record Points(long studentId,String studentName,int assignmentMarks,int assignmentMax,int quizMarks,int quizMax) {}
    record Certificate(String id,String courseTitle,Instant issuedAt,boolean revoked) {}
    record Candidate(long id,String name) {}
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
        return db.sql("""
                SELECT u.id,u.full_name,
                    COALESCE((SELECT SUM(s.marks) FROM assignments a JOIN assignment_submissions s
                      ON s.id=(SELECT latest.id FROM assignment_submissions latest
                        WHERE latest.assignment_id=a.id AND latest.student_id=u.id AND latest.released_at IS NOT NULL
                        ORDER BY latest.number DESC LIMIT 1)
                      WHERE a.course_id=e.course_id AND a.published_at IS NOT NULL),0) AS assignment_marks,
                    COALESCE((SELECT SUM(a.max_marks) FROM assignments a
                      WHERE a.course_id=e.course_id AND a.published_at IS NOT NULL),0) AS assignment_max,
                    COALESCE((SELECT SUM((SELECT MAX(qa.score) FROM quiz_attempts qa
                      WHERE qa.quiz_id=q.id AND qa.student_id=u.id AND qa.submitted_at IS NOT NULL))
                      FROM quizzes q WHERE q.course_id=e.course_id AND q.published_at IS NOT NULL),0) AS quiz_marks,
                    COALESCE((SELECT SUM(JSON_LENGTH(q.questions)) FROM quizzes q
                      WHERE q.course_id=e.course_id AND q.published_at IS NOT NULL),0) AS quiz_max
                FROM enrollments e JOIN users u ON u.id=e.student_id AND u.status='ACTIVE'
                WHERE e.course_id=? AND e.revoked_at IS NULL AND u.id>? ORDER BY u.id LIMIT 100
                """).params(course,after).query((row,index)-> new Points(row.getLong(1),row.getString(2),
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
        String key = "certificates/" + UUID.randomUUID() + ".pdf";
        byte[] document = pdf(name,title,id);
        storage.store(key,"application/pdf",document);
        db.sql("""
                INSERT INTO certificates(public_id,course_id,student_id,issued_by,course_title,storage_key)
                VALUES (?,?,?,?,?,?)
                """).params(id,course,student,admin,title,key).update();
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

    String download(String id,long student) {
        String key=db.sql("SELECT storage_key FROM certificates WHERE public_id=? AND student_id=? AND revoked_at IS NULL")
                .params(id,student).query(String.class).optional().orElseThrow(QuizService::missing);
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
                    AND COALESCE((SELECT s.released_at IS NOT NULL FROM assignment_submissions s
                        WHERE s.assignment_id=a.id AND s.student_id=:student ORDER BY s.number DESC LIMIT 1),FALSE)=FALSE)
                  AND NOT EXISTS(SELECT 1 FROM quizzes q WHERE q.course_id=:course AND q.published_at IS NOT NULL
                    AND NOT EXISTS(SELECT 1 FROM quiz_attempts a WHERE a.quiz_id=q.id AND a.student_id=:student
                        AND a.submitted_at IS NOT NULL AND a.score*100>=:pass*JSON_LENGTH(q.questions)))
                """).param("course",course).param("student",student).param("pass",pass).query(Boolean.class).single();
    }

    private String lock(long course) {
        return db.sql("SELECT title FROM courses WHERE id=? AND status='PUBLISHED' FOR UPDATE").param(course)
                .query(String.class).optional().orElseThrow(QuizService::missing);
    }

    private byte[] pdf(String student,String course,String verification) {
        try (var document=new PDDocument(); var output=new ByteArrayOutputStream()) {
            var page=new PDPage();
            document.addPage(page);
            PDFont type;
            if (font.isBlank()) type=new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            else try (var file=Files.newInputStream(Path.of(font))) { type=PDType0Font.load(document,file); }
            try (var stream=new PDPageContentStream(document,page)) {
                line(stream,type,24,710,"AI Buddy");
                line(stream,type,18,665,"Certificate of completion");
                line(stream,type,13,620,"Student: "+student);
                line(stream,type,13,595,"Course: "+course);
                line(stream,type,11,550,"Verification ID: "+verification);
            }
            document.save(output);
            return output.toByteArray();
        } catch (IOException | IllegalArgumentException invalid) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "The certificate could not be rendered. Check the configured certificate font.");
        }
    }

    private static void line(PDPageContentStream stream,PDFont font,float size,float y,String text) throws IOException {
        text=text.replaceAll("[\\p{Cntrl}]"," ");
        float width=font.getStringWidth(text)/1000*size;
        stream.beginText();
        stream.setFont(font,width>500 ? size*500/width : size);
        stream.newLineAtOffset(54,y);
        stream.showText(text);
        stream.endText();
    }

    static String csvValue(String field) {
        String trimmed=field.stripLeading();
        if ((!trimmed.isEmpty() && "=+-@".indexOf(trimmed.charAt(0))>=0)
                || field.startsWith("\t") || field.startsWith("\r") || field.startsWith("\n")) field="'"+field;
        return "\"" + field.replace("\"", "\"\"") + "\"";
    }
}
