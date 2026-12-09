# AI Buddy repository instructions

## Sources of truth
- `docs/reference/01_AI_Buddy_All_Pages.pdf`: visual screen book; pages 12, 48 and 90 are the approved Student, Teacher and Admin dashboard references.
- `docs/reference/02_AI_Buddy_User_Flows.pdf`: navigation, business rules and error paths.
- `docs/reference/03_AI_Buddy_Architecture.pdf`: system boundaries and data flows.
- `docs/reference/04_AI_Buddy_Codex_Guide.pdf`: staged build, tests, release gates and deployment plan.
- `docs/reference/SCREEN_REGISTER.csv`: screen-to-route mapping. Sample IDs must become parameterized routes.

## Non-negotiable scope
Website LMS only. Preserve the AI Buddy name and supplied original logo. Crimson Studio UI: warm white, burgundy, restrained blush; follow the approved screenshots and page book. No mobile application, batch management, or marketing/training website. Students self-register and enroll in courses; admin creates teacher accounts and assigns courses. Teachers cannot self-register or teach unassigned courses. Use Spring Boot (Java) and MySQL. Free enrollment is the default; paid enrollment is optional and disabled until approved.

## Engineering defaults
React + TypeScript + Vite frontend; Java 21 LTS with a supported compatible Spring Boot release; Maven; MySQL 8.x and Flyway; Redis, RabbitMQ, private object storage, media worker. Verify dependency support before pinning. Modular monolith first. Do not swap required technologies without approval. Avoid hard-coded demo users, prices, IDs or secrets. Backend authorization is authoritative and resource-scoped.

## Critical invariants
- Teacher/admin provisioning and role/course access must be checked on the server.
- Zoom scheduling/join/recording use approved provider credentials; verify webhook signatures and replay protection, deduplicate events, keep files private. Recordings appear after processing and publish. Provide manual fallback.
- Excel attendance: validate file, match unique student ID or verified email within course roster, review changes and unresolved rows before atomic publish; missing rows remain unchanged/unmarked. Audit writes; notify authorized clients after commit and refetch. Local Excel changes require re-upload.
- Private lessons, submissions and recordings use authorized short-lived access. Do not expose storage or provider secrets. Payments must be verified server-side before granting paid enrollment.

## Development process
1. Read the reference documents and produce a page-by-page requirements/route/API/permission/test matrix and phased plan before implementation. Flag ambiguities and decisions.
2. Work in approved phases, including UI shell, auth, course enrollment, content/media, Zoom, attendance, assessments, optional modules, hardening, staging and deployment. Maintain `docs/build/` records of decisions, OpenAPI contract, schema, test evidence and coverage.
3. Render PDFs as needed and compare browser screenshots at 1600x1000 and 1440x900. Implement real interactions, accessibility and loading/empty/error states. Do not add PDF review controls to the site.
4. Run relevant tests after each phase; report observed results, failures and unimplemented scope. Never claim tests or deployment that did not run.
5. Never commit credentials, upload production data, provision paid resources, push, change DNS, deploy or run destructive migrations without explicit approval. No deployment until staging checks, backups, monitoring and rollback plan are approved.
