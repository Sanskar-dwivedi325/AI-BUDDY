package com.aibuddy.lms.course;

import java.util.List;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.aibuddy.lms.course.CourseInsights.Analysis;
import com.aibuddy.lms.course.CourseInsights.Contact;
import com.aibuddy.lms.course.CourseInsights.Person;
import com.aibuddy.lms.course.CourseInsights.PersonProfile;
import com.aibuddy.lms.course.CourseInsights.Scope;
import com.aibuddy.lms.course.CourseInsights.Workload;
import com.aibuddy.lms.identity.IdentitySecurity.SessionIdentity;

@RestController
@RequestMapping("/api/v1")
class InsightsController {
    private static final String STAFF = "/{scope:teacher|admin}";
    private static final String WORKSPACE = "/{scope:student|teacher|admin}";
    private final CourseInsights insights;

    InsightsController(CourseInsights insights) {
        this.insights = insights;
    }

    @GetMapping(STAFF + "/analytics")
    Analysis dashboard(@PathVariable String scope, @AuthenticationPrincipal SessionIdentity active) {
        return insights.analyze(scope(scope), active.id(), 0, 0);
    }

    @GetMapping(STAFF + "/courses/{course}/analytics")
    Analysis course(@PathVariable String scope, @PathVariable @Min(1) long course,
                    @RequestParam(defaultValue = "0") @Min(0) long student,
                    @AuthenticationPrincipal SessionIdentity active) {
        return insights.analyze(scope(scope), active.id(), course, student);
    }

    @GetMapping(WORKSPACE + "/dashboard/contacts")
    List<Person> dashboardContacts(@PathVariable String scope, @AuthenticationPrincipal SessionIdentity active) {
        return insights.people(scope(scope), active.id(), 0, "", 12);
    }

    @GetMapping("/{scope:student|teacher}/people")
    List<Person> people(@PathVariable String scope, @AuthenticationPrincipal SessionIdentity active,
                        @RequestParam(defaultValue = "0") @Min(0) long afterPerson,
                        @RequestParam(defaultValue = "") @Size(max = 160) String q) {
        return insights.people(scope(scope), active.id(), afterPerson, q, 24);
    }

    @GetMapping("/{scope:student|teacher}/people/{id}")
    PersonProfile person(@PathVariable String scope, @PathVariable @Min(1) long id,
                         @RequestParam(defaultValue = "0") @Min(0) long after,
                         @AuthenticationPrincipal SessionIdentity active) {
        return insights.personProfile(scope(scope), active.id(), id, after);
    }

    @GetMapping("/admin/reports/enrollments")
    List<Workload> enrollmentReport(@RequestParam(defaultValue = "0") @Min(0) long after) {
        return insights.enrollmentReport(after);
    }

    @GetMapping(STAFF + "/courses/{course}/analytic-students")
    List<Contact> courseStudents(@PathVariable String scope, @PathVariable @Min(1) long course,
                                 @RequestParam(defaultValue = "0") @Min(0) long after,
                                 @AuthenticationPrincipal SessionIdentity active) {
        return insights.contacts(scope(scope), active.id(), course, after);
    }

    @GetMapping("/admin/teachers/{teacher}/workload")
    List<Workload> workload(@PathVariable @Min(1) long teacher,
                            @RequestParam(defaultValue = "0") @Min(0) long after) {
        return insights.workload(teacher, after);
    }

    @GetMapping(path = WORKSPACE + "/courses/{course}/contact-photos/{contact}", produces = MediaType.IMAGE_JPEG_VALUE)
    ResponseEntity<byte[]> photo(@PathVariable String scope, @PathVariable @Min(1) long course,
                                 @PathVariable @Min(1) long contact, @AuthenticationPrincipal SessionIdentity active) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_JPEG)
                .body(insights.photo(scope(scope), active.id(), course, contact));
    }

    private static Scope scope(String segment) {
        return switch (segment) {
            case "student" -> Scope.STUDENT;
            case "teacher" -> Scope.TEACHER;
            case "admin" -> Scope.ADMIN;
            default -> throw new IllegalArgumentException("Unknown workspace");
        };
    }
}
