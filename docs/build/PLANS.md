# AI Buddy build plan

[Discovery instructions](../../CODEX_START_HERE.md) and the [implementation guide](../reference/04_AI_Buddy_Codex_Guide.pdf) define the gates. Phase 0 was approved; the later phases are not approved by that decision.

| Phase | Outcome to demonstrate before proceeding |
| --- | --- |
| 0 — Foundation | Reproducible frontend/backend builds, local dependency health, MySQL migration on clean startup, and CI checks. |
| 1 — Identity | Student registration and verification, admin-provisioned teacher activation, session security and revocation, account recovery, and server-enforced roles. |
| 2 — Courses and shell | Screenshot comparison at 1600×1000 and 1440×900 for dashboards on pages 12, 48, and 90; accessible navigation; scoped course administration and idempotent free enrollment. |
| 3 — Lessons and media | Assigned-teacher upload and publish, private queued processing, authorized student playback and progress. |
| 4 — Live and recordings | Zoom scheduling/join/host isolation, verified events, recording reconciliation and manual fallback. |
| 5 — Attendance | Validate, map, resolve and preview XLSX; publish atomically with audit and authorized live refetch. |
| 6 — Assessments | Assignments, versioned submissions, timed quizzes, released grades, progress, reporting and certificates. |
| 7 — Engagement | Discussions, messages, notifications and course-grounded AI in separate milestones. Paid enrollment remains off unless separately approved. |
| 8 — Integration | Full suite, route coverage, accessibility, security, concurrency/load, migration and recovery evidence. |
| 9 — Staging and production | Approved staging checks with provider test accounts, restore, monitoring and rollback; separate approval for production. |

Capacity assumptions and acceptance targets (concurrent sessions, quiz autosaves, attendance import sizes, media throughput and recovery) are to be agreed before staging. Scale API and worker processes independently when measured demand justifies it; keep MySQL authoritative.
