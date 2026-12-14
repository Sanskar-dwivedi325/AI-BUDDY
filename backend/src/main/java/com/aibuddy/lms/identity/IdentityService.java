package com.aibuddy.lms.identity;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Objects;
import java.util.function.Supplier;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.aibuddy.lms.identity.IdentityStore.Purpose;
import static com.aibuddy.lms.identity.IdentityStore.Role;
import static com.aibuddy.lms.identity.IdentityStore.Status;
import static com.aibuddy.lms.identity.IdentityStore.Account;

@Service
class IdentityService {
    record IdentityEmail(String recipient, Purpose purpose, String rawToken) {}
    record SignedIn(Account account, String displacedDevice) {}
    record AdminInvitationEmail(String recipient, String rawToken, String temporaryPassword) {
        @Override
        public String toString() {
            return "AdminInvitationEmail[redacted]";
        }
    }

    private final IdentityStore store;
    private final PasswordEncoder passwords;
    private final ApplicationEventPublisher events;
    private final SecureRandom random = new SecureRandom();
    private final String dummyHash;

    IdentityService(IdentityStore store, PasswordEncoder passwords, ApplicationEventPublisher events) {
        this.store = store;
        this.passwords = passwords;
        this.events = events;
        this.dummyHash = passwords.encode(randomToken());
    }

    @Transactional
    public void register(String name, String email, String password) {
        IdentityRules.checkPassword(password);
        Account account;
        try {
            account = store.create(name, email, passwords.encode(password), Role.STUDENT, Status.PENDING);
        } catch (DuplicateKeyException ignored) {
            return; // Same public response for an already registered address.
        }
        issue(account, Purpose.VERIFY);
    }

    @Transactional
    public void resendVerification(String email) {
        store.lockByEmail(email).filter(account -> account.role() == Role.STUDENT && account.status() == Status.PENDING)
                .ifPresent(account -> issue(account, Purpose.VERIFY));
    }

    @Transactional
    public void verify(String token) {
        Account account = consume(token, Purpose.VERIFY, Status.PENDING, Role.STUDENT);
        store.activate(account.id(), null);
        store.audit(account.id(), account.id(), "STUDENT_VERIFIED");
    }

    @Transactional
    public Account invite(long adminId, String name, String email) {
        Account account;
        try {
            account = store.create(name, email, null, Role.TEACHER, Status.PENDING);
        } catch (DuplicateKeyException ex) {
            throw new IdentityProblem(HttpStatus.CONFLICT, "EMAIL_IN_USE", "An account already uses this email.");
        }
        issue(account, Purpose.INVITE);
        store.audit(adminId, account.id(), "TEACHER_INVITED");
        return account;
    }

    @Transactional
    public void resendInvite(long adminId, long id) {
        Account account = store.lockById(id)
                .filter(user -> user.role() == Role.TEACHER && user.status() == Status.PENDING)
                .orElseThrow(() -> new IdentityProblem(HttpStatus.NOT_FOUND, "INVITATION_NOT_FOUND",
                        "No pending invitation for that teacher."));
        issue(account, Purpose.INVITE);
        store.audit(adminId, id, "TEACHER_REINVITED");
    }

    @Transactional
    public void activateTeacher(String token, String password) {
        IdentityRules.checkPassword(password);
        Account account = consume(token, Purpose.INVITE, Status.PENDING, Role.TEACHER);
        store.activate(account.id(), passwords.encode(password));
        store.audit(account.id(), account.id(), "TEACHER_ACTIVATED");
    }

    @Transactional
    public Account inviteAdmin(long issuer, String name, String email, String temporary) {
        requireActiveAdmin(issuer);
        IdentityRules.checkPassword(temporary);
        Account account;
        try {
            account = store.create(name, email, passwords.encode(temporary), Role.ADMIN, Status.PENDING);
        } catch (DuplicateKeyException ex) {
            throw new IdentityProblem(HttpStatus.CONFLICT, "EMAIL_IN_USE", "An account already uses this email.");
        }
        issueAdminInvitation(account, temporary);
        store.audit(issuer, account.id(), "ADMIN_INVITED");
        return account;
    }

    @Transactional
    public void resendAdminInvite(long issuer, long id, String temporary) {
        requireActiveAdmin(issuer);
        IdentityRules.checkPassword(temporary);
        var account = store.lockById(id).filter(user -> user.role() == Role.ADMIN && user.status() == Status.PENDING)
                .orElseThrow(() -> new IdentityProblem(HttpStatus.NOT_FOUND, "INVITATION_NOT_FOUND",
                        "No pending invitation for that administrator."));
        store.replacePendingPassword(id, passwords.encode(temporary));
        issueAdminInvitation(account, temporary);
        store.audit(issuer, id, "ADMIN_REINVITED");
    }

