# AI Buddy progress

Last reviewed: 2026-12-09. This is the handoff file for a fresh session.

**Resume point: Phase 7 core is ready for local review.** The updated frontend and API are running with MySQL V13. See [Phase 7 handoff and evidence](docs/build/PHASE_7_COMMUNITY.md) and the [Phases 3–6 open acceptance items](docs/build/PHASES_3_6_HANDOFF.md). Payments were explicitly excluded. External AI and external email are not enabled. Phase 8 and deployment are not approved.

## Where to start in a new session

1. Read [AGENTS.md](AGENTS.md) and [CODEX_START_HERE.md](CODEX_START_HERE.md) for project rules and approval gates. Use the [original implementation guide](docs/reference/04_AI_Buddy_Codex_Guide.pdf) and [build plan](docs/build/PLANS.md) for phase scope.
2. Check the [screen register](docs/reference/SCREEN_REGISTER.csv) and [coverage tracker](docs/build/COVERAGE.md) before claiming a route is implemented. The [page book](docs/reference/01_AI_Buddy_All_Pages.pdf) governs visuals; pages 12, 48 and 90 are the approved Student, Teacher and Admin dashboards. The [flow diagrams](docs/reference/02_AI_Buddy_User_Flows.pdf) and [architecture](docs/reference/03_AI_Buddy_Architecture.pdf) govern behavior and boundaries.
3. Use [README.md](README.md) for setup, [OpenAPI](docs/build/openapi.yaml) for implemented API contracts, [schema](docs/build/SCHEMA.md) for migrations, and [decisions](docs/build/DECISIONS.md) for implementation tradeoffs. Evidence files below record observed tests rather than assumed status.

### Record every change before handing off

- Append a dated activity entry after any code, configuration, documentation, database, or local runtime change. Record what changed, affected files or services, checks run and observed results, and any failures or work left undone. Link detailed test evidence in [docs/build](docs/build/) when available; do not paste raw logs that may contain secrets, tokens, or personal data.
- Update the resume point, phase ledger, and runtime state when they change. Include the next authorized step and any approval gate. Distinguish earlier passing tests from checks run in the current session.

Keep AI Buddy browser-only, using the supplied logo, React/TypeScript/Vite, Java 21/Spring Boot and MySQL/Flyway. Keep free enrollment as the default, payments off, and server authorization authoritative. No mobile app, batches, marketing site, production credentials, provisioning, push, or deployment without the applicable approval.

## Phase ledger

| Phase | Status | Evidence or next gate |
| --- | --- | --- |
| 0 · Foundation | Complete; reverified | [Phase 0 evidence](docs/build/PHASE_0_EVIDENCE.md); re-ran two MySQL integration tests, frontend lint/typecheck, four frontend tests, and production build before Phase 1 changes. |
| 1 · Identity and roles | Complete locally | [Phase 1 evidence](docs/build/PHASE_1_EVIDENCE.md): 8 backend integration, 8 frontend unit, and 2 browser tests passed. Teacher invitation creates an identity, not a course assignment. |
| 2 · UI shell, courses and enrollment | Complete locally | [Phase 2 evidence](docs/build/PHASE_2_EVIDENCE.md): 11 backend integration tests, 8 frontend unit tests, 6 browser tests; 3 dashboard checks passed again after spacing correction. |
| 3 · Lessons and media | Core built; acceptance open | Private upload, conditional publication, media worker and signed playback. Complete browser-to-worker-to-playback scenario still needs verification. |
| 4 · Zoom and recordings | Core built; provider acceptance open | Manual scheduling, scoped links and recordings; signed Zoom inbox and fetch jobs. Real provider, missed-event reconciliation and schedule edits/cancel remain open. |
| 5 · Attendance | Core verified locally; coverage open | XLSX preview, exclusion, atomic publication, corrections, RabbitMQ/Redis and authorized SSE tested. Arbitrary column mapping and correction attachments remain open. |
| 6 · Assessments and academic records | Core verified locally; coverage open | Timed quiz, PDF submission and release, raw gradebook/CSV, certificate policy and lifecycle. Rubrics, approved weighted grades and broader reporting remain open. |
| 7 · Communication and AI | Core implemented; local review | Course forums, messaging, notifications, published-source Q&A and general Help with explicit handoff to assigned teachers. External AI and attachment coverage remain open. Payments excluded. |
| 8 · Integration and hardening | Pending | Full coverage and release checks. |
| 9 · Staging and deployment | Not approved | No deployment or production provisioning. |

## What works now

