import { expect, test } from '@playwright/test';

test('policy and support links work from public, information and workspace pages', async ({ page }, info) => {
  await page.route('**/api/v1/auth/me', route => route.fulfill({ json: {
    id: 7, name: 'Example Student', role: 'STUDENT', status: 'ACTIVE', email: 'student@example.invalid',
  } }));
  await page.route('**/api/v1/notifications?*', route => route.fulfill({ json: [] }));
  const footer = page.getByRole('navigation', { name: 'Footer' });

  await page.goto('/login');
  await expect(page.getByRole('navigation', { name: 'Account' }).getByRole('link', { name: 'Courses' }))
    .not.toHaveCSS('background-color', 'rgba(0, 0, 0, 0)');
  for (const [label, path] of [['Privacy Policy', '/privacy'], ['About Us', '/about'], ['Contact Us', '/contact'], ['Terms and Conditions', '/terms']]) {
    await footer.getByRole('link', { name: label }).click();
    await expect(page.getByRole('heading', { name: label, level: 1 })).toBeVisible();
    await expect(footer.getByRole('link', { name: label })).toHaveAttribute('href', path);
    await expect(footer.getByRole('link', { name: label })).toHaveAttribute('aria-current', 'page');
  }

  for (const viewport of [{ width: 1600, height: 1000 }, { width: 1440, height: 900 }, { width: 768, height: 1024 }, { width: 390, height: 844 }]) {
    await page.setViewportSize(viewport);
    for (const [path, heading] of [['/about', 'About Us'], ['/contact', 'Contact Us'], ['/terms', 'Terms and Conditions']]) {
      await page.goto(path);
      await expect(page.getByRole('heading', { name: heading, level: 1 })).toBeVisible();
      expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(viewport.width);
    }
    await page.goto('/notifications');
    await expect(page.getByRole('heading', { name: 'No notifications yet' })).toBeVisible();
    await expect(footer.getByRole('link')).toHaveCount(4);
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(viewport.width);
    await page.screenshot({ path: info.outputPath(`workspace-footer-${viewport.width}x${viewport.height}.png`), fullPage: true });
  }

  await page.goto('/certificates/verify');
  await expect(page.getByRole('heading', { name: 'Verify a certificate' })).toBeVisible();
  await expect(page.locator('.certificate-art')).toHaveJSProperty('complete', true);
  expect(await page.locator('.certificate-art').evaluate((img: HTMLImageElement) => img.naturalWidth))
    .toBeGreaterThan(0);
  await page.screenshot({ path: info.outputPath('certificate-verification-narrow.png'), fullPage: true });
});
