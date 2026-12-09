# Phase 0 verification — 2026-12-09

Environment: Windows 11, JDK 21.0.2, workspace-local Node 24.16.0, Maven Wrapper 3.3.4 with Maven 3.9.16, and Docker Desktop Linux engine 28.3.0 / Compose 2.38.1.

| Check | Observed result |
| --- | --- |
| `docker --context desktop-linux compose --env-file .env -f infra/compose.dev.yml config --quiet` | Passed. Using the blank example file instead rejected the missing database setting before starting services. |
| `docker --context desktop-linux compose --env-file .env -f infra/compose.dev.yml up -d --wait --wait-timeout 90` and `ps` | MySQL 8.4.9, Redis 7.4.9, RabbitMQ 4.2.5, and SeaweedFS 4.22 all healthy. Published ports bound to loopback only. |
| S3 endpoint request, anonymous and SigV4-authenticated | Anonymous bucket listing denied (HTTP 403); listing with the generated local credentials succeeded (HTTP 200). No application bucket or object was created. |
| `mvnw.cmd --batch-mode --no-transfer-progress verify`, local Spring profile | Built the executable backend jar. Two real MySQL integration tests passed. The first run created Flyway history and migrated an empty schema to V1. The repeat run validated V1 and applied zero migrations. |
| `npm ci --offline --no-audit --no-fund`, `npm run lint`, `npm run typecheck`, `npm test`, `npm run build` | Lockfile install, lint, strict type check and production build passed; 4/4 frontend tests passed. The initial online install separately reported 0 known npm vulnerabilities at the time of the check. |
| Packaged backend + `npm run preview` | Built HTML and JavaScript served successfully. Direct liveness/readiness and readiness through the frontend proxy returned HTTP 200 with `{"status":"UP"}`. |

Flyway's bundled MySQL module warned that MySQL 8.4 exceeds the version verified by that module. Startup, V1 migration, validation and repeat migration all passed locally against 8.4.9. Keep real MySQL validation in CI; recheck the managed Flyway/MySQL support pairing before staging.

The browser connection was unavailable, so the smoke check above used HTTP and the status handling was covered by unit tests. No reference-screen visual check is claimed. The hosted CI workflow has not run; no remote repository, provider integration, staging or production deployment was configured.
