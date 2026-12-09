# AI Buddy LMS

Phase 7 adds course discussions, private course messages, notifications, and the study assistant with general Help and explicit teacher escalation. Payments are excluded. See the [Phase 7 handoff](docs/build/PHASE_7_COMMUNITY.md) for review steps and optional provider configuration.

The build uses the bundled logo and course artwork. The separate project reference PDFs and local test artifacts are not required to build and are not included in Git.

Phase 2 adds the role dashboards, course management, teacher course assignments, public catalog, and free student self-enrollment. The web entry point is sign-in. See [progress](PROGRESS.md) for phase gates.

## Prerequisites

- JDK 21 and Node 24 LTS (use the version in [frontend/.nvmrc](frontend/.nvmrc)).
- A running Linux Docker engine and Docker Compose v2.
- PowerShell on Windows (or PowerShell 7 on Linux to run the local initialization script).
- Maven is provided by the wrapper. The first build downloads public dependencies.

## Start locally

From the project root on Windows:

```powershell
.\infra\initialize-local.ps1
docker compose --env-file .env -f infra/compose.dev.yml up -d --wait --wait-timeout 180
```

On Linux, run `pwsh -File ./infra/initialize-local.ps1` and then the same Compose command. If PowerShell is unavailable, copy [.env.example](.env.example) to `.env` and fill in the required settings before starting Compose. Use unique local-only passwords and S3 credentials. Never reuse production credentials. The initializer preserves an existing `.env`; changing credentials in that file does not rotate users in an already initialized MySQL or RabbitMQ volume.

Start the API in a separate terminal from `backend`:

```powershell
$env:SPRING_PROFILES_ACTIVE = 'local'
.\mvnw.cmd spring-boot:run
```

On Linux: `SPRING_PROFILES_ACTIVE=local bash ./mvnw spring-boot:run`. Flyway validates and applies migrations at startup. The local profile reads the root `.env` when launched from `backend`. Outside this profile, configure the datasource using `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD`. The loopback-only MySQL connection settings are for local use.

In another terminal from `frontend`:

```text
npm ci
npm run dev
```

Open <http://127.0.0.1:5173> for sign-in and student registration or <http://127.0.0.1:5173/health> for the development probe. The Vite proxy forwards readiness and API requests to port 8080. Direct API health checks: <http://127.0.0.1:8080/actuator/health/liveness> and <http://127.0.0.1:8080/actuator/health/readiness>. Readiness includes MySQL; Redis, RabbitMQ and storage are independently checked by Compose and are not yet used by application workflows.

## Try identity locally

1. Use a fictional address under `example.invalid` when registering. Open Mailpit at <http://127.0.0.1:8025> to retrieve the verification link. The local SMTP sink does not send external mail. Open links at the configured origin (the default is <http://127.0.0.1:5173>).
2. To create the first **local** admin, run `java -jar target/lms-0.1.0-SNAPSHOT.jar bootstrap-admin --spring.profiles.active=local` from `backend` in an interactive terminal **after** building the jar. Type a fictional name, email, and password at the prompts. The password is not echoed, passed on the command line, or written to config. This is intentionally one-time; there is no default account.
3. Sign in as that administrator, then open **Register teacher**. Activation is sent through the local inbox. Use **Courses → Create course** to create a draft or publish a free course, then **Assign teachers** on the course page. Teachers see only assigned courses. Verified students can browse published courses and enroll where enrollment is open.

Outside the local profile, neither the SMTP sink nor insecure development cookies are used. Set `AI_BUDDY_WEB_ORIGIN` to an HTTPS origin, `AI_BUDDY_MAIL_FROM` and the `SPRING_MAIL_*` SMTP settings through approved environment configuration or a secret manager. Do not configure live delivery during local testing.

## Verify

For the Phases 3–6 preview, see the [implementation handoff](docs/build/PHASES_3_6_HANDOFF.md). Start the web API with the `local,attendance-events` profiles to enable authorized attendance notifications. The video-processing worker is separate; after a default backend package build, the optional [worker overlay](infra/compose.worker.yml) can be combined with the local Compose file:

```powershell
docker compose --env-file .env -f infra/compose.dev.yml -f infra/compose.worker.yml up -d --build media-worker
```

Worker startup requires current ClamAV signatures. Don't enable a video for students without a successful scan, transcode and explicit publish. Without approved Zoom credentials use manual scheduling and manual recording upload. From an assigned or enrolled course, open **Live lectures** or **Assessments**; admins manage course certificates from the course page.

With local infrastructure running, run `.\mvnw.cmd verify` from `backend` with the `local` profile enabled (Linux: `SPRING_PROFILES_ACTIVE=local bash ./mvnw verify`). The foundation tests use local MySQL; identity integration tests use a disposable Testcontainers MySQL database and the local Mailpit inbox. On Windows, if the Docker engine is reachable only through Docker Desktop’s Linux named pipe, set `DOCKER_HOST` to `npipe:////./pipe/dockerDesktopLinuxEngine` for the test process. From `frontend`, run `npm run lint`, `npm run typecheck`, `npm test`, and `npm run build`.

After building the backend jar and frontend, run `npx playwright install chromium` once, then `npm run test:e2e` from `frontend`. The suite starts dedicated loopback processes on ports 8081 and 4175. It exercises signup, verification, login, access denial and logout, and captures the three dashboards using test-only visual fixtures. For the real enroll-from-catalog test, load the [catalog fixture](frontend/e2e/fixtures/phase2-catalog.sql) **into a disposable database after Flyway** and set `PLAYWRIGHT_CATALOG_CODE=E2E-PHASE2` when running the suite against it. CI does this automatically. The suite creates fictional accounts and uses the local Mailpit sink. Never run it against an institutional database. On Windows with Edge installed you can set `PLAYWRIGHT_CHANNEL=msedge` instead of downloading Chromium. Screenshots appear under `frontend/test-results`.

To stop local infrastructure while preserving its volumes, run `docker compose --env-file .env -f infra/compose.dev.yml down` from the root.

See the [implementation guide](docs/reference/04_AI_Buddy_Codex_Guide.pdf) for phase gates and [the build plan](docs/build/PLANS.md) for current scope.
