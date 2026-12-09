# Phases 3–6 — local verification (2026-12-09)

See the [implementation handoff](PHASES_3_6_HANDOFF.md) for endpoints, configuration, and open acceptance criteria.

| Check | Observed result |
| --- | --- |
| Backend Maven Wrapper `verify` | **14 integration tests passed, zero skipped**. Local development schema upgraded to V11; a separate MySQL 8.4.9 container also migrated cleanly through V11. |
| Private media | A limited, signed PUT uploaded an isolated fixture to SeaweedFS; anonymous GET denied; metadata-checked completion queued exactly once; a queued draft could not publish. This did **not** publish or play an end-to-end clip. |
| Native worker | Docker image built, and a disposable container loaded current ClamAV signatures, scanned a synthetic MP4, transcoded it and created a JPEG poster. The local worker subsequently started with no public ports and validated the V11 schema. This verifies the tools and startup, not the full browser upload → transcode → publish → playback flow. |
| Lectures and Zoom | Manual scheduling, scoped attendee URL, unauthorized host URL denial, and recording draft visibility passed. Synthetic signed webhook accepted; expired and bad signatures rejected; repeated event deduplicated. No real Zoom account, meeting, or recording was used. |
| Attendance | Real generated XLSX staged with no published changes; flagged row prevented publication; exclusion and version check enforced; publish idempotent; missing student unchanged; reviewed correction applied only to its owner. A separate targeted integration rerun verified a signed-in client receives the attendance SSE refresh through the transactional outbox, RabbitMQ and Redis. A shutdown listener then closed streams before graceful shutdown; the targeted test passed again without a forced test process exit. |
| Assessments | Answer key stayed private, server scored and finalized exactly once, attempt cap enforced; real test PDF submitted privately; draft feedback hidden, released score shown, scoped gradebook computed; certificate required policy/eligibility, issued a private PDF, verified publicly without student name, and revoked. A published lesson was seeded in the disposable database for the certificate eligibility test, not counted as video-worker evidence. |
| Frontend | Lint, TypeScript check, **8 frontend unit tests**, and Vite production build passed. |
| Browser | Headless Edge checked four representative screens at 1600×1000 and 1440×900 with test-only responses; no browser sessions/accounts or application records were changed. |
| Local preview | Frontend served on port 5173; switched only the local Spring Boot API to the verified V11 build with `local,attendance-events`. Proxied readiness returned `UP`; public catalog and certificate route loaded. |

The first V6 migration failed because MySQL reserves `row_number`. Verified the first two V6 tables were empty and removed **only** the failed Flyway history row in localhost development, then retried the corrected non-destructive migration. V1–V5 successful history and business records were unchanged. Upload expiry was also corrected to use the database clock after a test exposed a JDBC time-zone mismatch. The existing Flyway MySQL 8.4 verification-range warning remains; real migration tests passed.

## Reference comparisons

Compared representative [screen-book pages](../reference/01_AI_Buddy_All_Pages.pdf), using the existing role shell and Course pages:

| Area | 1600×1000 | 1440×900 |
| --- | --- | --- |
| Edit and upload video, p. 53/55 | [Capture](../../.local/phases36-visual/p53-upload-1600x1000.png) | [Capture](../../.local/phases36-visual/p53-upload-1440x900.png) |
| Schedule lecture, p. 57 | [Capture](../../.local/phases36-visual/p57-live-schedule-1600x1000.png) | [Capture](../../.local/phases36-visual/p57-live-schedule-1440x900.png) |
| Review attendance, p. 67 | [Capture](../../.local/phases36-visual/p67-attendance-review-1600x1000.png) | [Capture](../../.local/phases36-visual/p67-attendance-review-1440x900.png) |
| Quiz attempt, p. 32 | [Capture](../../.local/phases36-visual/p32-quiz-attempt-1600x1000.png) | [Capture](../../.local/phases36-visual/p32-quiz-attempt-1440x900.png) |

Visual review found intentional structural differences: the upload/edit steps share a screen; scheduling and lecture cards share a page; attendance uses fixed headings and inline exclusions; quiz prompts appear together without the reference question navigator. These are representative screenshots, not parity for every page. No staging, hosted CI, production credentials, or deployment was used.
