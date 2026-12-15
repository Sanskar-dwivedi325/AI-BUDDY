package com.aibuddy.lms.assessment;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.aibuddy.lms.course.CourseAccess;
import com.aibuddy.lms.community.CourseNotifications;
import com.aibuddy.lms.media.PrivateStorage;

@Service
class AcademicRecords {
    private static final String PREVIOUS_CERTIFICATES = "certificates/v2/";
    private static final String STYLED_CERTIFICATES = "certificates/v3/qr/";
    record Points(long studentId, String studentName, int assignmentMarks, int assignmentMax, int quizMarks, int quizMax,
                  Double assignmentAveragePercent, Double quizAveragePercent,
                  Double liveAttendancePercent, Double videoCompletionPercent) {}
    record Certificate(String id,String courseTitle,Instant issuedAt,boolean revoked, String replacesId) {}
    record Result(long completed, long total, Integer required) {
        public boolean isApplicable() { return required != null && total > 0; }
        public boolean isMet() { return !isApplicable() || completed * 100 >= required * total; }
    }
    record Eligibility(String status, String policy, Result assignments, Result quizzes, Result videos, Result liveAttendance,
                       Long issuedBy, String issuerName, Instant issuedAt, String issuanceMode, boolean revoked,
                       String certificateId, boolean meetsCriteria) {}
    record Candidate(long id,String name,Eligibility eligibility) {}
    record Activity(long id,String title,String status) {}
    record StudentLearning(String studentName,Eligibility eligibility,List<Activity> attendance,List<Activity> videos) {}
    private record Issuance(String id,long actor,String name,Instant at,String mode,boolean revoked) {}
    private record Policy(boolean configured, Integer assignments, Integer quizzes, Integer videos,
                          Integer liveAttendance, Integer legacyPass) {}
    private record DownloadCertificate(String key,String studentName,String courseTitle,Instant issuedAt) {}
    private final JdbcClient db;
    private final CourseAccess access;
    private final PrivateStorage storage;
    private final CourseNotifications notifications;
    private final String font;
    private final String webOrigin;

    AcademicRecords(JdbcClient db, CourseAccess access, PrivateStorage storage, CourseNotifications notifications,
                    @Value("${ai-buddy.certificates.font:}") String font,
                    @Value("${ai-buddy.identity.web-origin}") String webOrigin) {
        this.db=db;
        this.access=access;
        this.storage=storage;
        this.notifications=notifications;
        this.font=font;
        this.webOrigin=webOrigin;
    }

    List<Points> gradebook(long course,long teacher,long after) {
        access.teacher(course,teacher);
        return gradebook(course,after);
    }

    List<Points> gradebook(long course,long after) {
        return db.sql("""
                WITH roster AS (
                    SELECT u.id,u.full_name
                    FROM enrollments e JOIN users u ON u.id=e.student_id AND u.status='ACTIVE'
                    WHERE e.course_id=:course AND e.revoked_at IS NULL AND u.id>:after
                    ORDER BY u.id LIMIT 100
                ), assessment_marks AS (
                    SELECT r.id AS student_id,a.assessment_kind,a.max_marks,s.marks
                    FROM roster r JOIN assignments a ON a.course_id=:course
                        AND a.published_at IS NOT NULL AND a.deleted_at IS NULL
                    LEFT JOIN assignment_submissions s ON s.id=(SELECT latest.id FROM assignment_submissions latest
                        WHERE latest.assignment_id=a.id AND latest.student_id=r.id AND latest.released_at IS NOT NULL
                        ORDER BY latest.number DESC LIMIT 1)
                    UNION ALL
                    SELECT r.id,'QUIZ',COALESCE(q.max_points,JSON_LENGTH(q.questions)),
                        (SELECT MAX(qa.score) FROM quiz_attempts qa
                         WHERE qa.quiz_id=q.id AND qa.student_id=r.id AND qa.submitted_at IS NOT NULL)
                    FROM roster r JOIN quizzes q ON q.course_id=:course
                        AND q.published_at IS NOT NULL AND q.deleted_at IS NULL
                ), grades AS (
                    SELECT student_id,assessment_kind,SUM(max_marks) AS max_marks,SUM(marks) AS marks,
                        AVG(100.0 * marks / NULLIF(max_marks,0)) AS average_percent
                    FROM assessment_marks GROUP BY student_id,assessment_kind
                ), attendance AS (
                    SELECT r.id,AVG(CASE WHEN a.status='PRESENT' THEN 100.0 ELSE 0.0 END) AS percent
                    FROM roster r JOIN attendance_records a ON a.student_id=r.id AND a.status IN ('PRESENT','ABSENT')
                    JOIN live_lectures l ON l.id=a.lecture_id AND l.course_id=:course AND l.status<>'CANCELLED'
                    GROUP BY r.id
                ), videos AS (
                    SELECT r.id,AVG(CASE WHEN p.completed_at IS NOT NULL THEN 100.0 ELSE 0.0 END) AS percent
                    FROM roster r JOIN lessons l ON l.course_id=:course AND l.published_at IS NOT NULL
                        AND l.deleted_at IS NULL
                    LEFT JOIN lesson_progress p ON p.lesson_id=l.id AND p.student_id=r.id
                    GROUP BY r.id
                )
                SELECT r.id,r.full_name,COALESCE(a.marks,0),COALESCE(a.max_marks,0),
                    COALESCE(q.marks,0),COALESCE(q.max_marks,0),
                    a.average_percent,q.average_percent,attendance.percent,videos.percent
                FROM roster r
                LEFT JOIN grades a ON a.student_id=r.id AND a.assessment_kind='ASSIGNMENT'
                LEFT JOIN grades q ON q.student_id=r.id AND q.assessment_kind='QUIZ'
                LEFT JOIN attendance ON attendance.id=r.id
                LEFT JOIN videos ON videos.id=r.id
                ORDER BY r.id
                """).param("course",course).param("after",after).query((row,index)->new Points(
                row.getLong(1),row.getString(2),row.getInt(3),row.getInt(4),row.getInt(5),row.getInt(6),
                row.getObject(7,Double.class),row.getObject(8,Double.class),row.getObject(9,Double.class),
                row.getObject(10,Double.class))).list();
    }

