package com.aibuddy.lms.assessment;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import com.aibuddy.lms.course.CourseAccess;
import com.aibuddy.lms.identity.IdentitySecurity.SessionIdentity;

@RestController
@RequestMapping("/api/v1")
class AcademicController {
    record Policy(@NotNull @Min(0) @Max(100) Integer quizPassPercent) {}
    private static final String ADMIN_SIGNATURE="/admin/certificates/signature";
    private static final String TEACHER_SIGNATURE="/teacher/certificates/signature";
    record Student(@NotNull @Min(1) Long studentId, Boolean override, UUID reissueOf, Boolean useSavedSignature) {}
    private final AcademicRecords records;
    private final CourseAccess access;
    private final SavedCertificateSignatures signatures;

    AcademicController(AcademicRecords records, CourseAccess access, SavedCertificateSignatures signatures) {
        this.records=records;
        this.access=access;
        this.signatures=signatures;
    }

    @GetMapping({ADMIN_SIGNATURE,TEACHER_SIGNATURE})
    ResponseEntity<Map<String,Boolean>> savedSignature(@AuthenticationPrincipal SessionIdentity actor) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("saved",signatures.exists(actor)));
    }

    @GetMapping({ADMIN_SIGNATURE+"/image",TEACHER_SIGNATURE+"/image"})
    ResponseEntity<byte[]> signatureImage(@AuthenticationPrincipal SessionIdentity actor) {
        var image=signatures.find(actor).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG).body(image);
    }

    @PutMapping(path={ADMIN_SIGNATURE,TEACHER_SIGNATURE},consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void saveSignature(@AuthenticationPrincipal SessionIdentity actor,@RequestPart("signature") MultipartFile image) {
        signatures.save(actor,SavedCertificateSignatures.clean(image));
    }

    @DeleteMapping({ADMIN_SIGNATURE,TEACHER_SIGNATURE})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteSignature(@AuthenticationPrincipal SessionIdentity actor) {
        signatures.save(actor,null);
    }

    @GetMapping("/teacher/courses/{course}/students/{student}/learning")
    AcademicRecords.StudentLearning teacherLearning(@PathVariable long course,@PathVariable long student,
            @AuthenticationPrincipal SessionIdentity teacher) {
        return records.learning(course,student,teacher.id());
    }

    @GetMapping("/admin/courses/{course}/students/{student}/learning")
    AcademicRecords.StudentLearning adminLearning(@PathVariable long course,@PathVariable long student) {
        return records.learning(course,student,null);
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
        var csv=new StringBuilder("student_id,student_name,assignment_marks,assignment_max,quiz_marks,quiz_max,"
                + "assignment_average_percent,quiz_average_percent,live_attendance_percent,video_completion_percent\r\n");
        for (var row:records.gradebook(course,actor.id(),after)) {
            csv.append(row.studentId()).append(',').append(AcademicRecords.csvValue(row.studentName())).append(',')
                    .append(row.assignmentMarks()).append(',').append(row.assignmentMax()).append(',')
                    .append(row.quizMarks()).append(',').append(row.quizMax()).append(',')
                    .append(csvPercent(row.assignmentAveragePercent())).append(',')
                    .append(csvPercent(row.quizAveragePercent())).append(',')
                    .append(csvPercent(row.liveAttendancePercent())).append(',')
                    .append(csvPercent(row.videoCompletionPercent())).append("\r\n");
        }
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=gradebook.csv")
                .body(csv.toString());
    }

    private static String csvPercent(Double percent) {
        return percent == null ? "" : String.format(java.util.Locale.ROOT,"%.2f",percent);
    }

    @GetMapping("/admin/courses/{course}/certificates/candidates")
    List<AcademicRecords.Candidate> candidates(@PathVariable long course,@RequestParam(defaultValue="0") @Min(0) long after) {
        return records.candidates(course,after,null);
    }

    @PutMapping("/admin/courses/{course}/certificate-policy")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void policy(@PathVariable long course,@AuthenticationPrincipal SessionIdentity admin,@Valid @RequestBody Policy input) {
        records.policy(course,admin.id(),input.quizPassPercent());
    }

    @PostMapping(path="/admin/courses/{course}/certificates",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    AcademicRecords.Certificate issue(@PathVariable long course,@AuthenticationPrincipal SessionIdentity admin,
                                       @Valid @RequestPart("certificate") Student input,
                                       @RequestPart(value="signature",required=false) MultipartFile image) {
        return records.issue(course,input.studentId(),admin.id(),false,Boolean.TRUE.equals(input.override()),
                input.reissueOf(),signatures.forIssue(admin,Boolean.TRUE.equals(input.useSavedSignature()),image));
    }

    @GetMapping("/teacher/courses/{course}/certificates/candidates")
    List<AcademicRecords.Candidate> teachingCandidates(@PathVariable long course,
            @AuthenticationPrincipal SessionIdentity teacher, @RequestParam(defaultValue="0") @Min(0) long after) {
        return records.candidates(course,after,teacher.id());
    }

    @PostMapping(path="/teacher/courses/{course}/certificates",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    AcademicRecords.Certificate issueTeaching(@PathVariable long course,@AuthenticationPrincipal SessionIdentity teacher,
                                               @Valid @RequestPart("certificate") Student input,
                                               @RequestPart(value="signature",required=false) MultipartFile image) {
        return records.issue(course,input.studentId(),teacher.id(),true,Boolean.TRUE.equals(input.override()),
                input.reissueOf(),signatures.forIssue(teacher,Boolean.TRUE.equals(input.useSavedSignature()),image));
    }

    @GetMapping("/student/courses/{course}/certificates/status")
    AcademicRecords.Eligibility studentStatus(@PathVariable long course,@AuthenticationPrincipal SessionIdentity student) {
        access.student(course,student.id());
        return records.status(course,student.id());
    }

    @GetMapping("/admin/courses/{course}/certificates")
    List<AcademicRecords.Certificate> issued(@PathVariable long course,@AuthenticationPrincipal SessionIdentity admin) {
        access.staff(course,admin.id(),false);
        return records.list(course,admin.id(),true);
    }

    @GetMapping("/teacher/courses/{course}/certificates")
    List<AcademicRecords.Certificate> teachingIssued(@PathVariable long course,@AuthenticationPrincipal SessionIdentity teacher) {
        access.teacher(course,teacher.id());
        return records.list(course,teacher.id(),true);
    }

    @GetMapping({"/admin/courses/{course}/certificates/{id}/download",
                 "/teacher/courses/{course}/certificates/{id}/download"})
    ResponseEntity<Map<String,String>> staffDownload(@PathVariable long course,@PathVariable UUID id,
                                                     @AuthenticationPrincipal SessionIdentity staff) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Map.of("url",records.staffDownload(course,id.toString(),staff.id())));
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
    ResponseEntity<AcademicRecords.Certificate> verify(@RequestParam UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(records.verify(id.toString()));
    }

}
