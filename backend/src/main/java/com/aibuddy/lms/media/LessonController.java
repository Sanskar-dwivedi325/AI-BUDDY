package com.aibuddy.lms.media;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import com.aibuddy.lms.identity.IdentitySecurity.SessionIdentity;

@RestController
@RequestMapping("/api/v1")
class LessonController {
    record RecordingTitle(@NotBlank @Size(max=160) String title) {}
    record RecordingId(long id) {}
    private static final String TEACHER = "/teacher/courses/{course}/lessons";
    private static final String ADMIN = "/admin/courses/{course}/lessons";
    private static final String STUDENT = "/student/courses/{course}/lessons";
    private final Lessons lessons;

    LessonController(Lessons lessons) {
        this.lessons = lessons;
    }

    @GetMapping({TEACHER, ADMIN})
    List<Lessons.Lesson> teaching(@PathVariable long course, @RequestParam(defaultValue = "0") @Min(0) long after,
                                  @AuthenticationPrincipal SessionIdentity actor) {
        return lessons.list(course, actor.id(), true, after);
    }

    @GetMapping(STUDENT)
    List<Lessons.Lesson> learning(@PathVariable long course, @RequestParam(defaultValue = "0") @Min(0) long after,
                                  @AuthenticationPrincipal SessionIdentity actor) {
        return lessons.list(course, actor.id(), false, after);
    }

    @PostMapping({TEACHER, ADMIN})
    Lessons.Lesson draft(@PathVariable long course, @AuthenticationPrincipal SessionIdentity actor,
                         @Valid @RequestBody Lessons.Input input) {
        return lessons.create(course, actor.id(), input);
    }

    @GetMapping({TEACHER + "/{id}", ADMIN + "/{id}"})
    Lessons.Lesson teacherLesson(@PathVariable long course, @PathVariable long id,
                                 @AuthenticationPrincipal SessionIdentity actor) {
        return lessons.detail(course, id, actor.id(), true);
    }

    @GetMapping(STUDENT + "/{id}")
    Lessons.Lesson studentLesson(@PathVariable long course, @PathVariable long id,
                                 @AuthenticationPrincipal SessionIdentity actor) {
        return lessons.detail(course, id, actor.id(), false);
    }

    @PutMapping({TEACHER + "/{id}", ADMIN + "/{id}"})
    Lessons.Lesson edit(@PathVariable long course, @PathVariable long id,
                        @AuthenticationPrincipal SessionIdentity actor, @Valid @RequestBody Lessons.Update input) {
        return lessons.edit(course, id, actor.id(), input);
    }

    @DeleteMapping({TEACHER + "/{id}", ADMIN + "/{id}"})
    @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    void delete(@PathVariable long course, @PathVariable long id, @AuthenticationPrincipal SessionIdentity teacher) {
        lessons.remove(course, id, teacher.id());
    }

    @PostMapping({TEACHER + "/{id}/uploads", ADMIN + "/{id}/uploads"})
    Lessons.UploadGrant begin(@PathVariable long course, @PathVariable long id,
                              @AuthenticationPrincipal SessionIdentity actor, @Valid @RequestBody Lessons.Upload input) {
        return lessons.begin(course, id, actor.id(), input);
    }

    @PostMapping({TEACHER + "/{id}/uploads/{upload}/complete", ADMIN + "/{id}/uploads/{upload}/complete"})
    Lessons.Lesson complete(@PathVariable long course, @PathVariable long id, @PathVariable long upload,
                            @AuthenticationPrincipal SessionIdentity actor) {
        return lessons.complete(course, id, upload, actor.id());
    }

    @PostMapping({TEACHER + "/{id}/publish", ADMIN + "/{id}/publish"})
    Lessons.Lesson publish(@PathVariable long course, @PathVariable long id,
                           @AuthenticationPrincipal SessionIdentity actor) {
        return lessons.publish(course, id, actor.id());
    }

    @GetMapping({TEACHER + "/{id}/playback", ADMIN + "/{id}/playback"})
    Lessons.Playback teacherPlayback(@PathVariable long course, @PathVariable long id,
                                     @AuthenticationPrincipal SessionIdentity actor) {
        return lessons.playback(course, id, actor.id(), true);
    }

    @GetMapping(STUDENT + "/{id}/playback")
    Lessons.Playback studentPlayback(@PathVariable long course, @PathVariable long id,
                                     @AuthenticationPrincipal SessionIdentity actor) {
        return lessons.playback(course, id, actor.id(), false);
    }

    @PutMapping(STUDENT + "/{id}/progress")
    Lessons.Lesson progress(@PathVariable long course, @PathVariable long id,
                            @AuthenticationPrincipal SessionIdentity actor, @Valid @RequestBody Lessons.Position input) {
        return lessons.progress(course, id, actor.id(), input);
    }

    @PostMapping({"/teacher/courses/{course}/live/{lecture}/recordings", "/admin/courses/{course}/live/{lecture}/recordings"})
    RecordingId manual(@PathVariable long course, @PathVariable long lecture,
                       @AuthenticationPrincipal SessionIdentity teacher, @Valid @RequestBody RecordingTitle input) {
        return new RecordingId(lessons.createRecording(course,lecture,teacher.id(),input.title()));
    }

    @GetMapping({"/teacher/courses/{course}/live/{lecture}/recordings", "/admin/courses/{course}/live/{lecture}/recordings"})
    List<Lessons.Lesson> teacherRecordings(@PathVariable long course, @PathVariable long lecture,
                                          @AuthenticationPrincipal SessionIdentity teacher) {
        return lessons.recordings(course,lecture,teacher.id(),true);
    }

    @GetMapping("/student/courses/{course}/live/{lecture}/recordings")
    List<Lessons.Lesson> studentRecordings(@PathVariable long course, @PathVariable long lecture,
                                          @AuthenticationPrincipal SessionIdentity student) {
        return lessons.recordings(course,lecture,student.id(),false);
    }

    @GetMapping("/{scope:teacher|student|admin}/courses/{course}/lecture-videos")
    List<Lessons.Lesson> courseRecordings(@PathVariable String scope, @PathVariable long course,
                                        @RequestParam(defaultValue="0") @Min(0) long after,
                                        @RequestParam(defaultValue="false") boolean manage,
                                        @AuthenticationPrincipal SessionIdentity actor) {
        return lessons.courseRecordings(course,actor.id(),scope,after,manage);
    }

    @GetMapping("/admin/courses/{course}/lecture-videos/{id}/playback")
    Lessons.Playback recordingPlayback(@PathVariable long course, @PathVariable long id,
                                       @AuthenticationPrincipal SessionIdentity admin) {
        return lessons.recordingPlaybackForAdmin(course,id,admin.id());
    }
}