- **Foundation:** Local Compose runs MySQL, Redis, RabbitMQ, SeaweedFS, Mailpit, and the optional media worker. V1–V11 migrations are applied. Private object storage backs video/PDF workflows; the `attendance-events` API profile dispatches the attendance outbox through RabbitMQ and Redis.
- **Identity:** Public student signup and email verification/resend; login/logout; recovery and password reset; signed-in password change; admin-issued teacher invitation, resend/activation and deactivation; one-time interactive admin bootstrap. No default accounts or passwords exist.
- **Courses and workspaces:** Real role dashboards; admin creates, edits, publishes and archives courses, assigns/revokes teachers, and reviews or revokes existing student enrollment. An active verified student can self-enroll for free in a published open course. Teachers can view currently assigned courses and their active rosters; unrelated course IDs are denied by the server.
- **Security:** Spring Security uses MySQL-backed same-origin sessions, CSRF checks, login session-ID rotation, and BCrypt. Password changes/resets and deactivation invalidate existing sessions. Email links are purpose-specific, hashed at rest, expiring and single-use. Local email goes only to Mailpit.
- **Learning workflows:** Lessons and recordings, course-scoped lecture scheduling, attendance review/corrections, timed quizzes, assignment grading, gradebook/CSV and certificate policy/issuance are present. Read the phase ledger before claiming full acceptance.
- **Community and Help:** Course discussions, moderation, scoped teacher–student messages, in-app notifications, local Help, course Q&A and explicit teacher handoff are present. General questions outside the local FAQ require an approved AI provider.
- **Not implemented or verified:** See the phase gaps above. Payments, persistent “Remember me,” and Phase 8+ work are not implemented. Privacy and terms are local placeholders. Live Zoom, hosted CI, real AI, production HTTPS cookies and external mail delivery have not been verified.

## Run locally on Windows

Start Docker Desktop if needed. From the workspace root, use the existing local `.env`; run `.\infra\initialize-local.ps1` only if it is missing. Never copy credentials into this tracker. Start Compose:

```powershell
docker --context desktop-linux compose --env-file .env -f infra/compose.dev.yml up -d --wait --wait-timeout 120
```

Backend, from [backend](backend/), after building the jar:

```powershell
java -jar target/lms-0.1.0-SNAPSHOT.jar --spring.profiles.active=local,attendance-events
```

Frontend, from [frontend](frontend/). Use Node 24; this Windows workspace already has an ignored local runtime. To serve the existing build without changing source or rebuilding:

```powershell
$env:PATH = (Resolve-Path '../.local/node-v24.16.0-win-x64').Path + ';' + $env:PATH
npm.cmd run preview -- --port 5173
```

- Sign-in: <http://127.0.0.1:5173/login>; student signup: <http://127.0.0.1:5173/register>.
- Public catalog: <http://127.0.0.1:5173/courses>. It is empty until a local administrator publishes a course; no test course is seeded.
- Mailpit: <http://127.0.0.1:8025>; use a fictional email such as a unique address under `example.invalid`.
- Backend readiness: <http://127.0.0.1:8080/actuator/health/readiness>; frontend proxy check: <http://127.0.0.1:5173/health>.
- Admin setup is optional and local only. If needed, follow the interactive bootstrap command in [README.md](README.md); do not create or reset admin accounts as part of a routine status check.

Processes and Docker containers are machine-local. A new chat or reboot should recheck the URLs and Compose status before assuming they are still running.

## Activity log

### 2026-12-09 — Phase 7 source, verification, and GitHub handoff