    @Transactional
    public void activateAdmin(String token, String temporary, String replacement) {
        IdentityRules.checkPassword(replacement);
        Account account = consume(token, Purpose.INVITE, Status.PENDING, Role.ADMIN);
        if (!IdentityRules.fitsBcrypt(temporary) || !passwords.matches(temporary, account.passwordHash())) {
            throw new IdentityProblem(HttpStatus.BAD_REQUEST, "TEMPORARY_PASSWORD", "The temporary password is incorrect.");
        }
        if (passwords.matches(replacement, account.passwordHash())) {
            throw new IdentityProblem(HttpStatus.BAD_REQUEST, "REUSE_TEMPORARY_PASSWORD",
                    "Choose a different password for your account.");
        }
        store.activate(account.id(), passwords.encode(replacement));
        store.audit(account.id(), account.id(), "ADMIN_ACTIVATED");
    }

    @Transactional
    public void removeAdmin(long issuer, long id) {
        long owner = store.lockOwnerId().orElse(0L);
        if (issuer != owner || id == owner) {
            throw new IdentityProblem(HttpStatus.FORBIDDEN, "OWNER_REQUIRED",
                    "Only the owner can remove another administrator. The owner cannot be removed.");
        }
        requireActiveAdmin(issuer);
        Account account = store.lockById(id).filter(user -> user.role() == Role.ADMIN)
                .orElseThrow(() -> new IdentityProblem(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND",
                        "No manageable administrator found."));
        if (account.status() != Status.DISABLED) {
            store.disable(id);
            store.audit(issuer, id, "ADMIN_REMOVED");
        }
    }

    private void requireActiveAdmin(long id) {
        if (store.lockById(id).filter(user -> user.role() == Role.ADMIN && user.status() == Status.ACTIVE).isEmpty()) {
            throw new IdentityProblem(HttpStatus.FORBIDDEN, "ADMIN_REQUIRED", "An active administrator is required.");
        }
    }

    @Transactional
    public SignedIn signIn(String email, String password, String oldSession, String device, Supplier<String> newSession) {
        Account account = store.findByEmail(email).orElse(null);
        String hash = account == null || account.passwordHash() == null ? dummyHash : account.passwordHash();
        boolean matches = IdentityRules.fitsBcrypt(password) && passwords.matches(password, hash);
        if (!matches || account == null || account.status() != Status.ACTIVE) {
            throw invalidLogin();
        }
        var locked = store.lockById(account.id())
                .filter(current -> current.status() == Status.ACTIVE && Objects.equals(current.passwordHash(), account.passwordHash()))
                .orElseThrow(IdentityService::invalidLogin);
        String displaced = store.previousDevice(locked.id(), oldSession).orElse(null);
        store.assignLoginSession(locked.id(), newSession.get(), device);
        return new SignedIn(store.lockById(locked.id()).orElseThrow(), displaced);
    }

    private static IdentityProblem invalidLogin() {
        return new IdentityProblem(HttpStatus.UNAUTHORIZED, "INVALID_LOGIN",
                "The credentials are invalid or the account is not active.");
    }

    @Transactional
    public void requestReset(String email) {
        store.lockByEmail(email).filter(account -> account.status() == Status.ACTIVE)
                .ifPresent(account -> issue(account, Purpose.RESET));
    }

    @Transactional
    public void resetPassword(String token, String password) {
        IdentityRules.checkPassword(password);
        Account account = consume(token, Purpose.RESET, Status.ACTIVE, null);
        store.updatePassword(account.id(), passwords.encode(password));
        store.audit(account.id(), account.id(), "PASSWORD_RESET");
    }

    @Transactional
    public void changePassword(long id, long authVersion, String current, String replacement) {
        IdentityRules.checkPassword(replacement);
        Account account = store.lockById(id)
                .filter(user -> user.authVersion() == authVersion && user.status() == Status.ACTIVE)
                .orElseThrow(() -> new IdentityProblem(HttpStatus.UNAUTHORIZED, "SESSION_REVOKED", "Sign in again."));
        if (!IdentityRules.fitsBcrypt(current) || !passwords.matches(current, account.passwordHash())) {
            throw new IdentityProblem(HttpStatus.BAD_REQUEST, "CURRENT_PASSWORD", "Current password is incorrect.");
        }
        store.updatePassword(id, passwords.encode(replacement));
        store.audit(id, id, "PASSWORD_CHANGED");
    }