    @Transactional(readOnly=true)
    public List<Candidate> candidates(long course,long after,Long teacher) {
        if (teacher != null) access.teacher(course,teacher);
        Policy policy = criteria(course);
        return db.sql("""
                SELECT u.id,u.full_name FROM enrollments e JOIN users u ON u.id=e.student_id AND u.status='ACTIVE'
                WHERE e.course_id=? AND e.revoked_at IS NULL AND u.id>? ORDER BY u.id LIMIT 100
                """).params(course,after).query((row,index)->new Candidate(row.getLong(1),row.getString(2),null))
                .list().stream().map(row->new Candidate(row.id(),row.name(),eligibility(course,row.id(),policy))).toList();
    }

    @Transactional(readOnly=true)
    public Eligibility status(long course,long student) {
        return eligibility(course,student,criteria(course));
    }

    @Transactional(readOnly=true)
    public StudentLearning learning(long course,long student,Long teacher) {
        if (teacher != null) access.teacher(course,teacher);
        String name=db.sql("""
                SELECT u.full_name FROM enrollments e JOIN users u ON u.id=e.student_id
                WHERE e.course_id=:course AND e.student_id=:student AND u.deleted_at IS NULL
                    AND (NOT :teaching OR (e.revoked_at IS NULL AND u.status='ACTIVE'))
                """).param("course",course).param("student",student).param("teaching",teacher!=null)
                .query(String.class).optional().orElseThrow(QuizService::missing);
        var attendance = db.sql("""
                SELECT l.id,l.title,IF(l.status='CANCELLED','CANCELLED',COALESCE(a.status,IF(l.begins_at>UTC_TIMESTAMP(6),'UPCOMING','UNMARKED')))
                FROM live_lectures l LEFT JOIN attendance_records a ON a.lecture_id=l.id AND a.student_id=?
                WHERE l.course_id=? AND (l.status<>'CANCELLED' OR a.student_id IS NOT NULL) ORDER BY l.begins_at DESC,l.id DESC
                """).params(student,course).query((row,index)->new Activity(row.getLong(1),row.getString(2),row.getString(3))).list();
        var videos = db.sql("""
                SELECT l.id,l.title,IF(p.completed_at IS NOT NULL,'COMPLETED','NOT_COMPLETED')
                FROM lessons l LEFT JOIN lesson_progress p ON p.lesson_id=l.id AND p.student_id=?
                WHERE l.course_id=? AND l.published_at IS NOT NULL AND l.deleted_at IS NULL ORDER BY l.id
                """).params(student,course).query((row,index)->new Activity(row.getLong(1),row.getString(2),row.getString(3))).list();
        return new StudentLearning(name,eligibility(course,student,criteria(course)),attendance,videos);
    }

