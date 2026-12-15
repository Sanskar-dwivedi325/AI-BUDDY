package com.aibuddy.lms.community;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import com.aibuddy.lms.identity.IdentitySecurity.SessionIdentity;

@RestController
@RequestMapping("/api/v1")
class CommunityController {
    private static final String COURSE="/{role:student|teacher}/courses/{course}";
    record NewThread(@NotBlank @Size(max=160) String title,@NotBlank @Size(max=4000) String body) {}
    record Text(@NotBlank @Size(max=4000) String body) {}
    record ReadConversation(@NotNull @Min(1) Long through) {}
    record Reason(@NotBlank @Size(max=1000) String reason) {}
    record Decision(@NotNull Boolean hide,@NotBlank @Size(max=1000) String reason) {}
    record Question(@NotNull StudyAssistant.Mode mode,@Min(1) Long courseId,@NotBlank @Size(max=1500) String question) {}
    record Handoff(@NotNull @Min(1) Long courseId,@NotNull @Size(max=1000) String note) {}

    private final CommunityService community;
    private final StudyAssistant assistant;

    CommunityController(CommunityService community,StudyAssistant assistant) {
        this.community=community;
        this.assistant=assistant;
    }

    @GetMapping(COURSE+"/discussions")
    List<CommunityService.Thread> list(@PathVariable String role,@PathVariable long course,
                                       @AuthenticationPrincipal SessionIdentity user,
                                       @RequestParam(defaultValue="0") @Min(0) long before) {
        return community.threads(course,user.id(),teacher(role),before);
    }

    @PostMapping(COURSE+"/discussions")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String,Long> create(@PathVariable String role,@PathVariable long course,@AuthenticationPrincipal SessionIdentity user,
                             @Valid @RequestBody NewThread input) {
        community.limit(user.id(),"POST",40);
        return Map.of("id",community.create(course,user.id(),teacher(role),input.title(),input.body()));
    }

    @GetMapping(COURSE+"/discussions/{thread}")
    CommunityService.Discussion discussion(@PathVariable String role,@PathVariable long course,@PathVariable long thread,
                                             @AuthenticationPrincipal SessionIdentity user,
                                             @RequestParam(defaultValue="0") @Min(0) long before) {
        return community.discussion(course,thread,user.id(),teacher(role),before);
    }

    @PostMapping(COURSE+"/discussions/{thread}/replies")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reply(@PathVariable String role,@PathVariable long course,@PathVariable long thread,
                @AuthenticationPrincipal SessionIdentity user,@Valid @RequestBody Text input) {
        community.limit(user.id(),"POST",40);
        community.reply(course,thread,user.id(),teacher(role),input.body());
    }

    @PostMapping(COURSE+"/discussions/{thread}/report")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void report(@PathVariable String role,@PathVariable long course,@PathVariable long thread,
                 @AuthenticationPrincipal SessionIdentity user,@Valid @RequestBody Reason input) {
        community.limit(user.id(),"REPORT",10);
        community.report(course,thread,user.id(),teacher(role),input.reason());
    }

    @PostMapping("/teacher/courses/{course}/discussions/{thread}/hide")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void hide(@PathVariable long course,@PathVariable long thread,@AuthenticationPrincipal SessionIdentity user,
               @Valid @RequestBody Reason input) {
        community.hide(course,thread,user.id(),input.reason());
    }

    @GetMapping("/admin/community/reports")
    List<CommunityService.Report> reports(@RequestParam(defaultValue="0") @Min(0) long before) {
        return community.reports(before);
    }

    @PostMapping("/admin/community/reports/{id}/decision")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void decide(@PathVariable long id,@AuthenticationPrincipal SessionIdentity user,@Valid @RequestBody Decision input) {
        community.decide(id,user.id(),input.hide(),input.reason());
    }

    @GetMapping(COURSE+"/message-contacts")
    List<CommunityService.Person> contacts(@PathVariable String role,@PathVariable long course,
                                           @AuthenticationPrincipal SessionIdentity user,
                                           @RequestParam(defaultValue="0") @Min(0) long after) {
        return community.contacts(course,user.id(),teacher(role),after);
    }

    @GetMapping(COURSE+"/messages/{peer}")
    List<CommunityService.Message> messages(@PathVariable String role,@PathVariable long course,@PathVariable long peer,
                                            @AuthenticationPrincipal SessionIdentity user,
                                            @RequestParam(defaultValue="0") @Min(0) long before) {
        return community.messages(course,user.id(),teacher(role),peer,before);
    }

    @PostMapping(COURSE+"/messages/{peer}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void send(@PathVariable String role,@PathVariable long course,@PathVariable long peer,
              @AuthenticationPrincipal SessionIdentity user,@Valid @RequestBody Text input) {
        community.limit(user.id(),"MESSAGE",60);
        community.send(course,user.id(),teacher(role),peer,input.body());
    }

    @PostMapping(COURSE+"/messages/{peer}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void readConversation(@PathVariable String role,@PathVariable long course,@PathVariable long peer,
                          @AuthenticationPrincipal SessionIdentity user,@Valid @RequestBody ReadConversation input) {
        community.readConversation(course,user.id(),teacher(role),peer,input.through());
    }

    @GetMapping("/notifications")
    List<CommunityService.Notice> notifications(@AuthenticationPrincipal SessionIdentity user,
                                                 @RequestParam(defaultValue="0") @Min(0) long before) {
        return community.notices(user.id(),before);
    }

    @GetMapping("/notifications/unread")
    Map<String,Object> unread(@AuthenticationPrincipal SessionIdentity user) {
        long count = community.unreadCount(user.id());
        return Map.of("unread",count > 0,"count",count);
    }

    @PostMapping("/notifications/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void read(@PathVariable long id,@AuthenticationPrincipal SessionIdentity user) {
        community.read(user.id(),id,true);
    }

    @PostMapping("/notifications/{id}/unread")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void markUnread(@PathVariable long id,@AuthenticationPrincipal SessionIdentity user) {
        community.read(user.id(),id,false);
    }

    @PostMapping("/student/assistant/questions")
    StudyAssistant.Answer ask(@AuthenticationPrincipal SessionIdentity student,@Valid @RequestBody Question input) {
        return assistant.ask(student.id(),input.courseId(),input.mode(),input.question());
    }

    @PostMapping("/student/assistant/questions/{id}/escalate")
    StudyAssistant.Escalation escalate(@PathVariable long id,@AuthenticationPrincipal SessionIdentity student,
                                        @Valid @RequestBody Handoff input) {
        community.limit(student.id(),"HANDOFF",12);
        return assistant.escalate(student.id(),input.courseId(),id,input.note());
    }

    private static boolean teacher(String role) {
        return "teacher".equals(role);
    }
}

@RestControllerAdvice(assignableTypes=CommunityController.class)
class CommunityErrors {
    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail error(ResponseStatusException failure) {
        return failure.getReason()==null ? ProblemDetail.forStatus(failure.getStatusCode())
                : ProblemDetail.forStatusAndDetail(failure.getStatusCode(),failure.getReason());
    }
}
