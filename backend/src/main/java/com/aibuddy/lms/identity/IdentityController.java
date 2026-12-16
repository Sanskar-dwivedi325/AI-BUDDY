package com.aibuddy.lms.identity;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.aibuddy.lms.identity.IdentitySecurity.SessionIdentity;
import com.aibuddy.lms.identity.IdentityStore.Account;

@RestController
@ConditionalOnWebApplication
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
class IdentityController {
    private static final String AUTH = "/auth";
    private static final String TOKEN_PATTERN = "[A-Za-z0-9_-]{43}";

    record Registration(@NotBlank @Size(max = 120) String name,
                        @NotBlank @Email @jakarta.validation.constraints.Pattern(regexp=IdentityRules.DOTTED_EMAIL) @Size(max = 254) String email,
                        @NotBlank @Size(max = 72) String password, @AssertTrue boolean acceptedTerms) {}
    record Login(@NotBlank @Email @Size(max = 254) String email, @NotBlank @Size(max = 72) String password) {}
    record GoogleLogin(@NotBlank @Size(max = 8192) String credential) {}
    record EmailRequest(@NotBlank @Email @Size(max = 254) String email) {}
    record TokenRequest(@NotBlank @Pattern(regexp = TOKEN_PATTERN) String token) {}
    record TokenPassword(@NotBlank @Pattern(regexp = TOKEN_PATTERN) String token,
                         @NotBlank @Size(max = 72) String password) {}
    record ChangePassword(@NotBlank @Size(max = 72) String currentPassword,
                          @NotBlank @Size(max = 72) String newPassword) {}
    record Invitation(@NotBlank @Size(max = 120) String name,
                      @NotBlank @Email @jakarta.validation.constraints.Pattern(regexp=IdentityRules.DOTTED_EMAIL) @Size(max = 254) String email) {}
    record AdminInvitation(@NotBlank @Size(max = 120) String name,
                           @NotBlank @Email @jakarta.validation.constraints.Pattern(regexp=IdentityRules.DOTTED_EMAIL) @Size(max = 254) String email,
                           @NotBlank @Size(max = 72) String temporaryPassword) {}
    record AdminResend(@NotBlank @Size(max = 72) String temporaryPassword) {}
    record OwnershipTransfer(@NotBlank @Size(max = 72) String currentPassword) {}
    record AdminActivation(@NotBlank @Pattern(regexp = TOKEN_PATTERN) String token,
                           @NotBlank @Size(max = 72) String temporaryPassword,
                           @NotBlank @Size(max = 72) String password) {}
    record AdminDirectory(Long ownerId, boolean canRemove, List<Profile> administrators) {}

    record Profile(long id, String name, String email, String role, String status, boolean hasPhoto, String displacedDevice) {
        static Profile from(Account account) {
            return from(account, null);
        }
        static Profile from(Account account, String displacedDevice) {
            return new Profile(account.id(), account.name(), account.email(), account.role().name(),
                    account.status().name(), account.hasPhoto(), displacedDevice);
        }
    }

    private final IdentityService identities;
    private final IdentityStore store;
    private final IdentityRateLimiter limits;
    private final GoogleSignIn google;
    private final HttpSessionSecurityContextRepository contexts;
    private final HttpSessionCsrfTokenRepository csrfTokens;

    IdentityController(IdentityService identities, IdentityStore store, IdentityRateLimiter limits, GoogleSignIn google,
                       HttpSessionSecurityContextRepository contexts, HttpSessionCsrfTokenRepository csrfTokens) {
        this.identities = identities;
        this.store = store;
        this.limits = limits;
        this.google = google;
        this.contexts = contexts;
        this.csrfTokens = csrfTokens;
    }

    @GetMapping(AUTH + "/csrf")
    Map<String, String> csrf(CsrfToken csrf) {
        return Map.of("headerName", csrf.getHeaderName(), "token", csrf.getToken());
    }

    @PostMapping(path = AUTH + "/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    void register(@Valid @RequestBody Registration body, HttpServletRequest request) {
        String email = IdentityRules.email(body.email());
        limits.check("register", request.getRemoteAddr(), email, 30, 3);
        identities.register(body.name(), email, body.password());
    }

