# Build decisions

- **Java and persistence:** JDK 21 LTS, Spring Boot 4.0.10, Maven Wrapper with Maven 3.9.16, MySQL 8.4 LTS and Flyway. Spring Boot manages the connector and Flyway versions. No in-memory database substitution in integration tests.
- **Browser build:** Node 24 LTS, React 19, TypeScript 5.9, Vite 8 and Vitest. Exact package versions and transitive resolutions are in the frontend manifest and lockfile. Run TypeScript checks separately because Vite transpiles TypeScript but does not type-check it.
- **Local dependencies:** Redis, RabbitMQ and SeaweedFS are Compose-only at this stage. SeaweedFS is a local S3-compatible development adapter, not a production provider decision. Only loopback ports are published. Redis has no authentication in this local-only configuration. The web/API process is not a media worker.
- **Local storage provisioning:** Phase 0 verifies the S3 endpoint and credential enforcement; it does not create application buckets. Phase 3 owns private bucket provisioning and file-access policy.
- **Schema:** MySQL uses InnoDB/utf8mb4 and UTC connection time locally. Flyway owns DDL and validates migration checksums. V1 creates the future transactional outbox table; no producer/consumer has been implemented yet. Do not modify a published migration to evolve the schema.
- **No user seed in Phase 0:** No identity or course schema exists yet. Development-only fixtures belong with those later modules so the foundation cannot create hard-coded login accounts or production course data.
- **Deferred:** Authentication, course authorization, business APIs, dashboards, most development fixtures, and all provider integrations. No production credentials are needed in this phase.

## Phase 1

- Spring Security gates role routes; JDBC-backed same-origin sessions are shared across API replicas. Session IDs rotate at login. A database generation check makes all existing sessions unusable after deactivation or password change or reset. Cookies default to Secure, HttpOnly and SameSite=Lax; only the loopback local profile disables Secure. No persistent “Remember me” credential in this phase.
- One-time admin bootstrap runs only from an interactive non-web process. There is no public/admin provisioning HTTP endpoint. Teachers are created only through admin invitation; course assignments and course permissions remain Phase 2 work.
- Tokens are purpose-specific and stored only as digests. Configured-origin email links place the token in the URL fragment, not a query parameter. Email dispatch happens after commit via a bounded in-process executor. Delivery failures are recoverable through resend, not durable retries; production email credentials, alerts and delivery policy need staging verification.
- Rate limits use the connection address and normalized account key, not a browser-supplied forwarding header. Staging must configure the trusted HTTPS proxy and ingress rate limits before enabling shared use.
- Production registration requires institution-approved privacy/terms text. The local placeholders explicitly allow fictional data only.

## Phase 2

- Course links use generated IDs; course codes remain human-readable unique labels. Drafts may be published; published courses can close enrollment or archive, but cannot revert to draft. Archive is terminal in Phase 2 and leaves history intact.
- Cover selection uses the supplied, bundled art, not arbitrary image URLs or private uploads. Uploads and actual curricula remain Phase 3. Payment options are omitted and no price is recorded.
- Dashboard activity uses committed course actions. Sections for unimplemented features use empty states; they do not claim Zoom connectivity, attendance totals, recorded lessons, or work due. The sidebar keeps deferred reference labels visible but non-interactive.
- Course, roster and assignment lists use bounded ID cursors. The admin enrollment view intentionally shows the most recent 50 records in this phase. Word search matches course metadata only; reports, export and other search domains are not yet wired.

## Phases 3–6

- Presigned direct video PUTs expire after ten minutes, playback grants after three minutes. Media records, status and scope live in MySQL; bytes are private S3 objects. Current worker uses durable MySQL lease/claim logic, ClamAV validation and FFmpeg MP4/thumbnail output. It fails closed if tools or scan data are unavailable.
- Zoom uses explicit teacher host mapping and optional environment credentials. Only provider-signed, timestamp-bounded events may enqueue a cloud fetch. Published recordings are associated with a lecture but reuse the private media pipeline without counting as required lessons.
- Attendance import accepts documented fixed headers. Preview records the former status/version; every matched write, audit snapshot, event, and publication status is atomic. RabbitMQ and Redis carry only refresh metadata, with authorization rechecked per subscriber and a polling fallback.
- Published quizzes cannot be edited. PDF submissions have immutable versions, and a draft grade is distinct from released feedback. Gradebook shows raw points pending an institutional weighting policy. Certificate issuance is explicitly administrative and gated by published learning requirements and configured quiz minimum.
