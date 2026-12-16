package com.aibuddy.lms.course;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import com.fasterxml.jackson.annotation.JsonProperty;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

final class CourseModels {
    private CourseModels() {}

    enum State { DRAFT, PUBLISHED, ARCHIVED }
    enum EditableState { DRAFT, PUBLISHED }
    enum Cover { LEARNING, CODE, DATABASE }
    enum Scope { PUBLIC, STUDENT, TEACHER, ADMIN }

    record Criteria(@Min(0) @Max(100) Integer assignments, @Min(0) @Max(100) Integer quizzes,
                    @Min(0) @Max(100) Integer videos, @Min(0) @Max(100) Integer liveAttendance) {}

    record Course(long id, String code, String title, String description, String category,
                  Cover cover, State status, boolean enrollmentOpen, long version,
                  Long enrolledCount, boolean enrolled, Criteria certificateCriteria, boolean customThumbnail,
                  boolean hasCurriculum, String teacherNames) {}

    record Input(@NotBlank @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9_-]{1,23}") String code,
                 @NotBlank @Size(max = 160) String title,
                 @NotBlank @Size(max = 4000) String description,
                 @NotBlank @Size(max = 80) String category,
                 @NotNull Cover cover, @NotNull EditableState status, @NotNull Boolean enrollmentOpen,
                 @Valid Criteria certificateCriteria) {}

    record Person(long id, String name, String email, String status, long courseCount) {}
    record Assignment(long id, String name, String status, boolean assigned) {}
    record Enrollment(long courseId, String courseTitle, long studentId, String studentName,
                      Instant enrolledAt, String status) {}
    record Activity(String action, String courseTitle, Instant occurredAt) {}
    record UpcomingLecture(long id, long courseId, String courseTitle, String title, Instant beginsAt, int durationMinutes) {}
    record DailyActivity(LocalDate date, long lessonsCompleted) {}
    record EnrollmentDay(LocalDate date, long count) {}
    record CourseTotals(long published, long draft, long archived) {}
    record TeamTotals(long active, long disabled, long pending) {}
    record PlatformSummary(CourseTotals courses, TeamTotals teachers, long enrollments,
                           List<EnrollmentDay> recentEnrollments, List<CourseInsights.Workload> topCourses) {}
    record StudentMetrics(long lessonsCompleted, long present, long absent, List<DailyActivity> weeklyActivity) {}
    record Dashboard(long courses, Long students, Long teachers, java.util.List<Course> recentCourses,
                     java.util.List<Person> recentTeachers, java.util.List<Activity> activity,
                     List<UpcomingLecture> upcomingLectures, StudentMetrics studentMetrics, Long lecturesToday) {
        @JsonProperty("upcomingLecture")
        public UpcomingLecture upcomingLecture() {
            return upcomingLectures.isEmpty() ? null : upcomingLectures.getFirst();
        }
    }
}
