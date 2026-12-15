# AI Buddy LMS

AI Buddy is a browser-based learning management system for running courses, sharing lessons, scheduling live classes, tracking attendance, and managing assessments. Students can enroll in open courses for free. Payments are disabled.

## Use AI Buddy

| Role | Getting started |
| --- | --- |
| Student | Choose **Sign up**, verify your email, and sign in. Open **Browse courses** to find a published course and enroll. Open **My courses** to view lessons, schedules, attendance, assignments, and quizzes. Use your workspace to check messages and notifications. |
| Teacher | Activate the invitation sent by an administrator and sign in. Open an assigned course to manage lessons, live classes, attendance, assessments, and course discussions. Teachers do not self-register. |
| Administrator | Sign in to manage users and courses. Use **Register teacher** or **Manage administrators** to send invitations. Create and publish a course, then use **Assign teachers** on its course page. |

## Run locally

You need JDK 21, Node.js 24 (see [frontend/.nvmrc](frontend/.nvmrc)), a Linux Docker engine with Docker Compose v2, and PowerShell for the local configuration script. The Maven wrapper downloads build dependencies on first use.

From the repository root:

```powershell
.\infra\initialize-local.ps1
docker compose --env-file .env -f infra/compose.dev.yml up -d --wait --wait-timeout 180
```

On Linux, use `pwsh -File ./infra/initialize-local.ps1`. Alternatively, copy [.env.example](.env.example) to `.env` and fill in the local settings before starting Compose. Use local-only credentials; do not commit `.env`.

In a terminal in `backend`, start the Spring Boot API:

```powershell
$env:SPRING_PROFILES_ACTIVE = 'local,attendance-events'
.\mvnw.cmd spring-boot:run
```

On Linux: `SPRING_PROFILES_ACTIVE=local,attendance-events bash ./mvnw spring-boot:run`. Flyway applies the database migrations on startup.

In a separate terminal in `frontend`, start the web app:

```sh
npm ci
npm run dev
```

- [Open AI Buddy](http://127.0.0.1:5173/login) to sign in or register.
- [Open Mailpit](http://127.0.0.1:8025) to read verification, invitation, and password reset emails. Local mail is not sent externally; use fictional addresses such as `student@example.invalid`.
- [Check API readiness](http://127.0.0.1:8080/actuator/health/readiness) if the site cannot connect.

Course and maintenance notification emails use the same configured SMTP sender as account mail. Set
`AI_BUDDY_NOTIFICATION_EMAIL_ENABLED=false` to pause the notification email worker without disabling
identity email or in-app notices. The email queue resumes when the worker is enabled again. For hosted
instances, preserve streaming proxy responses for `/api/v1/notifications/events` and use the existing
HTTPS web origin in notification links.

### Create the first local administrator

There is no built-in password. From `backend`, build the JAR and run the one-time interactive bootstrap to create the protected owner:

```powershell
.\mvnw.cmd -DskipTests package
java -jar target/lms-0.1.0-SNAPSHOT.jar bootstrap-admin --spring.profiles.active=local
```

On Linux, replace `.\mvnw.cmd` with `bash ./mvnw`. Follow the prompts, then sign in and publish a course. The catalog is empty until a course is published.

Set `AI_BUDDY_OWNER_EMAIL` in your local configuration to prefill the email prompt. The super-admin account is protected; only the super admin can manage other administrator accounts. Invited administrators cannot sign in until they use their expiring email link and temporary password to set a different password.

For an existing installation, the original bootstrapped administrator starts as the super admin. To transfer ownership, activate the replacement administrator first, then use **Manage administrators → Transfer super admin role** and confirm your current password. The former owner remains a regular administrator. The interactive bootstrap command with `--transfer-owner` is still available for operators. Transfers are audited.

### Bootstrap an owner on a hosted installation

For a fresh database, configure `AI_BUDDY_BOOTSTRAP_OWNER=true`, `AI_BUDDY_OWNER_NAME`, and `AI_BUDDY_OWNER_EMAIL` in the service settings. Inject `AI_BUDDY_OWNER_PASSWORD` through the hosting platform’s secret store (for example, AWS Secrets Manager on ECS). Start the API, sign in with that email and password, then remove the bootstrap flag and password from the deployment settings. The startup step creates at most one protected owner; it does not overwrite accounts or reset a password on restart.

If you migrate the database, the existing accounts and protected owner move with it. To add another administrator, sign in and choose **Manage administrators → Invite administrator**. Configure the public HTTPS web origin and outgoing mail on the new host before sending invitations. Use UTC for MySQL connections, as the local profile does (`connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true`). If a pending invitation is invalid, use **Resend invitation** and open the newest email from that installation; older links and temporary passwords stop working after resend.

### Enable local video processing

After building the backend JAR, run this from the repository root:

```sh
docker compose --env-file .env -f infra/compose.dev.yml -f infra/compose.worker.yml up -d --build media-worker
```

The worker needs current ClamAV signatures. Videos must finish processing before they can be published. Without configured Zoom credentials, use manual lecture scheduling and recording upload.

## Test and stop

- Backend: with local infrastructure running, use `./mvnw verify` (Windows: `.\mvnw.cmd verify`) from `backend` with `SPRING_PROFILES_ACTIVE=local`. Integration tests use Docker and local Mailpit.
- Frontend: from `frontend`, run `npm run lint`, `npm run typecheck`, `npm test`, and `npm run build`.
- Stop the API and frontend with `Ctrl+C` in their terminals. To stop Compose while keeping local data, run `docker compose --env-file .env -f infra/compose.dev.yml down` from the root.
