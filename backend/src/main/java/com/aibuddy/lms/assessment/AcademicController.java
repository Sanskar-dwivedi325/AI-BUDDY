package com.aibuddy.lms.assessment;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import com.aibuddy.lms.course.CourseAccess;
import com.aibuddy.lms.identity.IdentitySecurity.SessionIdentity;

@RestController
@RequestMapping("/api/v1")
class AcademicController {
    record Policy(@NotNull @Min(0) @Max(100) Integer quizPassPercent) {}
    record Student(@NotNull @Min(1) Long studentId) {}
    private final AcademicRecords records;
    private final CourseAccess access;

    AcademicController(AcademicRecords records, CourseAccess access) {
        this.records=records;
        this.access=access;
    }

    @GetMapping("/teacher/courses/{course}/gradebook")
    List<AcademicRecords.Points> gradebook(@PathVariable long course,@AuthenticationPrincipal SessionIdentity actor,
                                          @RequestParam(defaultValue="0") @Min(0) long after) {
        return records.gradebook(course,actor.id(),after);
    }

    @GetMapping("/admin/courses/{course}/gradebook")
    List<AcademicRecords.Points> adminGradebook(@PathVariable long course,
                                               @RequestParam(defaultValue="0") @Min(0) long after) {
        return records.gradebook(course,after);
    }

    @GetMapping(value="/teacher/courses/{course}/gradebook.csv",produces="text/csv")
    ResponseEntity<String> gradeCsv(@PathVariable long course,@AuthenticationPrincipal SessionIdentity actor,
                                    @RequestParam(defaultValue="0") @Min(0) long after) {
        var csv=new StringBuilder("student_id,student_name,assignment_marks,assignment_max,quiz_marks,quiz_max\r\n");
        for (var row:records.gradebook(course,actor.id(),after)) {
            csv.append(row.studentId()).append(',').append(AcademicRecords.csvValue(row.studentName())).append(',')
                    .append(row.assignmentMarks()).append(',').append(row.assignmentMax()).append(',')
                    .append(row.quizMarks()).append(',').append(row.quizMax()).append("\r\n");
        }
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=gradebook.csv")
                .body(csv.toString());
    }

    @GetMapping("/admin/courses/{course}/certificates/candidates")
    List<AcademicRecords.Candidate> candidates(@PathVariable long course,@RequestParam(defaultValue="0") @Min(0) long after) {
        return records.candidates(course,after);
    }

    @PutMapping("/admin/courses/{course}/certificate-policy")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void policy(@PathVariable long course,@AuthenticationPrincipal SessionIdentity admin,@Valid @RequestBody Policy input) {
        records.policy(course,admin.id(),input.quizPassPercent());
    }

    @PostMapping("/admin/courses/{course}/certificates")
    AcademicRecords.Certificate issue(@PathVariable long course,@AuthenticationPrincipal SessionIdentity admin,
                                       @Valid @RequestBody Student input) {
        return records.issue(course,input.studentId(),admin.id());
    }

    @GetMapping("/admin/courses/{course}/certificates")
    List<AcademicRecords.Certificate> issued(@PathVariable long course,@AuthenticationPrincipal SessionIdentity admin) {
        return records.list(course,admin.id(),true);
    }

    @PostMapping("/admin/courses/{course}/certificates/{id}/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(@PathVariable long course,@PathVariable UUID id,@AuthenticationPrincipal SessionIdentity admin) {
        records.revoke(course,id.toString(),admin.id());
    }

    @GetMapping("/student/courses/{course}/certificates")
    List<AcademicRecords.Certificate> studentCertificates(@PathVariable long course,
                                                          @AuthenticationPrincipal SessionIdentity student) {
        access.student(course,student.id());
        return records.list(course,student.id(),false);
    }

    @GetMapping("/student/certificates/{id}/download")
    Map<String,String> download(@PathVariable UUID id,@AuthenticationPrincipal SessionIdentity student) {
        return Map.of("url",records.download(id.toString(),student.id()));
    }

    @GetMapping("/certificates/verify")
    AcademicRecords.Certificate verify(@RequestParam UUID id) {
        return records.verify(id.toString());
    }
}
