package com.aibuddy.lms.community;

import java.time.Instant;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.aibuddy.lms.identity.IdentitySecurity.SessionIdentity;

@RestController
@RequestMapping("/api/v1")
class TeacherSupportController {
    record Request(@NotBlank @Size(max = 160) String subject, @NotBlank @Size(max = 4000) String body) {}
    record Reply(@NotBlank @Size(max = 4000) String body) {}
    record Ticket(long id, String teacher, String subject, String body, Instant createdAt, String reply, Instant repliedAt) {}

    private final JdbcClient db;

    TeacherSupportController(JdbcClient db) {
        this.db = db;
    }

    @GetMapping("/teacher/support")
    List<Ticket> mine(@AuthenticationPrincipal SessionIdentity teacher, @RequestParam(defaultValue = "0") @Min(0) long before) {
        return tickets(teacher.id(), before);
    }

    @GetMapping("/admin/support")
    List<Ticket> inbox(@RequestParam(defaultValue = "0") @Min(0) long before) {
        return tickets(0, before);
    }

    private List<Ticket> tickets(long teacher, long before) {
        return db.sql("""
                SELECT t.id,u.full_name,t.subject,t.body,t.created_at,t.reply,t.replied_at
                FROM teacher_support_requests t JOIN users u ON u.id=t.teacher_id
                WHERE (:teacher=0 OR t.teacher_id=:teacher) AND (:before=0 OR t.id<:before)
                ORDER BY t.id DESC LIMIT 24
                """).param("teacher", teacher).param("before", before).query((row, index) -> {
                    var replied = row.getTimestamp("replied_at");
                    return new Ticket(row.getLong("id"), row.getString("full_name"), row.getString("subject"),
                            row.getString("body"), row.getTimestamp("created_at").toInstant(), row.getString("reply"),
                            replied == null ? null : replied.toInstant());
                }).list();
    }

    @PostMapping("/teacher/support")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void create(@AuthenticationPrincipal SessionIdentity teacher, @Valid @RequestBody Request request) {
        db.sql("INSERT INTO teacher_support_requests (teacher_id,subject,body) VALUES (?,?,?)")
                .params(teacher.id(), request.subject().strip(), request.body().strip()).update();
    }

    @PostMapping("/admin/support/{id}/reply")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reply(@AuthenticationPrincipal SessionIdentity admin, @PathVariable long id, @Valid @RequestBody Reply reply) {
        int changed = db.sql("""
                UPDATE teacher_support_requests SET reply=?,replied_by=?,replied_at=CURRENT_TIMESTAMP(6)
                WHERE id=? AND replied_at IS NULL
                """).params(reply.body().strip(), admin.id(), id).update();
        if (changed == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Request unavailable or already answered.");
    }
}
