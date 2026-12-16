import { expect, test } from '@playwright/test';

test.use({ timezoneId: 'America/Los_Angeles' });

test('notification shows the course and message, links to the conversation, and can be marked read', async ({ page }) => {
  const read = new Set<number>();
  const course = '/teacher/courses/4';
  const target = `${course}/messages?with=5`;
  await page.route('**/api/v1/auth/me', route => route.fulfill({ json: {
    id: 7, name: 'Example Teacher', role: 'TEACHER', status: 'ACTIVE', email: 'teacher@example.invalid',
  } }));
  await page.route('**/api/v1/teacher/session', route => route.fulfill({ json: {
    id: 7, name: 'Example Teacher', role: 'TEACHER', status: 'ACTIVE', email: 'teacher@example.invalid',
  } }));
  await page.route('**/api/v1/auth/csrf', route => route.fulfill({ json: {
    token: 'browser-test-token', headerName: 'X-CSRF-TOKEN',
  } }));
  await page.route('**/api/v1/notifications?*', route => route.fulfill({ json: [1, 2, 3].map(id => ({
    id, label: `Course message ${id}`, courseTitle: 'Introduction to AI', sender: 'Example Student',
    detail: null, preview: 'Can you clarify the assignment?', target,
    createdAt: '2026-12-10T10:00:00Z', read: read.has(id),
  })) }));
  await page.route('**/api/v1/notifications/*/read', async route => {
    expect(route.request().method()).toBe('POST');
    read.add(Number(new URL(route.request().url()).pathname.split('/').at(-2)));
    await route.fulfill({ status: 204 });
  });
  await page.route(`**/api/v1${course}/message-contacts?*`, route => route.fulfill({ json: [] }));
  await page.route(`**/api/v1${course}/messages/5?*`, route => route.fulfill({ json: [
    { id: 16, senderId: 5, sender: 'Example Student', body: 'Course update', createdAt: '2026-12-10T10:00:00Z' },
  ] }));
  let threadReceipts = 0;
  await page.route(`**/api/v1${course}/messages/5/read`, async route => {
    threadReceipts++;
    await route.fulfill({ status: 204 });
  });

  await page.goto('/notifications');
  const row = (id: number) => page.locator('.notice-list > li').filter({
    has: page.getByRole('link', { name: `Course message ${id}`, exact: true }),
  });
  await expect(row(1).getByText('Introduction to AI · From Example Student')).toBeVisible();
  await expect(row(1).getByText('Can you clarify the assignment?')).toBeVisible();
  await expect(row(1).locator('time')).toHaveText(/3:30\s*pm IST/i);
  await expect(row(1).getByRole('link')).toHaveAttribute('href', new URL(`${target}&from=notification`, page.url()).href);
  await row(1).getByRole('button', { name: 'Mark as read' }).click();
  await expect(row(1)).toHaveAttribute('data-unread', 'false');
  await expect(row(2)).toHaveAttribute('data-unread', 'true');
  await expect(row(3)).toHaveAttribute('data-unread', 'true');

  await row(2).click({ position: { x: 350, y: 52 } });
  await expect(page.getByText('Course update', { exact: true })).toBeVisible();
  expect(read).toEqual(new Set([1, 2]));
  expect(threadReceipts).toBe(0);
  await page.goto('/notifications');
  await expect(row(2)).toHaveAttribute('data-unread', 'false');
  await expect(row(3)).toHaveAttribute('data-unread', 'true');
});

test('bell dot clears after opening the matching message conversation', async ({ page }) => {
  let unread = true;
  await page.route('**/api/v1/student/session', route => route.fulfill({ json: {
    id: 7, name: 'Example Student', role: 'STUDENT', status: 'ACTIVE', email: 'student@example.invalid',
  } }));
  await page.route('**/api/v1/notifications/unread', route => route.fulfill({ json: { unread } }));
  await page.route('**/api/v1/auth/csrf', route => route.fulfill({ json: {
    token: 'browser-test-token', headerName: 'X-CSRF-TOKEN',
  } }));
  const course = '/student/courses/4';
  await page.route(`**/api/v1${course}/message-contacts?*`, route => route.fulfill({ json: [
    { id: 5, name: 'Example Teacher' },
  ] }));
  await page.route(`**/api/v1${course}/messages/5?*`, route => route.fulfill({ json: [
    { id: 16, senderId: 5, sender: 'Example Teacher', body: 'Course update', createdAt: '2026-12-10T10:00:00Z' },
  ] }));
  await page.route(`**/api/v1${course}/messages/5/read`, async route => {
    expect(route.request().postDataJSON()).toEqual({ through: 16 });
    unread = false;
    await route.fulfill({ status: 204 });
  });

  await page.goto(`${course}/messages`);
  await expect(page.getByRole('link', { name: 'Notifications, unread updates' })).toBeVisible();
  await page.getByRole('link', { name: 'Example Teacher' }).click();
  await expect(page.getByText('Course update', { exact: true })).toBeVisible();
  await expect(page.getByRole('link', { name: 'Notifications', exact: true })).toBeVisible();
  await expect(page.locator('.bell-dot')).toHaveCount(0);
});
