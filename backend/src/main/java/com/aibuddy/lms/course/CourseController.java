package com.aibuddy.lms.course;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import com.aibuddy.lms.identity.IdentitySecurity.SessionIdentity;

import static com.aibuddy.lms.course.CourseModels.*;

@RestController
@RequestMapping("/api/v1")
class CourseController {
    record Edit(@Valid @NotNull Input course, @NotNull @Min(0) Long version) {}
    record Toggle(@NotNull Boolean active) {}

    private final CourseService courses;

    CourseController(CourseService courses) {
        this.courses = courses;
    }

    @GetMapping("/courses")
    List<Course> catalog(Authentication auth, @RequestParam(defaultValue = "0") @Min(0) long before,
                         @RequestParam(defaultValue = "") @Size(max = 160) String q) {
        return courses.list(Scope.PUBLIC, student(auth), before, q);
    }

    @GetMapping("/courses/{id}")
    Course publicDetail(Authentication auth, @PathVariable long id) {
        return courses.detail(Scope.PUBLIC, student(auth), id);
    }

    @GetMapping("/courses/popular")
    List<Course> popular(Authentication auth) {
        return courses.popular(student(auth));
    }

    @GetMapping("/student/courses")
    List<Course> studentCourses(@AuthenticationPrincipal SessionIdentity student,
                                @RequestParam(defaultValue = "0") @Min(0) long before,
                                @RequestParam(defaultValue = "") @Size(max = 160) String q) {
        return courses.list(Scope.STUDENT, student.id(), before, q);
    }

    @GetMapping("/student/courses/{id}")
    Course studentCourse(@AuthenticationPrincipal SessionIdentity student, @PathVariable long id) {
        return courses.detail(Scope.STUDENT, student.id(), id);
    }

    @PostMapping("/student/courses/{id}/enroll")
    Course enroll(@AuthenticationPrincipal SessionIdentity student, @PathVariable long id) {
        return courses.enroll(student.id(), id);
    }

    @GetMapping("/teacher/courses")
    List<Course> teacherCourses(@AuthenticationPrincipal SessionIdentity teacher,
                                @RequestParam(defaultValue = "0") @Min(0) long before,
                                @RequestParam(defaultValue = "") @Size(max = 160) String q) {
        return courses.list(Scope.TEACHER, teacher.id(), before, q);
    }

    @GetMapping("/teacher/courses/{id}")
    Course teacherCourse(@AuthenticationPrincipal SessionIdentity teacher, @PathVariable long id) {
        return courses.detail(Scope.TEACHER, teacher.id(), id);
    }

    @GetMapping("/teacher/courses/{id}/students")
    List<Person> roster(@AuthenticationPrincipal SessionIdentity teacher, @PathVariable long id,
                        @RequestParam(defaultValue = "0") @Min(0) long after,
                        @RequestParam(defaultValue = "") @Size(max = 160) String q) {
        return courses.roster(teacher.id(), id, after, q);
    }

    @GetMapping("/admin/courses")
    List<Course> adminCourses(@RequestParam(defaultValue = "0") @Min(0) long before,
                              @RequestParam(defaultValue = "") @Size(max = 160) String q) {
        return courses.list(Scope.ADMIN, null, before, q);
    }

    @GetMapping("/admin/courses/{id}")
    Course adminCourse(@PathVariable long id) {
        return courses.detail(Scope.ADMIN, null, id);
    }

    @PostMapping("/admin/courses")
    @ResponseStatus(HttpStatus.CREATED)
    Course create(@AuthenticationPrincipal SessionIdentity admin, @Valid @RequestBody Input input) {
        return courses.create(admin.id(), input);
    }

    @PutMapping("/admin/courses/{id}")
    Course edit(@AuthenticationPrincipal SessionIdentity admin, @PathVariable long id,
                @Valid @RequestBody Edit edit) {
        return courses.edit(admin.id(), id, edit.version(), edit.course());
    }

    @PostMapping("/admin/courses/{id}/archive")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void archive(@AuthenticationPrincipal SessionIdentity admin, @PathVariable long id) {
        courses.archive(admin.id(), id);
    }

    @GetMapping("/admin/courses/{id}/teachers")
    List<Assignment> assignments(@PathVariable long id, @RequestParam(defaultValue = "0") @Min(0) long after) {
        return courses.assignments(id, after);
    }

    @PutMapping("/admin/courses/{id}/teachers/{teacherId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void assign(@AuthenticationPrincipal SessionIdentity admin, @PathVariable long id,
                @PathVariable long teacherId, @Valid @RequestBody Toggle toggle) {
        courses.assign(admin.id(), id, teacherId, toggle.active());
    }

    @GetMapping("/admin/students")
    List<Person> students(@RequestParam(defaultValue = "0") @Min(0) long after,
                          @RequestParam(defaultValue = "") @Size(max = 160) String q) {
        return courses.students(after, q);
    }

    @GetMapping("/admin/students/{id}")
    Map<String, Object> studentDetails(@PathVariable long id) {
        return Map.of("profile", courses.person(id, "STUDENT"), "enrollments", courses.enrollmentList(id));
    }

    @GetMapping("/admin/teachers/{id}")
    Person teacherDetails(@PathVariable long id) {
        return courses.person(id, "TEACHER");
    }

    @GetMapping("/admin/enrollments")
    List<Enrollment> enrollments() {
        return courses.enrollments();
    }

    @GetMapping("/admin/courses/{id}/enrollments")
    List<Enrollment> courseEnrollments(@PathVariable long id) {
        return courses.enrollmentList(null, id);
    }

    @PutMapping("/admin/courses/{id}/enrollments/{studentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changeEnrollment(@AuthenticationPrincipal SessionIdentity admin, @PathVariable long id,
                          @PathVariable long studentId, @Valid @RequestBody Toggle toggle) {
        courses.setEnrollment(admin.id(), id, studentId, toggle.active());
    }

    @GetMapping("/student/dashboard")
    Dashboard studentHome(@AuthenticationPrincipal SessionIdentity student) {
        return courses.dashboard(Scope.STUDENT, student.id(), ZoneOffset.UTC);
    }

    @GetMapping("/teacher/dashboard")
    Dashboard teacherHome(@AuthenticationPrincipal SessionIdentity teacher,
                          @RequestParam(defaultValue = "UTC") String timeZone) {
        ZoneId zone;
        try {
            zone = ZoneId.of(timeZone);
        } catch (DateTimeException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid time zone.");
        }
        return courses.dashboard(Scope.TEACHER, teacher.id(), zone);
    }

    @GetMapping("/admin/dashboard")
    Dashboard adminHome(@AuthenticationPrincipal SessionIdentity admin) {
        return courses.dashboard(Scope.ADMIN, admin.id(), ZoneOffset.UTC);
    }

    private static Long student(Authentication auth) {
        return auth != null && auth.getPrincipal() instanceof SessionIdentity identity
                && auth.getAuthorities().stream().anyMatch(role -> role.getAuthority().equals("ROLE_STUDENT"))
                ? identity.id() : null;
    }
}

@RestControllerAdvice(assignableTypes = CourseController.class)
class CourseErrors {
    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail courseError(ResponseStatusException error) {
        return ProblemDetail.forStatusAndDetail(error.getStatusCode(), error.getReason());
    }
}