    private Policy criteria(long course) {
        return db.sql("""
                SELECT c.criteria_configured,c.assignment_completion,c.quiz_completion,c.video_completion,
                    c.live_attendance,p.quiz_pass_percent
                FROM courses c LEFT JOIN certificate_policies p ON p.course_id=c.id WHERE c.id=?
                """).param(course).query((row,index)->new Policy(row.getBoolean(1),row.getObject(2,Integer.class),
                        row.getObject(3,Integer.class),row.getObject(4,Integer.class),row.getObject(5,Integer.class),
                        row.getObject(6,Integer.class))).optional().orElseThrow(QuizService::missing);
    }

    private Eligibility eligibility(long course,long student,Policy policy) {
        var totals = db.sql("""
                SELECT kind,COUNT(*) AS total,SUM(done) AS completed FROM (
                    SELECT a.assessment_kind AS kind, EXISTS(SELECT 1 FROM assignment_submissions s
                        WHERE s.assignment_id=a.id AND s.student_id=:student AND s.submitted_at IS NOT NULL) AS done
                    FROM assignments a WHERE a.course_id=:course AND a.published_at IS NOT NULL AND a.deleted_at IS NULL
                    UNION ALL
                    SELECT 'QUIZ', EXISTS(SELECT 1 FROM quiz_attempts t
                        WHERE t.quiz_id=q.id AND t.student_id=:student AND t.submitted_at IS NOT NULL)
                    FROM quizzes q WHERE q.course_id=:course AND q.published_at IS NOT NULL AND q.deleted_at IS NULL
                    UNION ALL
                    SELECT 'VIDEO', p.completed_at IS NOT NULL FROM lessons l
                    LEFT JOIN lesson_progress p ON p.lesson_id=l.id AND p.student_id=:student
                    WHERE l.course_id=:course AND l.published_at IS NOT NULL AND l.deleted_at IS NULL
                    UNION ALL
                    SELECT 'LIVE', COALESCE(a.status='PRESENT',FALSE) FROM live_lectures l
                    LEFT JOIN attendance_records a ON a.lecture_id=l.id AND a.student_id=:student
                    WHERE l.course_id=:course AND l.status<>'CANCELLED'
                ) AS items GROUP BY kind
                """).param("student",student).param("course",course).query().listOfRows();
        Result assignments = result(totals,"ASSIGNMENT",policy.assignments());
        Result quizzes = result(totals,"QUIZ",policy.quizzes());
        Result videos = result(totals,"VIDEO",policy.videos());
        Result live = result(totals,"LIVE",policy.liveAttendance());
        Issuance issued = db.sql("""
                SELECT c.public_id,c.issued_by,u.full_name,c.issued_at,c.issuance_mode,c.revoked_at
                FROM certificates c JOIN users u ON u.id=c.issued_by WHERE c.course_id=? AND c.student_id=?
                """).params(course,student).query((row,index)->new Issuance(row.getString(1),row.getLong(2),row.getString(3),
                        row.getTimestamp(4).toInstant(),row.getString(5),row.getTimestamp(6)!=null)).optional().orElse(null);
        boolean eligible = policy.configured()
                ? assignments.isMet() && quizzes.isMet() && videos.isMet() && live.isMet()
                : policy.legacyPass()!=null && legacyEligible(course,student,policy.legacyPass());
        return new Eligibility(issued != null ? (issued.revoked() ? "REVOKED" : "ISSUED")
                : eligible ? "ELIGIBLE" : "NOT_ELIGIBLE",
                policy.configured() ? "PERCENTAGE" : policy.legacyPass()!=null ? "LEGACY" : "UNCONFIGURED",
                assignments,quizzes,videos,live,
                issued == null ? null : issued.actor(),issued == null ? null : issued.name(),
                issued == null ? null : issued.at(),issued == null ? null : issued.mode(),issued != null && issued.revoked(),
                issued == null ? null : issued.id(),eligible);
    }

    private static Result result(List<Map<String,Object>> totals,String kind,Integer threshold) {
        for (var row:totals) {
            if (kind.equals(row.get("kind"))) {
                return new Result(((Number)row.get("completed")).longValue(),
                        ((Number)row.get("total")).longValue(),threshold);
            }
        }
        return new Result(0,0,threshold);
    }

