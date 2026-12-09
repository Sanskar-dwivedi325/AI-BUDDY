# Phase 2 — courses, enrollment and workspace verification

**Date:** 2026-12-09. Local checks only. User approved Phase 2; Phase 3 is not approved.

| Check | Observed result |
| --- | --- |
| Maven Wrapper `verify` with the local profile | **11 integration tests passed, no skips.** Verified local V2 → V3 upgrade, clean V1–V3 on disposable MySQL 8.4.9, and no new migrations on replay. |
| Course API cases in the integration suite | Public draft/archive isolation, duplicate course-code conflict, stale edit rejection, non-admin write denial, enrolled-student scope, CSRF rejection, closed enrollment, concurrent enrollment producing one row and one audit event, admin revoke/restore, teacher assignment and revocation, wrong-role and cross-course roster denial. |
| Frontend lint, typecheck, Vitest and Vite build | **8 unit tests passed.** Lint, strict typecheck and production build succeeded. |
| Playwright suite in headless Edge | **6 tests passed** using a temporary, loopback-only MySQL database and Mailpit; signup → email verification → free enrollment in the published fixture → access from My courses passed. Existing login/logout and wrong-role browser checks also passed. The temporary MySQL container was stopped afterward. |
| Final dashboard recapture in headless Edge | The initial 1440×900 layout clipped lower cards. Tightened desktop spacing for shorter viewports; **all 3 visual tests passed again**. The final 1440×900 captures show the lower cards without clipping, and the 1600×1000 layout remains unchanged. |
| Local Workbench database check | V1, V2 and V3 are recorded as successful. **Zero courses** in the local development database at handoff; no browser fixture course or browser test accounts were inserted into that database. |

## Visual review

Compared the student, teacher and admin shells to the [page book](../reference/01_AI_Buddy_All_Pages.pdf), pages **12, 48 and 90**, at **1600×1000** and **1440×900**. The visual tests use mock responses only for screenshot repeatability; the enrollment browser test and backend integration scenarios use actual API responses and MySQL.

The shared sidebar, role titles, search header, metric strip, two-column panels, supplied logo and bundled course art follow the reference structure. Some icons and illustrations differ. Lesson progress, live lecture/recording actions, attendance, notifications, and assessment cards are not operational; where represented, they are plainly empty or unavailable. Course search is scoped to the currently supported metadata. This is not a claim of pixel-identical reproduction or final-release accessibility validation.

| Reference | Final 1600×1000 | Final 1440×900 |
| --- | --- | --- |
| Student, p. 12 | [1600×1000 capture](../../.local/phase2-visual/dashboard-visual-captures--4a7fc--at-both-approved-viewports/page-12-1600x1000.png) | [1440×900 capture](../../.local/phase2-visual/dashboard-visual-captures--4a7fc--at-both-approved-viewports/page-12-1440x900.png) |
| Teacher, p. 48 | [1600×1000 capture](../../.local/phase2-visual/dashboard-visual-captures--39c4b--at-both-approved-viewports/page-48-1600x1000.png) | [1440×900 capture](../../.local/phase2-visual/dashboard-visual-captures--39c4b--at-both-approved-viewports/page-48-1440x900.png) |
| Admin, p. 90 | [1600×1000 capture](../../.local/phase2-visual/dashboard-visual-captures--e1d73--at-both-approved-viewports/page-90-1600x1000.png) | [1440×900 capture](../../.local/phase2-visual/dashboard-visual-captures--e1d73--at-both-approved-viewports/page-90-1440x900.png) |

## Follow-up and gates

- The Playwright role screenshots also check for no horizontal overflow at **390 px**. Test artifacts are ignored by version control. Regenerate with the [dashboard visual suite](../../frontend/e2e/dashboard-visual.spec.ts).
- Flyway still reports the MySQL 8.4 verification-range warning from earlier phases. The clean database and upgrade paths passed locally.
- No hosted CI, provider integration, deployment or production provisioning was performed. Phase 3 remains pending approval.
