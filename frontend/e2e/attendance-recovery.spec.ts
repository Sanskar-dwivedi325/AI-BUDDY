import { expect, test } from '@playwright/test';

test('attendance recovers after a connection failure without reloading the page', async ({ page }) => {
  const path = '/student/courses/4/live/9/attendance';
  let connection: 'available' | 'unavailable' | 'restored' = 'available';
  await page.route('**/api/v1/student/session', route => route.fulfill({ json: {
    id: 7, name: 'Example Student', role: 'STUDENT', status: 'ACTIVE', email: 'student@example.invalid',
  } }));
  await page.route(`**/api/v1${path}/corrections`, route => route.fulfill({ json: [] }));
  await page.route(`**/api/v1${path}/events`, route => route.abort('internetdisconnected'));
  await page.route(`**/api/v1${path}`, route => connection === 'unavailable'
    ? route.abort('internetdisconnected')
    : route.fulfill({ json: [{ studentId: 7, name: 'Example Student',
      status: connection === 'restored' ? 'ABSENT' : 'PRESENT' }] }));

  await page.goto(path);
  const chart = page.getByRole('figure', { name: 'Attendance breakdown' });
  await expect(page.getByRole('cell', { name: 'present', exact: true })).toBeVisible();
  await expect(chart.locator('[data-status="present"]').getByText('100%', { exact: true })).toBeVisible();
  await page.evaluate(() => { document.body.dataset.attendanceRecoveryCheck = 'loaded'; });
  connection = 'unavailable';
  await expect(page.getByRole('alert')).toContainText('Attendance could not be loaded.', { timeout: 12_000 });
  connection = 'restored';
  await expect(page.getByRole('cell', { name: 'absent', exact: true })).toBeVisible({ timeout: 12_000 });
  await expect(chart.locator('[data-status="absent"]').getByText('100%', { exact: true })).toBeVisible();
  await expect(chart.locator('[data-status="present"]').getByText('0%', { exact: true })).toBeVisible();
  await expect(page.locator('body')).toHaveAttribute('data-attendance-recovery-check', 'loaded');
});
