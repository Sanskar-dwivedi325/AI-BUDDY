import { expect, test } from '@playwright/test';

test('dark mode follows the device, keeps the original logo, and persists across public and workspace headers', async ({ page }, info) => {
  await page.emulateMedia({ colorScheme: 'dark' });
  await page.route('**/api/v1/courses/popular', route => route.fulfill({ json: [{
    id: 8, title: 'Database Systems', code: 'DB', category: 'Technical', cover: 'DATABASE', status: 'PUBLISHED',
  }] }));
  await page.route('**/api/v1/auth/me', route => route.fulfill({ json: {
    id: 7, name: 'Example Student', email: 'student@example.invalid', role: 'STUDENT', status: 'ACTIVE',
  } }));
  await page.setViewportSize({ width: 1600, height: 1000 });
  await page.goto('/');
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark');
  const logo = page.getByRole('img', { name: 'AI Buddy' });
  const originalLogo = await logo.getAttribute('src');
  await expect(logo).toHaveCSS('filter', 'none');
  await expect(page.getByRole('heading', { name: 'Database Systems' })).toBeVisible();
  await page.screenshot({ path: info.outputPath('dark-home-1600x1000.png') });
  await page.getByRole('button', { name: 'Switch to light mode' }).click();
  await page.getByRole('link', { name: 'Sign in', exact: true }).click();
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'light');
  await expect(page.getByRole('img', { name: 'AI Buddy' })).toHaveCSS('filter', 'none');
  await page.getByRole('button', { name: 'Switch to dark mode' }).click();
  await expect(logo).toHaveAttribute('src', originalLogo!);
  await expect(logo).toHaveCSS('filter', 'none');
  await expect(page.locator('.identity-header > a')).toHaveCSS('background-color', 'rgb(252, 248, 249)');
  await expect(page.locator('.aside-logo')).toHaveCSS('background-color', 'rgb(252, 248, 249)');
  await page.setViewportSize({ width: 1440, height: 900 });
  await expect(page.getByLabel('Email address')).toHaveCSS('background-color', 'rgb(33, 23, 32)');
  await page.screenshot({ path: info.outputPath('dark-login-1440x900.png') });
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/account/security');
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark');
  await expect(page.getByRole('heading', { name: 'Account security' })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
  await page.screenshot({ path: info.outputPath('dark-workspace-390x844.png') });
  await page.getByRole('button', { name: 'Switch to light mode' }).click();
  await page.reload();
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'light');
});