    @Transactional
    public void policy(long course,long admin,int minimum) {
        lock(course);
        if (criteria(course).configured()) {
            throw QuizService.conflict("Edit the percentage criteria from the course settings.");
        }
        db.sql("""
                INSERT INTO certificate_policies(course_id,quiz_pass_percent,updated_by) VALUES (?,?,?) AS incoming
                ON DUPLICATE KEY UPDATE quiz_pass_percent=incoming.quiz_pass_percent,updated_by=incoming.updated_by,
                    updated_at=CURRENT_TIMESTAMP(6)
                """).params(course,minimum,admin).update();
    }

    @Transactional
    public Certificate issue(long course,long student,long actor,boolean teacher,boolean override,
                             UUID reissueOf,byte[] signature) {
        String title=lock(course);
        if (teacher) {
            if (override) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Only administrators can override eligibility.");
            access.teacher(course,actor);
        }
        access.student(course,student);
        var current = eligibility(course,student,criteria(course));
        String priorId = reissueOf == null ? null : reissueOf.toString();
        if (priorId == null && current.certificateId()!=null) {
            throw QuizService.conflict("A certificate already exists. Use Reissue for a revoked certificate.");
        }
        if (priorId != null && (!current.revoked() || !priorId.equals(current.certificateId()))) {
            throw QuizService.conflict("Only the current revoked certificate can be reissued.");
        }
        if (!override && !current.meetsCriteria()) {
            throw QuizService.conflict("The student does not meet the course completion requirements.");
        }
        if (override && current.meetsCriteria()) {
            throw QuizService.conflict("This student is eligible. Issue a regular certificate instead.");
        }
        String name = db.sql("SELECT full_name FROM users WHERE id=?").param(student).query(String.class).single();
        String id = UUID.randomUUID().toString();
        String key = STYLED_CERTIFICATES + UUID.randomUUID() + ".pdf";
        Instant issuedAt = Instant.now();
        storage.store(key,"application/pdf",CertificateArtwork.render(name,title,verificationUrl(id),issuedAt,font,signature));
        if (priorId != null) {
            db.sql("""
                    INSERT INTO revoked_certificate_history(public_id,course_id,student_id,issued_by,course_title,storage_key,
                        issued_at,issuance_mode,revoked_at,revoked_by,replaces_id)
                    SELECT public_id,course_id,student_id,issued_by,course_title,storage_key,
                        issued_at,issuance_mode,revoked_at,revoked_by,replaces_id
                    FROM certificates WHERE public_id=? AND revoked_at IS NOT NULL
                    """).param(priorId).update();
            db.sql("DELETE FROM certificates WHERE public_id=?").param(priorId).update();
        }
        db.sql("""
                INSERT INTO certificates(public_id,course_id,student_id,issued_by,course_title,storage_key,issued_at,
                                         issuance_mode,replaces_id)
                VALUES (:id,:course,:student,:actor,:title,:key,:time,:mode,:prior)
                """).param("id",id).param("course",course).param("student",student).param("actor",actor)
                .param("title",title).param("key",key).param("time",Timestamp.from(issuedAt))
                .param("mode",override ? "ADMIN_OVERRIDE" : "ELIGIBILITY")
                .param("prior",priorId,java.sql.Types.CHAR).update();
        notifications.certificate(student,course,id,title,false);
        return new Certificate(id,title,issuedAt,false,priorId);
    }

    @Transactional
    public void revoke(long course,String id,long admin) {
        db.sql("SELECT id FROM courses WHERE id=? FOR UPDATE").param(course)
                .query(Long.class).optional().orElseThrow(QuizService::missing);
        if (db.sql("""
                UPDATE certificates SET revoked_at=CURRENT_TIMESTAMP(6),revoked_by=?
                WHERE public_id=? AND course_id=? AND revoked_at IS NULL
                """).params(admin,id,course).update()==0) throw QuizService.missing();
        db.sql("SELECT student_id,course_title FROM certificates WHERE public_id=? AND course_id=?")
                .params(id,course).query((row,index) -> Map.entry(row.getLong(1),row.getString(2))).optional()
                .ifPresent(row -> notifications.certificate(row.getKey(),course,id,row.getValue(),true));
    }

    Certificate verify(String id) {
        return db.sql("SELECT public_id,course_title,issued_at FROM certificates WHERE public_id=? AND revoked_at IS NULL")
                .param(id).query((row,index)->new Certificate(row.getString(1),row.getString(2),
                        row.getTimestamp(3).toInstant(),false,null))
                .optional().orElseThrow(QuizService::missing);
    }