    @Transactional
    public void deactivate(long adminId, long subjectId) {
        requireActiveAdmin(adminId);
        Account account = managedAccount(subjectId);
        if (account.status() != Status.DISABLED) {
            store.disable(subjectId);
            store.audit(adminId, subjectId, "ACCOUNT_DEACTIVATED");
        }
    }

    @Transactional
    public void enable(long admin, long subject) {
        requireActiveAdmin(admin);
        var account = managedAccount(subject);
        if (account.status() != Status.DISABLED) return;
        if (store.enable(subject) == Status.PENDING) {
            issue(account, account.role() == Role.TEACHER ? Purpose.INVITE : Purpose.VERIFY);
        }
        store.audit(admin, subject, "ACCOUNT_ENABLED");
    }

    @Transactional
    public void deleteAccount(long admin, long subject) {
        requireActiveAdmin(admin);
        managedAccount(subject);
        store.deleteAccount(subject);
        store.audit(admin, subject, "ACCOUNT_DELETED");
    }

    @Transactional
    public void editManagedProfile(long admin, long subject, String name, String phone, String email) {
        requireActiveAdmin(admin);
        managedAccount(subject);
        store.editManagedProfile(subject, name.strip(), optional(phone), optional(email));
        store.audit(admin, subject, "ACCOUNT_PROFILE_EDITED");
    }

    private static String optional(String field) {
        return field == null || field.isBlank() ? null : field.strip();
    }

    private Account managedAccount(long subject) {
        return store.lockById(subject).filter(user -> user.role() != Role.ADMIN)
                .orElseThrow(IdentityService::missingManagedAccount);
    }

    static IdentityProblem missingManagedAccount() {
        return new IdentityProblem(HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND", "No manageable account found.");
    }

    @Transactional
    public void bootstrap(String name, String email, String password) {
        IdentityRules.checkPassword(password);
        if (!store.claimBootstrap()) {
            throw new IdentityProblem(HttpStatus.CONFLICT, "BOOTSTRAP_COMPLETE", "Admin bootstrap already completed.");
        }
        Account admin = store.create(name, email, passwords.encode(password), Role.ADMIN, Status.ACTIVE);
        store.designateOwner(admin.id());
        store.audit(admin.id(), admin.id(), "ADMIN_BOOTSTRAPPED");
    }

    @Transactional
    public void transferOwner(String email, String currentPassword) {
        long ownerId = store.lockOwnerId().orElseThrow(() -> new IdentityProblem(HttpStatus.CONFLICT,
                "OWNER_NOT_FOUND", "Bootstrap the first administrator before transferring ownership."));
        Account current = store.lockById(ownerId).orElseThrow();
        if (!IdentityRules.fitsBcrypt(currentPassword) || !passwords.matches(currentPassword, current.passwordHash())) {
            throw new IdentityProblem(HttpStatus.FORBIDDEN, "CURRENT_PASSWORD", "Current owner password is incorrect.");
        }
        Account next = store.lockByEmail(email).filter(user -> user.role() == Role.ADMIN && user.status() == Status.ACTIVE)
                .orElseThrow(() -> new IdentityProblem(HttpStatus.BAD_REQUEST, "ADMIN_REQUIRED",
                        "The new owner must be an active administrator."));
        if (next.id() != ownerId) {
            store.designateOwner(next.id());
            store.audit(ownerId, next.id(), "ADMIN_OWNERSHIP_TRANSFERRED");
        }
    }

    private void issueAdminInvitation(Account account, String temporary) {
        String token = randomToken();
        store.replaceToken(account.id(), Purpose.INVITE, IdentityRules.hash(token));
        events.publishEvent(new AdminInvitationEmail(account.email(), token, temporary));
    }

    private void issue(Account account, Purpose purpose) {
        String token = randomToken();
        store.replaceToken(account.id(), purpose, IdentityRules.hash(token));
        events.publishEvent(new IdentityEmail(account.email(), purpose, token));
    }

    private String randomToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private Account consume(String token, Purpose purpose, Status status, Role role) {
        String digest = IdentityRules.hash(token);
        // All issuing/consuming operations lock the account before touching its token rows.
        Account account = store.tokenOwner(digest, purpose).flatMap(store::lockById)
                .filter(user -> user.status() == status && (role == null || user.role() == role))
                .orElseThrow(IdentityService::badLink);
        if (!store.consumeToken(account.id(), purpose, digest)) {
            throw badLink();
        }
        return account;
    }

    private static IdentityProblem badLink() {
        return new IdentityProblem(HttpStatus.BAD_REQUEST, "INVALID_LINK", "This link is invalid or expired.");
    }
}
