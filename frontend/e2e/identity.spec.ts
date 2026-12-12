import { randomUUID } from 'node:crypto';
import { expect, test } from '@playwright/test';
import type { APIRequestContext, Page } from '@playwright/test';

test('expired administrator invitation directs the recipient to the newest email', async ({ page }) => {
  await page.route('**/api/v1/auth/csrf', route => route.fulfill({ json: { token: 'fixture', headerName: 'X-CSRF-TOKEN' } }));
  await page.route('**/api/v1/auth/activate-admin', route => route.fulfill({ status: 400,
    json: { code: 'INVALID_LINK', detail: 'This link is invalid or expired.' } }));
  await page.goto(`/activate-admin#token=${'a'.repeat(43)}`);
  await page.getByLabel('Temporary password').fill(randomUUID());
  const replacement = randomUUID();
  await page.getByLabel('New password', { exact: true }).fill(replacement);
  await page.getByLabel('Confirm password').fill(replacement);
  await page.getByRole('button', { name: 'Activate administrator account' }).click();
  await expect(page.getByRole('alert')).toContainText('use the newest link and temporary password');
});

async function registerStudent(page: Page, request: APIRequestContext) {
  const email = `browser-${randomUUID()}@example.invalid`;
  const password = randomUUID();
  await page.goto('/register');
  await page.getByLabel('Full name').fill('Browser Test Student');
  await page.getByLabel('Email address').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByLabel('Confirm password').fill(password);
  await page.getByRole('checkbox').check();
  await page.getByRole('button', { name: 'Create account' }).click();
  await expect(page.getByRole('heading', { name: 'Check your inbox' })).toBeVisible();

  const mail = `http://127.0.0.1:${process.env.MAILPIT_UI_PORT ?? '8025'}/api/v1`;
  let messageId: string | undefined;
  await expect.poll(async () => {
    const messages = await request.get(`${mail}/search?query=${encodeURIComponent(`to:${email}`)}`);
    const data = await messages.json() as { messages: { ID: string }[] };
    messageId = data.messages[0]?.ID;
    return Boolean(messageId);
  }, { timeout: 15_000 }).toBe(true);
  const mailMessage = await request.get(`${mail}/message/${messageId}`);
  const { Text } = await mailMessage.json() as { Text: string };
  const link = Text.match(/http:\/\/127\.0\.0\.1:4175\/verify-email#token=[A-Za-z0-9_-]{43}/)?.[0];
  expect(Boolean(link), 'The local inbox should contain a verification link for the preview origin').toBe(true);
  await page.goto(link!);
  await page.getByRole('button', { name: 'Verify email' }).click();
  await expect(page).toHaveURL(/\/login$/);
  await page.getByLabel('Email address').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByRole('heading', { name: 'Welcome back, Browser' })).toBeVisible();
}

test('student registers, verifies mail, signs in, is denied admin access and signs out', async ({ page, request }) => {
  await registerStudent(page, request);
  await page.goto('/admin/teachers');
  await expect(page.getByRole('heading', { name: 'Access unavailable' })).toBeVisible();
  await page.goto('/student');
  await page.getByLabel('Account menu').click();
  await page.getByRole('button', { name: 'Sign out' }).click();
  await expect(page).toHaveURL(/\/login$/);
  await page.goto('/student');
  await expect(page).toHaveURL(/\/login$/);
});

test('verified student discovers and enrolls in the published fixture course', async ({ page, request }) => {
  const code = process.env.PLAYWRIGHT_CATALOG_CODE;
  test.skip(!code, 'Seed the course fixture in a disposable test database and set PLAYWRIGHT_CATALOG_CODE.');
  await registerStudent(page, request);
  await page.getByRole('link', { name: 'Browse courses' }).first().click();
  await page.getByRole('searchbox', { name: 'Filter courses' }).fill(code!);
  await page.getByRole('button', { name: 'Filter', exact: true }).click();
  await page.getByRole('link', { name: 'Browser Fixture Course' }).click();
  await page.getByRole('link', { name: 'Enroll now' }).click();
  await page.getByRole('button', { name: 'Confirm enrollment' }).click();
  await expect(page.getByRole('heading', { name: 'You are enrolled' })).toBeVisible();
  await page.getByRole('link', { name: 'Open course' }).click();
  await expect(page.getByRole('heading', { name: 'Browser Fixture Course' })).toBeVisible();
  await page.getByRole('link', { name: 'My courses' }).click();
  await expect(page.getByRole('link', { name: 'Browser Fixture Course' })).toBeVisible();
});

test('renders the identity layout at the two reference viewport sizes', async ({ page }, info) => {
  for (const [width, height] of [[1600, 1000], [1440, 900]]) {
    await page.setViewportSize({ width, height });
    for (const [route, heading] of [['login', 'Welcome back'], ['register', 'Create your student account']]) {
      await page.goto(`/${route}`);
      await expect(page.getByRole('heading', { name: heading })).toBeVisible();
      await expect(page.getByRole('img', { name: 'AI Buddy' })).toBeVisible();
      await page.screenshot({ path: info.outputPath(`${route}-${width}x${height}.png`) });
    }
  }
});