- Added the [community and assistant backend](backend/src/main/java/com/aibuddy/lms/community/), [V13](backend/src/main/resources/db/migration/V13__course_community_and_help.sql), and teacher/student [community UI](frontend/src/courses/CommunityPages.tsx). General Help can be used without course selection; an unsatisfied learner chooses a current course and consents before the question, answer and note go to its active assigned teachers. All intended recipients receive an in-app notice; retry does not duplicate the handoff.
- Verified 15 backend integration tests, 8 frontend tests, lint/typecheck/build, and the consent flow at both desktop viewports. The local app is running with V13. No payment or external provider was enabled. See [Phase 7 evidence](docs/build/PHASE_7_COMMUNITY.md).
- Configured origin and pushed [source commit a642b91](https://github.com/Sanskar-dwivedi325/AI-BUDDY/commit/a642b91c5e298e94163ba3e62ff0954ca5a20252) to `main`. Verified GitHub returned the matching commit. The staged scan covered 119 paths; local environment, credentials, reference PDFs, generated binaries and test output were excluded. Hosted CI has not been verified.
- Next authorized action: review the local Phase 7 workflows or address review findings. Do not start Phase 8, enable payments, or deploy without separate approval.

### 2026-12-09 — Phase 7 approved (no payments)

- Approved scope includes general Help inside the study assistant and explicit escalation to assigned teachers with notifications. No payment implementation or deployment approved.
- Git checkout has no commits and no remote. The user requested a local commit and publishing to GitHub; publishing requires the intended repository's URL. Do not stage secrets or raw runtime/test output.

### 2026-12-09 — student dashboard upcoming live lecture wired

- Replaced the fixed empty message with the next eligible lecture from the signed-in student's active enrollments in published courses. Cancelled, ended, and expired slots are excluded; the card links to the course lecture list without exposing join or host URLs.
- The targeted MySQL integration test covered an eligible lecture, expired and cancelled fixtures, and an unenrolled student. Lint, type check, 8 frontend tests and build passed. A read-only local check found two eligible slots for C-303. The restarted API reported readiness UP and the updated dashboard bundle was served. No schema, account, or lecture data changes. Phase 7 remains paused.

### 2026-12-09 — assigned teachers can delete lessons

- Added **Delete lesson → Confirm delete lesson** on the [teacher lesson page](frontend/src/courses/LessonPages.tsx). The teacher-only DELETE endpoint uses [V12](backend/src/main/resources/db/migration/V12__lesson_soft_deletion.sql) to retain the lesson, media and historical progress while hiding the lesson, canceling queued uploads, and blocking new playback grants. Existing grants expire on their original short TTL.
- Verified a clean MySQL migration through V12 and the local upgrade. All **14 backend integration tests** and **8 frontend unit tests** passed, with lint/typecheck/build. Tests covered wrong-role and unassigned course denial, removal of a published lesson from lists and current completion, and history retention.
- Updated the running API on **8080** and verified the lesson route on **5173** serves the rebuilt frontend with readiness **UP**. Read-only MySQL inspection confirmed the user's pictured lesson still exists and was not removed. Phase 7 was not started.

### 2026-12-09 — preview verified and left running for review

- Reused the running frontend (5173), API (8080), and media worker; no services were restarted. MySQL, Redis, RabbitMQ, SeaweedFS, and Mailpit reported healthy. Sign-in and the public catalog returned HTTP 200, proxied readiness returned UP, and all three role dashboard APIs rejected anonymous access with HTTP 401.
- The public catalog returned no published courses. To review course workflows, use the existing local admin to publish a free test course and assign a teacher, then enroll a verified student. No accounts or courses were added for this check. No application code changed; Phase 7 remains paused.

### 2026-12-09 — Phases 3–6 core implementation and local verification

- Added the [lesson/media](backend/src/main/java/com/aibuddy/lms/media/), [live lecture/recording](backend/src/main/java/com/aibuddy/lms/live/), [attendance](backend/src/main/java/com/aibuddy/lms/attendance/), and [academic records](backend/src/main/java/com/aibuddy/lms/assessment/) modules, V4–V11, and their course UI. Updated the API inventory, schema, coverage, decisions, and setup instructions.
- [Verification log](docs/build/PHASES_3_6_EVIDENCE.md): 14 backend integration tests and 8 frontend unit tests passed; the targeted authorized SSE test passed after shutdown hardening. Captured lesson, live lecture, attendance and quiz examples at both viewports. Media image built, ClamAV and FFmpeg passed on a synthetic clip, and the local worker started without published ports.
- Recovered from the initial reserved-word V6 failure by clearing only its failed migration metadata row after confirming the two partial tables were empty; retried V6 and reached V11. Successful history and business records were not removed. Clean V1–V11 also passed in a disposable database.
- Left the local app at <http://127.0.0.1:5173/login>, API port **8080**, and the media worker running. API readiness returned `UP`; no courses were seeded in the local development database.
- Next authorized step: validate the full private media workflow, obtain approved Zoom sandbox credentials for live verification, and finish the remaining guide coverage listed in the handoff. Do not start Phase 7, provision production resources, push or deploy.

### 2026-12-09 — Phases 3–6 approved

- Re-read the implementation guide. Keep course authorization shared, implement each phase in order, and do not use local integration results to claim provider or staging verification.

### 2026-12-09 — account security navigation corrected

- Moved the signed-in password-change form from the public layout into the [workspace](frontend/src/identity/Workspace.tsx) and marked Settings as current in the [workspace sidebar](frontend/src/courses/WorkspaceShell.tsx). Public sign-in and post-password-change reauthentication are unchanged. No backend or credential changes.
- Added an [Account security browser assertion](frontend/e2e/dashboard-visual.spec.ts). Lint, typecheck, 8 frontend unit tests and production build passed. The standalone test runner could not start a second Vite preview while the local site was running; the equivalent headless Edge check against the running site passed, including unauthenticated redirect. Verified port 5173 serves the updated bundle and API readiness is UP.

### 2026-12-09 — first local admin created; site running

- The packaged non-web bootstrap initially tried to instantiate the web identity controller without its security beans. Restricted [IdentityController](backend/src/main/java/com/aibuddy/lms/identity/IdentityController.java) to web contexts. The backend JAR rebuilt successfully and the documented interactive bootstrap then completed.
- Provisioned the first local admin, `admin@ai-buddy.example.invalid`, at the user's request. The generated login password was provided in chat only, not written to the repo or tracker. If needed, use the app's password recovery with the [local Mailpit inbox](http://127.0.0.1:8025/); do not repeat bootstrap.
- Left the frontend at <http://127.0.0.1:5173/login> and API on port **8080**. Verified proxied readiness, active ADMIN login, dashboard UI/API response, and logout. The full regression suite was not rerun. Phase 3 was not started.

### 2026-12-09 — Phase 2 implemented and verified

- Implemented the [course module](backend/src/main/java/com/aibuddy/lms/course/), [workspace and course pages](frontend/src/courses/), and [V3 migration](backend/src/main/resources/db/migration/V3__courses_and_enrollment.sql). Updated [API contract](docs/build/openapi.yaml), [schema](docs/build/SCHEMA.md), [coverage](docs/build/COVERAGE.md), [README.md](README.md), and the browser checks in [CI](.github/workflows/ci.yml).
- [Phase 2 verification and dashboard screenshots](docs/build/PHASE_2_EVIDENCE.md): MySQL upgrade and clean migration passed; 11 backend integration and 8 frontend unit tests passed; 6 headless Edge tests passed, including registration and free enrollment on a disposable database; targeted visual tests passed again after spacing adjustments. Local V3 verification showed **zero courses**; the isolated test container was stopped. No app ports were left open.
- Next authorized step: review or locally preview Phase 2. Do not implement lessons or media without separate Phase 3 approval. No production work or deployment was performed.

### 2026-12-09 — local app stopped; handoff updated

- Stopped the frontend and backend and verified ports **5173** and **8080** were no longer listening. Left the Docker services and their data untouched; Mailpit readiness still returned HTTP 200 after shutdown. Recheck runtime state in a new session before assuming services are up.
- Verified earlier that the local MySQL schema `ai_buddy` was reachable on **127.0.0.1:3307**, with **9 tables**, **3 active student accounts** and **1 pending student account**. In Workbench, connect on **3307**, not the default **3306**. This inspection made no database changes.
- Updated only this tracker. No code changes or test reruns. Next authorized step: use this handoff to resume Phase 1 support; restart the app or start Phase 2 only when requested.

### 2026-12-09 — Phase 1 browser smoke test

- Started the existing Phase 1 frontend build on port **5173** and packaged Spring Boot API on port **8080**. MySQL, Redis, RabbitMQ, SeaweedFS and Mailpit were healthy. Direct and proxied API readiness returned HTTP 200 / `UP`.
- Headless Edge smoke-tested those same live URLs: readiness from the UI; signup → Mailpit verification → sign-in → admin access denied → logout; password reset via Mailpit → sign-in with the replacement password → logout. All passed. One fictional student was created locally. No local admin account was provisioned or changed.
- The full integration and browser suite totals below are from Phase 1 completion, not this quick rerun. No application, infrastructure, or test source files were changed; only this tracker was updated.

## Verification and known gaps

- Phase 0 recheck: **2** backend integration tests and **4** frontend tests passed before Phase 1 changes, plus lint, typecheck and build. See [Phase 0 evidence](docs/build/PHASE_0_EVIDENCE.md).
- Phase 1 completion: **8** backend integration tests, **8** frontend tests, **2** Playwright tests, lint, typecheck and build passed. Browser registration used real local verification mail and checked a denied admin route and logout. Sign-in and registration were compared to the PDF at **1600×1000** and **1440×900**. See [Phase 1 evidence and screenshots](docs/build/PHASE_1_EVIDENCE.md).
- To repeat backend checks, set `SPRING_PROFILES_ACTIVE=local` and run `.\mvnw.cmd verify` from [backend](backend/). On this Windows host, Testcontainers used `DOCKER_HOST=npipe:////./pipe/dockerDesktopLinuxEngine`. To repeat the browser suite, set `PLAYWRIGHT_CHANNEL=msedge` and run `npm.cmd run test:e2e` from [frontend](frontend/) after building both apps. The suite uses separate ports (**4175** and **8081**) and creates a fictional local student.
- Flyway still warns about its bundled module's MySQL 8.4 verification range. Clean migration and upgrade to V3 passed on MySQL 8.4.9. Recheck before staging. Phase 2 cross-course tests passed; later media ownership is not part of that result.