    @PostMapping(path = AUTH + "/resend-verification", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    void resend(@Valid @RequestBody EmailRequest body, HttpServletRequest request) {
        String email = IdentityRules.email(body.email());
        limits.check("resend", request.getRemoteAddr(), email, 30, 3);
        identities.resendVerification(email);
    }

    @PostMapping(path = AUTH + "/verify-email", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void verify(@Valid @RequestBody TokenRequest body, HttpServletRequest request) {
        limits.check("verify", request.getRemoteAddr(), null, 60, 0);
        identities.verify(body.token());
    }

    @PostMapping(path = AUTH + "/activate-teacher", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void activateTeacher(@Valid @RequestBody TokenPassword body, HttpServletRequest request) {
        limits.check("activate", request.getRemoteAddr(), null, 30, 0);
        identities.activateTeacher(body.token(), body.password());
    }

    @PostMapping(path = AUTH + "/activate-admin", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void activateAdmin(@Valid @RequestBody AdminActivation body, HttpServletRequest request) {
        limits.check("activate-admin", request.getRemoteAddr(), null, 30, 0);
        identities.activateAdmin(body.token(), body.temporaryPassword(), body.password());
    }

    @PostMapping(path = AUTH + "/forgot-password", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    void forgotPassword(@Valid @RequestBody EmailRequest body, HttpServletRequest request) {
        String email = IdentityRules.email(body.email());
        limits.check("forgot", request.getRemoteAddr(), email, 30, 3);
        identities.requestReset(email);
    }

    @PostMapping(path = AUTH + "/reset-password", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resetPassword(@Valid @RequestBody TokenPassword body, HttpServletRequest request) {
        limits.check("reset", request.getRemoteAddr(), null, 30, 0);
        identities.resetPassword(body.token(), body.password());
    }

    @PostMapping(path = AUTH + "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    Profile login(@Valid @RequestBody Login body, HttpServletRequest request, HttpServletResponse response) {
        String email = IdentityRules.email(body.email());
        limits.check("login", request.getRemoteAddr(), email, 60, 10);
        var oldSession = request.getSession(false);
        var result = identities.signIn(email, body.password(), oldSession == null ? null : oldSession.getId(),
                device(request.getHeader("User-Agent")),
                () -> oldSession == null ? request.getSession().getId() : request.changeSessionId());
        return completeLogin(result, request, response);
    }

    @PostMapping(AUTH + "/google/challenge")
    GoogleSignIn.Challenge googleChallenge(HttpServletRequest request) {
        limits.check("google-challenge", request.getRemoteAddr(), null, 120, 0);
        return google.challenge(request.getSession().getId());
    }

    @PostMapping(path = AUTH + "/google", consumes = MediaType.APPLICATION_JSON_VALUE)
    Profile googleLogin(@Valid @RequestBody GoogleLogin body, HttpServletRequest request, HttpServletResponse response) {
        limits.check("google-login", request.getRemoteAddr(), null, 60, 0);
        var session = request.getSession(false);
        if (session == null) throw GoogleSignIn.rejected();
        var verified = google.verify(body.credential(), session.getId());
        var result = identities.signInWithGoogle(verified, session.getId(), device(request.getHeader("User-Agent")),
                request::changeSessionId);
        return completeLogin(result, request, response);
    }

    private Profile completeLogin(IdentityService.SignedIn result, HttpServletRequest request, HttpServletResponse response) {
        Account user = result.account();
        var authentication = UsernamePasswordAuthenticationToken.authenticated(
                new SessionIdentity(user.id(), user.authVersion(), user.email()), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + user.role().name())));
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
        csrfTokens.saveToken(csrfTokens.generateToken(request), request, response);
        return Profile.from(user, result.displacedDevice());
    }

    private static String device(String userAgent) {
        String ua = userAgent == null ? "" : userAgent.toLowerCase(Locale.ROOT);
        String browser = ua.contains("edg") ? "Edge" : ua.contains("firefox") || ua.contains("fxios") ? "Firefox"
                : ua.contains("chrome") || ua.contains("crios") ? "Chrome" : ua.contains("safari") ? "Safari" : "Browser";
        String platform = ua.contains("iphone") ? "iPhone" : ua.contains("ipad") ? "iPad"
                : ua.contains("android") ? "Android" : ua.contains("windows") ? "Windows"
                : ua.contains("macintosh") ? "Mac" : ua.contains("linux") ? "Linux" : "";
        return platform.isEmpty() ? browser : browser + " on " + platform;
    }

    @GetMapping(AUTH + "/me")
    Profile me(@AuthenticationPrincipal SessionIdentity active) {
        return store.activeSession(active.id(), active.generation()).map(Profile::from)
                .orElseThrow(() -> new IdentityProblem(HttpStatus.UNAUTHORIZED, "SESSION_REVOKED", "Sign in again."));
    }

    @GetMapping({"/student/session", "/teacher/session", "/admin/session"})
    Profile workspaceSession(@AuthenticationPrincipal SessionIdentity active) {
        return me(active);
    }

    @PostMapping(AUTH + "/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(HttpServletRequest request, HttpServletResponse response, Authentication authentication) {
        new SecurityContextLogoutHandler().logout(request, response, authentication);
    }

    @PostMapping(path = AUTH + "/change-password", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changePassword(@Valid @RequestBody ChangePassword body,
                        @AuthenticationPrincipal SessionIdentity active,
                        HttpServletRequest request, HttpServletResponse response, Authentication authentication) {
        limits.check("change", request.getRemoteAddr(), active.email(), 60, 10);
        identities.changePassword(active.id(), active.generation(), body.currentPassword(), body.newPassword());
        logout(request, response, authentication);
    }

    @GetMapping("/admin/teachers")
    List<Profile> teachers(@RequestParam(defaultValue = "0") long afterId,
                           @RequestParam(defaultValue = "") @Size(max = 160) String q,
                           @RequestParam(defaultValue = "") String status) {
        return store.teacherList(Math.max(afterId, 0), 25, q, status).stream().map(Profile::from).toList();
    }

    @PostMapping(path = "/admin/teachers", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    Profile invite(@Valid @RequestBody Invitation body, @AuthenticationPrincipal SessionIdentity admin,
                   HttpServletRequest request) {
        limits.check("invite", request.getRemoteAddr(), admin.email(), 150, 50);
        return Profile.from(identities.invite(admin.id(), body.name(), IdentityRules.email(body.email())));
    }

    @PostMapping("/admin/teachers/{id}/resend-invitation")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void resendInvite(@PathVariable long id, @AuthenticationPrincipal SessionIdentity admin,
                      HttpServletRequest request) {
        limits.check("invite-resend", request.getRemoteAddr(), admin.email(), 60, 20);
        identities.resendInvite(admin.id(), id);
    }

    @GetMapping("/admin/administrators")
    AdminDirectory administrators(@RequestParam(defaultValue = "0") long afterId,
                                  @AuthenticationPrincipal SessionIdentity admin) {
        Long owner = store.ownerId().orElse(null);
        return new AdminDirectory(owner, owner != null && owner == admin.id(),
                store.adminList(Math.max(afterId, 0), 25).stream().map(Profile::from).toList());
    }

    @PostMapping(path = "/admin/administrators", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    Profile inviteAdmin(@Valid @RequestBody AdminInvitation body, @AuthenticationPrincipal SessionIdentity admin,
                        HttpServletRequest request) {
        limits.check("invite-admin", request.getRemoteAddr(), admin.email(), 30, 15);
        return Profile.from(identities.inviteAdmin(admin.id(), body.name(), IdentityRules.email(body.email()),
                body.temporaryPassword()));
    }

    @PostMapping(path = "/admin/administrators/{id}/resend-invitation", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    void resendAdminInvite(@PathVariable long id, @Valid @RequestBody AdminResend body,
                           @AuthenticationPrincipal SessionIdentity admin, HttpServletRequest request) {
        limits.check("resend-admin", request.getRemoteAddr(), admin.email(), 30, 15);
        identities.resendAdminInvite(admin.id(), id, body.temporaryPassword());
    }

    @PostMapping("/admin/administrators/{id}/remove")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeAdmin(@PathVariable long id, @AuthenticationPrincipal SessionIdentity admin) {
        identities.removeAdmin(admin.id(), id);
    }

    @PostMapping("/admin/administrators/{id}/enable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void enableAdmin(@PathVariable long id, @AuthenticationPrincipal SessionIdentity admin) {
        identities.enableAdmin(admin.id(), id);
    }

    @DeleteMapping("/admin/administrators/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteAdmin(@PathVariable long id, @AuthenticationPrincipal SessionIdentity admin) {
        identities.deleteAdmin(admin.id(), id);
    }

    @GetMapping("/admin/administrators/{id}/profile")
    IdentityStore.ContactProfile administratorProfile(@PathVariable long id, @AuthenticationPrincipal SessionIdentity admin) {
        return identities.administratorProfile(admin.id(), id);
    }

    @PutMapping("/admin/administrators/{id}/profile")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void editAdministrator(@PathVariable long id, @AuthenticationPrincipal SessionIdentity admin,
                           @Valid @RequestBody ManagedProfile profile) {
        identities.editAdministrator(admin.id(), id, profile.name(), profile.phone(), profile.phoneCountry(),
                profile.contactEmail());
    }

    @PostMapping("/admin/administrators/{id}/transfer-ownership")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void transferOwnership(@PathVariable long id, @AuthenticationPrincipal SessionIdentity admin,
                           @Valid @RequestBody OwnershipTransfer body, HttpServletRequest request) {
        limits.check("transfer-admin-ownership", request.getRemoteAddr(), admin.email(), 30, 10);
        identities.transferOwner(admin.id(), id, body.currentPassword());
    }

    record ManagedProfile(@jakarta.validation.constraints.NotBlank @Size(max=120) String name,
                          @Size(max=32) String phone,
                          @jakarta.validation.constraints.Pattern(regexp="[A-Z]{2}|") String phoneCountry,
                          @Email @jakarta.validation.constraints.Pattern(regexp=IdentityRules.DOTTED_EMAIL)
                          @Size(max=254) String contactEmail) {}

    @GetMapping("/admin/users/{id}/profile")
    IdentityStore.ContactProfile managedProfile(@PathVariable long id) {
        return store.managedProfile(id).orElseThrow(IdentityService::missingManagedAccount);
    }

    @PutMapping("/admin/users/{id}/profile")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void editManagedProfile(@PathVariable long id, @AuthenticationPrincipal SessionIdentity admin,
                            @Valid @RequestBody ManagedProfile profile) {
        identities.editManagedProfile(admin.id(), id, profile.name(), profile.phone(), profile.phoneCountry(),
                profile.contactEmail());
    }

    @GetMapping("/admin/users/{id}/audit")
    List<IdentityStore.AuditEntry> accountAudit(@PathVariable long id) {
        return store.accountAudit(id);
    }

    @PostMapping("/admin/users/{id}/enable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void enable(@PathVariable long id, @AuthenticationPrincipal SessionIdentity admin) {
        identities.enable(admin.id(), id);
    }

    @DeleteMapping("/admin/users/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteAccount(@PathVariable long id, @AuthenticationPrincipal SessionIdentity admin) {
        identities.deleteAccount(admin.id(), id);
    }

    @PostMapping({"/admin/users/{id}/deactivate", "/admin/users/{id}/disable"})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deactivate(@PathVariable long id, @AuthenticationPrincipal SessionIdentity admin) {
        identities.deactivate(admin.id(), id);
    }
}

@RestControllerAdvice(assignableTypes = {IdentityController.class, ProfileController.class})
class IdentityErrors {
    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail invalidFields(MethodArgumentNotValidException failure) {
        if (failure.getBindingResult().hasFieldErrors("contactEmail")) {
            return problem(new IdentityProblem(HttpStatus.BAD_REQUEST, "INVALID_PROFILE_EMAIL",
                    "Enter a valid contact email with a dotted domain, such as name@example.com."));
        }
        if (failure.getBindingResult().getFieldErrors("email").stream()
                .anyMatch(error -> "Pattern".equals(error.getCode()))) {
            return problem(new IdentityProblem(HttpStatus.BAD_REQUEST,"INVALID_EMAIL",
                    "Enter a valid email with a dotted domain, such as name@example.com."));
        }
        if (failure.getBindingResult().hasFieldErrors("phone")
                || failure.getBindingResult().hasFieldErrors("phoneCountry")) {
            return problem(new IdentityProblem(HttpStatus.BAD_REQUEST, "INVALID_PROFILE_PHONE",
                    "Enter a valid phone number for the selected country."));
        }
        return invalidInput();
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ProblemDetail invalidInput() {
        // Do not surface or log rejected field values: identity requests may contain a password or a token.
        return problem(new IdentityProblem(HttpStatus.BAD_REQUEST, "INVALID_INPUT",
                "Check the information you entered and try again."));
    }

    @ExceptionHandler(IdentityProblem.class)
    ProblemDetail problem(IdentityProblem failure) {
        var details = ProblemDetail.forStatusAndDetail(failure.status(), failure.getMessage());
        details.setProperty("code", failure.code());
        return details;
    }
}
