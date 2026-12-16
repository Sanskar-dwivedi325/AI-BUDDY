package com.aibuddy.lms;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.mysql.MySQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

class ManagementUpgradeIT {
    @Test
    void upgradesAnExistingCourseWithoutRewritingItsHistory() {
        try (var mysql = new MySQLContainer("mysql:8.4.9")) {
            mysql.start();
            var source = new DriverManagerDataSource(mysql.getJdbcUrl(),mysql.getUsername(),mysql.getPassword());
            Flyway.configure().dataSource(source).target("20").load().migrate();
            var db = JdbcClient.create(source);
            db.sql("""
                    INSERT INTO users(id,email,full_name,role,status) VALUES
                        (1,'admin@example.invalid','Admin','ADMIN','ACTIVE'),
                        (2,'student@example.invalid','Student','STUDENT','ACTIVE'),
                        (3,'teacher@example.invalid','Teacher','TEACHER','DISABLED')
                    """).update();
            db.sql("""
                    INSERT INTO courses(id,code,title,description,category,cover,status,enrollment_open)
                    VALUES (1,'V20','Existing course','Existing description','Fixture','CODE','ARCHIVED',FALSE)
                    """).update();
            db.sql("INSERT INTO teacher_courses(course_id,teacher_id) VALUES (1,3)").update();
            db.sql("INSERT INTO enrollments(course_id,student_id) VALUES (1,2)").update();
            db.sql("INSERT INTO lessons(id,course_id,title,description) VALUES (1,1,'Lesson','Fixture')").update();
            db.sql("INSERT INTO lesson_progress(lesson_id,student_id,position_seconds) VALUES (1,2,15)").update();
            db.sql("""
                    INSERT INTO live_lectures(id,course_id,teacher_id,title,description,begins_at,duration_minutes)
                    VALUES (1,1,3,'Live lecture','Fixture',CURRENT_TIMESTAMP(6),30)
                    """).update();
            db.sql("INSERT INTO attendance_records(lecture_id,student_id,status) VALUES (1,2,'PRESENT')").update();
            db.sql("INSERT INTO certificate_policies(course_id,quiz_pass_percent,updated_by) VALUES (1,70,1)").update();
            db.sql("""
                    INSERT INTO certificates(public_id,course_id,student_id,issued_by,course_title,storage_key)
                    VALUES ('fa2bb770-7b30-4a39-82ab-a9730634cb63',1,2,1,'Existing course','fixture.pdf')
                    """).update();
            db.sql("""
                    INSERT INTO quizzes(id,course_id,title,duration_minutes,max_attempts,opens_at,closes_at,questions)
                    VALUES (1,1,'Existing quiz',5,1,UTC_TIMESTAMP(6)-INTERVAL 1 HOUR,UTC_TIMESTAMP(6)+INTERVAL 1 HOUR,JSON_ARRAY())
                    """).update();
            db.sql("""
                    INSERT INTO quiz_attempts(id,quiz_id,student_id,number,deadline)
                    VALUES (1,1,2,1,'2027-01-01 12:00:00')
                    """).update();
            db.sql("""
                    INSERT INTO user_notifications(id,user_id,course_id,kind,label,target)
                    VALUES (1,2,1,'COURSE_MESSAGE','Existing notice','/notifications')
                    """).update();
            db.sql("""
                    INSERT INTO outbox_events(id,event_type,aggregate_id,payload,occurred_at,available_at)
                    VALUES (UUID(),'COMMUNITY_NOTIFICATION','1',JSON_OBJECT('notificationId',1),
                            UTC_TIMESTAMP(6),UTC_TIMESTAMP(6))
                    """).update();

            var latest = Flyway.configure().dataSource(source).load();
            assertThat(latest.migrate().migrationsExecuted).isEqualTo(9);
            assertThat(db.sql("SELECT COUNT(*) FROM users WHERE google_subject IS NOT NULL")
                    .query(Integer.class).single()).isZero();
            latest.validate();
            assertThat(db.sql("SELECT status FROM courses WHERE id=1 AND deleted_at IS NULL AND NOT criteria_configured")
                    .query(String.class).single()).isEqualTo("ARCHIVED");
            assertThat(db.sql("SELECT status FROM users WHERE id=3 AND deleted_at IS NULL")
                    .query(String.class).single()).isEqualTo("DISABLED");
            assertThat(db.sql("SELECT COUNT(*) FROM enrollments WHERE course_id=1 AND student_id=2")
                    .query(Integer.class).single()).isEqualTo(1);
            assertThat(db.sql("SELECT COUNT(*) FROM teacher_courses WHERE course_id=1 AND teacher_id=3")
                    .query(Integer.class).single()).isEqualTo(1);
            assertThat(db.sql("SELECT position_seconds FROM lesson_progress WHERE lesson_id=1 AND student_id=2")
                    .query(Integer.class).single()).isEqualTo(15);
            assertThat(db.sql("SELECT status FROM attendance_records WHERE lecture_id=1 AND student_id=2")
                    .query(String.class).single()).isEqualTo("PRESENT");
            assertThat(db.sql("SELECT quiz_pass_percent FROM certificate_policies WHERE course_id=1")
                    .query(Integer.class).single()).isEqualTo(70);
            assertThat(db.sql("SELECT issuance_mode FROM certificates WHERE storage_key='fixture.pdf' AND issued_by=1")
                    .query(String.class).single()).isEqualTo("LEGACY");
            assertThat(db.sql("""
                    SELECT COUNT(*) FROM quiz_attempts WHERE id=1 AND started_at IS NULL AND NOT timed_out
                        AND deadline='2027-01-01 12:00:00'
                    """).query(Integer.class).single()).isEqualTo(1);
            assertThat(db.sql("SELECT COUNT(*) FROM user_notifications WHERE id=1 AND email_available_at IS NOT NULL")
                    .query(Integer.class).single()).isEqualTo(1);
        }
    }
}
