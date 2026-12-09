# Phase 1 — identity and role verification

**Date:** 2026-12-09. Local verification only. [Phase 0](PHASE_0_EVIDENCE.md) was reverified before edits: 2 backend integration tests, 4 frontend tests, lint, typecheck, and production build passed.

| Check | Observed result |
| --- | --- |
| `docker --context desktop-linux compose --env-file .env -f infra/compose.dev.yml up -d --wait --wait-timeout 120` | Loopback MySQL, Redis, RabbitMQ, SeaweedFS and Mailpit healthy. |
| `mvnw.cmd --offline --batch-mode --no-transfer-progress verify` with the local profile and Docker Desktop engine | 8 integration tests passed (2 foundation, 6 identity), no skips. Applied V2 to the existing local V1 schema and V1+V2 to a clean disposable MySQL 8.4.9 instance. Re-validation applied no additional migration. |
| `npm run lint`, `npm run typecheck`, `npm test`, `npm run build` | Passed; 8 frontend unit tests and a production build. |
| `PLAYWRIGHT_CHANNEL=msedge` with `npm run test:e2e` | 2/2 browser tests passed. Student registration → reading the real local Mailpit message → verification → login → admin route denied → logout → protected route again required sign-in. The second test captured both reference viewport sizes. |

The identity suite verified a one-time admin bootstrap transaction, anonymous and wrong-role denial, CSRF rejection, public role-field rejection, terms acceptance, nonactive login rejection, session ID rotation, HttpOnly/SameSite attributes, hashed links, link expiry and resend, token replay and purpose isolation, teacher invitation/activation/deactivation, reset/password change session revocation, and login/reset throttling. It exercised the admin bootstrap service in a disposable database, not the interactive terminal prompts. Real external email, production HTTPS cookie transmission, and hosted CI were not tested.

## Visual comparison

Compared the final Edge captures with [the approved page book](../reference/01_AI_Buddy_All_Pages.pdf), pages 3 and 4. Widened the split panels, restored the supplied logo placement, and made the primary button span the form to match the reference. Layout, primary actions and branding were checked at both desktop sizes. Differences: no mock prefilled identities, no persistent “Remember me” option, and no links to unimplemented course or certificate pages. The remaining account pages were not visually compared at both sizes, and the approved dashboards remain Phase 2 work.

| Screen | 1600×1000 | 1440×900 |
| --- | --- | --- |
| Sign-in | [login-1600x1000.png](../../frontend/test-results/identity-renders-the-ident-35885-wo-reference-viewport-sizes/login-1600x1000.png) | [login-1440x900.png](../../frontend/test-results/identity-renders-the-ident-35885-wo-reference-viewport-sizes/login-1440x900.png) |
| Registration | [register-1600x1000.png](../../frontend/test-results/identity-renders-the-ident-35885-wo-reference-viewport-sizes/register-1600x1000.png) | [register-1440x900.png](../../frontend/test-results/identity-renders-the-ident-35885-wo-reference-viewport-sizes/register-1440x900.png) |

Screenshots are local Playwright outputs and can be recreated by running the suite. The Flyway MySQL 8.4 verification warning remains as documented in Phase 0; both clean migration and upgrade passed. Cross-course ownership tests require Phase 2's course and assignment schema. No production service or deployment was configured.