    List<Certificate> list(long course,long student,boolean admin) {
        return db.sql("""
                SELECT public_id,course_title,issued_at,revoked_at,replaces_id FROM certificates
                WHERE course_id=:course AND (:admin OR student_id=:student)
                UNION ALL
                SELECT public_id,course_title,issued_at,revoked_at,replaces_id FROM revoked_certificate_history
                WHERE course_id=:course AND (:admin OR student_id=:student)
                ORDER BY issued_at DESC,public_id LIMIT 100
                """).param("course",course).param("admin",admin).param("student",student)
                .query((row,index)->new Certificate(row.getString(1),row.getString(2),
                        row.getTimestamp(3).toInstant(),row.getTimestamp(4)!=null,row.getString(5))).list();
    }

    @Transactional
    public String download(String id,long student) {
        return grant(id,student,false);
    }

    @Transactional
    public String staffDownload(long course,String id,long actor) {
        access.staff(course,actor,false);
        return grant(id,course,true);
    }

    private String grant(String id,long owner,boolean byCourse) {
        var certificate=db.sql("""
                SELECT c.storage_key,u.full_name,c.course_title,c.issued_at
                FROM certificates c JOIN users u ON u.id=c.student_id
                WHERE c.public_id=? AND c.revoked_at IS NULL AND
                      ((? AND c.course_id=?) OR (NOT ? AND c.student_id=?))
                FOR UPDATE
                """).params(id,byCourse,owner,byCourse,owner).query((row,index)->new DownloadCertificate(row.getString(1),
                row.getString(2),row.getString(3),row.getTimestamp(4).toInstant()))
                .optional().orElseThrow(QuizService::missing);
        String key=certificate.key();
        try {
            if (!key.startsWith(STYLED_CERTIFICATES)) {
                byte[] updated = key.startsWith(PREVIOUS_CERTIFICATES)
                        ? CertificateArtwork.upgrade(storage.readSmallPdf(key), verificationUrl(id))
                        : CertificateArtwork.render(certificate.studentName(),certificate.courseTitle(),
                                verificationUrl(id),certificate.issuedAt(),font,null);
                key = storeView(id, updated);
            } else {
                storage.inspect(key);
            }
        } catch (ResponseStatusException unavailable) {
            throw new ResponseStatusException(unavailable.getStatusCode() == HttpStatus.CONFLICT
                    ? HttpStatus.NOT_FOUND : unavailable.getStatusCode(),
                    "The issued certificate file is unavailable. Contact your administrator.");
        }
        return storage.submissionUrl(key,"certificate.pdf");
    }

    private String verificationUrl(String id) {
        return webOrigin.replaceFirst("/+$","") + "/certificates/verify?id=" + id;
    }

    private String storeView(String id,byte[] pdf) {
        String key=STYLED_CERTIFICATES+id+".pdf";
        storage.store(key,"application/pdf",pdf);
        db.sql("UPDATE certificates SET storage_key=? WHERE public_id=?").params(key,id).update();
        return key;
    }

    private boolean legacyEligible(long course,long student,int pass) {
        return db.sql("""
                SELECT EXISTS(SELECT 1 FROM lessons l WHERE l.course_id=:course AND l.kind='LESSON'
                    AND l.deleted_at IS NULL AND l.published_at IS NOT NULL)
                  AND NOT EXISTS(SELECT 1 FROM lessons l WHERE l.course_id=:course AND l.kind='LESSON'
                    AND l.deleted_at IS NULL AND l.published_at IS NOT NULL
                    AND NOT EXISTS(SELECT 1 FROM lesson_progress p WHERE p.lesson_id=l.id AND p.student_id=:student AND p.completed_at IS NOT NULL))
                  AND NOT EXISTS(SELECT 1 FROM assignments a WHERE a.course_id=:course AND a.published_at IS NOT NULL AND a.deleted_at IS NULL
                    AND COALESCE((SELECT s.released_at IS NOT NULL AND (a.assessment_kind='ASSIGNMENT' OR s.marks*100>=:pass*a.max_marks)
                        FROM assignment_submissions s
                        WHERE s.assignment_id=a.id AND s.student_id=:student ORDER BY s.number DESC LIMIT 1),FALSE)=FALSE)
                  AND NOT EXISTS(SELECT 1 FROM quizzes q WHERE q.course_id=:course AND q.published_at IS NOT NULL AND q.deleted_at IS NULL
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
