# Schema

[V1](../../backend/src/main/resources/db/migration/V1__create_outbox_events.sql) owns the initial platform table. There are no user, course, or academic records in Phase 0.

- Flyway maintains the schema history separately.
- Outbox rows carry a stable event ID, event type, aggregate identifier, JSON payload, occurrence/scheduling timestamps, publication timestamp and retry count. An index supports looking up unpublished events that are due.
- Outbox events will be inserted in the same transaction as the corresponding business changes in later phases. Publication, retry and deduplication behavior are not implemented yet.

## Phase 1 — identity

[V2](../../backend/src/main/resources/db/migration/V2__identity_and_sessions.sql) adds a unique normalized-email account, explicit role/status, and an authorization generation. Passwords are BCrypt hashes. An account row is locked when issuing or consuming tokens or changing its access. Token rows carry only a SHA-256 digest, account, purpose and expiry; unique account/purpose prevents multiple outstanding valid links for the same action.

Spring Session JDBC persists session data and expiration. Each authenticated identity request rechecks the account's status and authorization generation; revocation does not depend on deleting all session rows before the next request. Mutating identity operations record actor/subject and event type in `identity_audit`, without copying credentials or tokens. A transactionally claimed singleton prevents repeat admin bootstrap. Rate-limit buckets use a shared database window and are pruned along with expired tokens.

## Phase 2 — courses and enrollment

[V3](../../backend/src/main/resources/db/migration/V3__courses_and_enrollment.sql) adds:

- `courses`: unique normalized course code, free-only enrollment flag, lifecycle state, bundled cover selector, optimistic version and creation time. Archive closes enrollment and retains the original row.
- `teacher_courses`: unique course/teacher relationship; assignment timestamps and nullable revocation timestamp. A pending teacher can be assigned, but does not get a session until activation.
- `enrollments`: unique course/student relationship, enrollment time and nullable revocation time. The course lock serializes repeat enrollment, closure and archive; the database also enforces uniqueness. A revoked student cannot self-enroll again. Admin restoration requires a published course and active student.
- `course_activity`: course actions with actor, optional subject, and timestamp. Assignment, enrollment, archive and audit changes commit together.

Public reads are published metadata only. Student workspace reads require an active enrollment in a published course. Teacher workspace and roster reads require a current assignment and a non-archived course. Role and account status are checked at the identity boundary; relationship scope is checked by course queries on each request.

## Phases 3–6

- **V4:** lessons, private upload/processing metadata and per-student completion. Video bytes stay outside MySQL.
- **V5 and V10:** lectures and teacher Zoom mappings, signed event inbox, and deduplicated recording fetch jobs. Provider tokens/host URLs are not persisted.
- **V6 and V11:** attendance imports, row-by-row preview/version snapshots, published records, and correction workflow. The same V11 migration adds private thumbnail references to media metadata.
- **V7:** published quiz questions, timed attempts, answer rows, assignments and separately released immutable submission versions.
- **V8:** recording lesson kind and lecture links, so a recording can reuse the guarded media pipeline without counting toward course lesson completion.
- **V9:** explicit certificate policy, protected document keys, per-course issuance uniqueness and revocation.

See [implementation handoff](PHASES_3_6_HANDOFF.md) for endpoint and configuration details.

**V12** adds the timestamp and actor for teacher lesson removal. Lesson, video, and progress records are retained; removed lessons are excluded from course discovery and current completion calculations. Issued certificates are not automatically revoked.

**V13** adds course discussions, replies, moderation reports, private messages, user notifications, assistant turns, and bounded community rate buckets. Full-text lesson lookup is used only after current course scope checks. Escalation binds a previously unscoped Help turn to the selected enrolled course and inserts messages, notifications and its delivery marker in one transaction.
