# Phases 3–6 implementation handoff

## Operating modes

- The web API uses `local,attendance-events` to enable the RabbitMQ outbox dispatcher, Redis broadcast and authorized SSE. If the event connection is unavailable, attendance views still refetch the authorized endpoint every five seconds. Use the Compose MySQL, Redis, RabbitMQ, storage and Mailpit dependencies.
- The media worker is a separate **non-web** process running the same backend JAR with the `media-worker` profile. It needs an FFmpeg build with H.264/AAC support and a working ClamAV scanner with current signatures. A failed scan or transcode leaves the video unpublished. The [local worker overlay](../../infra/compose.worker.yml) uses the built backend JAR and runs neither the web API nor a public worker port. Build the backend in its default output directory before using that overlay.
- The local API creates a private SeaweedFS bucket lazily using the existing local storage credentials. Production buckets must be provisioned separately, with private access and approved CORS. No production resources were provisioned.
- Zoom's optional Server-to-Server OAuth adapter reads `AI_BUDDY_ZOOM_ACCOUNT_ID`, `AI_BUDDY_ZOOM_CLIENT_ID`, `AI_BUDDY_ZOOM_CLIENT_SECRET`, and `AI_BUDDY_ZOOM_WEBHOOK_SECRET` from secure environment configuration. Admin maps a teacher using the protected Zoom host API before provider scheduling. Without approved test credentials the manual schedule and upload path is available, but there is no verified live provider integration.

## Implemented route inventory (API prefix `/api/v1`)

The role prefix is enforced by Spring Security, and each operation rechecks the course relationship on the server. Values in braces are resource IDs. Mutations use the existing CSRF mechanism except the signed Zoom webhook. Invalid or unavailable resources return 404 to unauthorized course members. Stale changes and conflicting states return 409.

| Phase | API paths | Behavior |
| --- | --- | --- |
| 3 | `/{teacher,student}/courses/{course}/lessons`, `/{teacher,student}/courses/{course}/lessons/{id}` | Teacher drafts and published lessons vs. student published-only reads; teacher POST creates and PUT version-checks metadata. |
| 3 | `/teacher/courses/{course}/lessons/{id}/uploads`, `…/uploads/{upload}/complete`, `…/publish` | Short PUT grant, verified metadata, idempotent durable queueing, ready-only publish. |
| 3 | `DELETE /teacher/courses/{course}/lessons/{id}` | Assigned teacher only, with CSRF. Soft-removes a draft or published lesson (not a lecture recording), cancels pending uploads, and retains history. Deleted lessons no longer issue playback grants; existing signed URLs expire on their original short TTL. |
| 3 | `/{teacher,student}/courses/{course}/lessons/{id}/playback`, `/student/courses/{course}/lessons/{id}/progress` | Authorized three-minute video/poster grants; student-only position and monotonic completion. |
| 4 | `/{teacher,student,admin}/courses/{course}/live`, `/teacher/courses/{course}/live/{id}/host`, `/student/courses/{course}/live/{id}/join` | Scoped scheduling and listing; teacher gets provider host link, student gets only attendee URL within join window. |
| 4 | `/admin/teachers/{id}/zoom-host`, `/webhooks/zoom` | Admin host mapping. Raw-body HMAC verification, timestamp window, signed challenge, durable inbox and deduplication. |
| 4 | `/{teacher,student}/courses/{course}/live/{lecture}/recordings` | Manual recording drafts, shared private worker, and publish before student listing. The worker can fetch recordings after a verified provider event; automatic reconciliation for missing webhooks remains open. |
| 5 | `/{teacher,student,admin}/courses/{course}/live/{lecture}/attendance`, `…/attendance/events` | Published role-filtered records; optional SSE sends refresh only. |
| 5 | `/teacher/courses/{course}/live/{lecture}/attendance/imports`, `…/imports/{id}`, `…/rows/{row}/exclude`, `…/publish` | Single-sheet XLSX, exact ID/verified email, previous/proposed review, explicit exclusion, optimistic revision, atomic publication and durable event. |
| 5 | `/{teacher,student}/courses/{course}/live/{lecture}/attendance/corrections`, `…/corrections/{id}/decision` | Student requests on own record; teacher accepts/rejects a scoped request with note and concurrent-version checks. |
| 6 | `/{teacher,student}/courses/{course}/quizzes`, `/teacher/…/quizzes/{id}/publish`, `/student/…/quizzes/{id}/attempts`, `/student/…/attempts/{id}`, `…/answers`, `…/submit` | Draft editor, immutable publication, attempt limits, server deadline, save/score; answer key is not returned to students. |
| 6 | `/{teacher,student}/courses/{course}/assignments`, `/teacher/…/assignments/{id}/publish`, `…/submissions`, `…/submissions/{id}/download`, teacher `…/grade` and `…/release` | Validated private PDF submission versions, deadline, draft grades and explicit release. |
| 6 | `/student/courses/{course}/progress`, `/teacher/courses/{course}/gradebook` and `gradebook.csv` | Published lesson completion, raw coursework and quiz points, formula-safe paged CSV. |
| 6 | `/admin/courses/{course}/certificate-policy`, `/{admin,student}/courses/{course}/certificates`, `/admin/…/certificates/{id}/revoke`, `/student/certificates/{id}/download`, `/certificates/verify?id={id}` | Explicit admin policy and issue, private recipient PDF, and public verification without student name. Revocation blocks new download grants. |

## Pending requirements and review

- Media: the worker image, ClamAV scan, FFmpeg transcode/thumbnail commands, and local worker startup were verified. The complete browser upload → worker → publication → student playback acceptance scenario remains open. The durable media queue currently uses MySQL worker claims, not RabbitMQ. Supporting lesson resource uploads and operational object retention/reaping need follow-up.
- Zoom: test the institution's scopes, licensed host, host/attendee separation and cloud recording download against a real approved sandbox. Webhook-driven jobs retry with backoff; schedule edits, cancellations, and reconciliation after absent webhook are open.
- Attendance: current import accepts fixed, documented headings; arbitrary column mapping and correction evidence attachments are not wired. Local browser views have SSE plus polling, and the broker-backed authorized subscriber path passed locally. Production delivery and browser reconnect scenarios are not signed off.
- Assessments: PDF-only submissions, no assignment rubric editor or approved weighted final-grade formula. Gradebook and export show the separate raw points. The institution must explicitly choose certificate policy and configure a PDF font supporting the names it issues. No automatic certificate issuance.
- Later phases, external provision, and deployment were not authorized.
