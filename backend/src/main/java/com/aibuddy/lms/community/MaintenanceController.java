package com.aibuddy.lms.community;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.aibuddy.lms.identity.IdentitySecurity.SessionIdentity;

@RestController
class MaintenanceController {
    private static final String ADMIN="/api/v1/admin/maintenance";
    record Create(@NotNull UUID requestId,@NotNull @Valid MaintenanceService.Draft announcement) {}
    record Edit(@NotNull @Min(0) Long version,@NotNull @Valid MaintenanceService.Draft announcement) {}
    record Cancel(@NotNull @Min(0) Long version) {}
    private final MaintenanceService service;

    MaintenanceController(MaintenanceService service) {
        this.service=service;
    }

    @GetMapping("/api/v1/maintenance")
    List<MaintenanceService.Announcement> published(@RequestParam(required=false) UUID id) {
        return service.list(false,id==null ? null : id.toString());
    }

    @GetMapping("/api/v1/maintenance/active")
    List<MaintenanceService.ActiveWindow> active() { return service.activeWindow(); }

    @GetMapping(ADMIN)
    List<MaintenanceService.Announcement> manage() { return service.list(true,null); }

    @PostMapping(ADMIN)
    MaintenanceService.Announcement create(@AuthenticationPrincipal SessionIdentity actor,@Valid @RequestBody Create input) {
        return service.create(input.requestId(),actor.id(),input.announcement());
    }

    @PutMapping(ADMIN + "/{id}")
    MaintenanceService.Announcement edit(@PathVariable UUID id,@AuthenticationPrincipal SessionIdentity actor,
                                         @Valid @RequestBody Edit input) {
        return service.edit(id.toString(),actor.id(),input.version(),input.announcement());
    }

    @PostMapping(ADMIN + "/{id}/cancel")
    MaintenanceService.Announcement cancel(@PathVariable UUID id,@AuthenticationPrincipal SessionIdentity actor,
                                           @Valid @RequestBody Cancel input) {
        return service.cancel(id.toString(),actor.id(),input.version());
    }

    @GetMapping(ADMIN + "/{id}/audit")
    List<MaintenanceService.History> history(@PathVariable UUID id) { return service.history(id.toString()); }

    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail failure(ResponseStatusException error) { return error.getBody(); }
}
