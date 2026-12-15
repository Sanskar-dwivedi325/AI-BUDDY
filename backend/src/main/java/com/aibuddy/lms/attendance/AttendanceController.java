package com.aibuddy.lms.attendance;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import com.aibuddy.lms.identity.IdentitySecurity.SessionIdentity;

@RestController
@RequestMapping("/api/v1")
class AttendanceController {
    private static final String TEACHER = "/teacher/courses/{course}/live/{lecture}/attendance";
    private static final String STAFF = "/{scope:teacher|admin}/courses/{course}/live/{lecture}/attendance";
    record Version(@NotNull @Min(0) Long version) {}
    record CorrectionRequest(@NotBlank String status,@NotBlank @Size(max=1000) String reason) {}
    record Decision(@NotNull Boolean approved,@NotBlank @Size(max=1000) String note) {}
    record ManualRow(@Min(1) long studentId, @NotBlank @Size(max=12) String status) {}
    record ManualDraft(@NotEmpty @Size(max=50) List<@NotNull @Valid ManualRow> marks) {}

    private final AttendanceService attendance;

    AttendanceController(AttendanceService attendance) {
        this.attendance = attendance;
    }

    @GetMapping(STAFF + "/template.xlsx")
    ResponseEntity<byte[]> template(@PathVariable long course, @PathVariable long lecture,
                                    @AuthenticationPrincipal SessionIdentity actor) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=attendance.xlsx")
                .body(attendance.template(course, lecture, actor.id()));
    }

    @PostMapping(value = STAFF + "/imports", consumes = "multipart/form-data")
    AttendanceService.Preview stage(@PathVariable long course, @PathVariable long lecture,
                                    @AuthenticationPrincipal SessionIdentity actor,
                                    @RequestParam MultipartFile file) throws IOException {
        String name = file.getOriginalFilename();
        if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".xlsx") || file.getSize() > AttendanceWorkbook.MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose an XLSX file up to 2 MiB.");
        }
        return attendance.stage(course, lecture, actor.id(), file.getBytes());
    }

    @GetMapping(STAFF + "/manual")
    List<AttendanceService.Mark> manualRoster(@PathVariable long course, @PathVariable long lecture,
            @AuthenticationPrincipal SessionIdentity actor, @RequestParam(defaultValue="0") @Min(0) long after,
            @RequestParam(defaultValue="") @Size(max=160) String q) {
        return attendance.manualRoster(course, lecture, actor.id(), after, q);
    }

    @PostMapping(STAFF + "/manual")
    AttendanceService.Preview stageManual(@PathVariable long course, @PathVariable long lecture,
            @AuthenticationPrincipal SessionIdentity actor, @Valid @RequestBody ManualDraft draft) {
        return attendance.stageManual(course, lecture, actor.id(), draft.marks().stream()
                .map(mark -> new AttendanceService.ManualMark(mark.studentId(), mark.status())).toList());
    }

    @GetMapping(STAFF + "/imports/{id}")
    AttendanceService.Preview preview(@PathVariable long course, @PathVariable long lecture, @PathVariable long id,
                                       @AuthenticationPrincipal SessionIdentity actor) {
        return attendance.preview(course, lecture, id, actor.id());
    }

    @PutMapping(STAFF + "/imports/{id}/rows/{row}/exclude")
    AttendanceService.Preview exclude(@PathVariable long course, @PathVariable long lecture, @PathVariable long id,
                                       @PathVariable int row, @AuthenticationPrincipal SessionIdentity actor,
                                       @Valid @RequestBody Version version) {
        return attendance.exclude(course, lecture, id, actor.id(), row, version.version());
    }

    @PostMapping(STAFF + "/imports/{id}/publish")
    AttendanceService.Preview publish(@PathVariable long course, @PathVariable long lecture, @PathVariable long id,
                                       @AuthenticationPrincipal SessionIdentity actor, @Valid @RequestBody Version version) {
        return attendance.publish(course, lecture, id, actor.id(), version.version());
    }

    @GetMapping(TEACHER)
    List<AttendanceService.Mark> teacher(@PathVariable long course, @PathVariable long lecture,
                                         @AuthenticationPrincipal SessionIdentity actor) {
        return attendance.published(course, lecture, actor.id(), "teacher");
    }

    @GetMapping("/student/courses/{course}/live/{lecture}/attendance")
    List<AttendanceService.Mark> student(@PathVariable long course, @PathVariable long lecture,
                                         @AuthenticationPrincipal SessionIdentity actor) {
        return attendance.published(course, lecture, actor.id(), "student");
    }

    @GetMapping("/admin/courses/{course}/live/{lecture}/attendance")
    List<AttendanceService.Mark> admin(@PathVariable long course, @PathVariable long lecture,
                                       @AuthenticationPrincipal SessionIdentity actor) {
        return attendance.published(course, lecture, actor.id(), "admin");
    }

    @GetMapping("/student/courses/{course}/live/{lecture}/attendance/corrections")
    List<AttendanceService.Correction> ownCorrections(@PathVariable long course,@PathVariable long lecture,
                                                       @AuthenticationPrincipal SessionIdentity actor) {
        return attendance.corrections(course,lecture,actor.id(),false);
    }

    @PostMapping("/student/courses/{course}/live/{lecture}/attendance/corrections")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void requestCorrection(@PathVariable long course,@PathVariable long lecture,@AuthenticationPrincipal SessionIdentity actor,
                           @Valid @RequestBody CorrectionRequest input) {
        attendance.requestCorrection(course,lecture,actor.id(),input.status(),input.reason());
    }

    @GetMapping(TEACHER + "/corrections")
    List<AttendanceService.Correction> reviewCorrections(@PathVariable long course,@PathVariable long lecture,
                                                          @AuthenticationPrincipal SessionIdentity actor) {
        return attendance.corrections(course,lecture,actor.id(),true);
    }

    @PostMapping(TEACHER + "/corrections/{id}/decision")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void decideCorrection(@PathVariable long course,@PathVariable long lecture,@PathVariable long id,
                          @AuthenticationPrincipal SessionIdentity actor,@Valid @RequestBody Decision input) {
        attendance.decideCorrection(course,lecture,actor.id(),id,input.approved(),input.note());
    }
}
