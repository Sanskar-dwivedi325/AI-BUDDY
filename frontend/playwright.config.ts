import { defineConfig } from '@playwright/test';
import { fileURLToPath } from 'node:url';

const web = 'http://127.0.0.1:4175';
const api = 'http://127.0.0.1:8081';

export default defineConfig({
  testDir: './e2e',
  workers: 1,
  use: {
    baseURL: web,
    headless: true,
    channel: process.env.PLAYWRIGHT_CHANNEL,
  },
  webServer: [
    {
      cwd: fileURLToPath(new URL('../backend/', import.meta.url)),
      command: 'java -jar target/lms-0.1.0-SNAPSHOT.jar --spring.profiles.active=local '
        + `--server.port=8081 --ai-buddy.identity.web-origin=${web}`,
      url: `${api}/actuator/health/readiness`,
      timeout: 120_000,
      stdout: 'pipe',
    },
    {
      command: 'npm run preview -- --host 127.0.0.1 --port 4175 --strictPort --bypass-lock',
      env: { AI_BUDDY_API_URL: api },
      url: web,
    },
  ],
});
