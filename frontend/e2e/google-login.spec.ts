import { expect, test } from '@playwright/test';

test('Google callback sends only the credential with CSRF and uses the student destination', async ({ page }) => {
  await page.route('**/api/v1/**', route => route.fulfill({ json: [] }));
  await page.route('**/api/v1/auth/csrf', route => route.fulfill({ json: { headerName: 'X-CSRF', token: 'fixture' } }));
  await page.route('**/api/v1/auth/google/challenge', route => route.fulfill({
    json: { clientId: 'test-client', nonce: 'test-nonce' },
  }));
  await page.route('https://accounts.google.com/gsi/client', route => route.fulfill({
    contentType: 'application/javascript',
    body: `window.google = { accounts: { id: {
      initialize(config) {
        if (config.client_id !== 'test-client' || config.nonce !== 'test-nonce') throw new Error('Missing challenge');
        this.callback = config.callback;
      },
      renderButton(target) {
        const button = document.createElement('button');
        button.textContent = 'Sign in with Google';
        button.onclick = () => this.callback({ credential: 'signed-test-response' });
        target.append(button);
      }
    } } };`,
  }));
  const student = { id: 7, name: 'Test Student', role: 'STUDENT', status: 'ACTIVE' };
  await page.route('**/api/v1/student/session', route => route.fulfill({ json: student }));
  await page.route('**/api/v1/auth/google', route => {
    expect(route.request().method()).toBe('POST');
    expect(route.request().headers()['x-csrf']).toBe('fixture');
    expect(route.request().postDataJSON()).toEqual({ credential: 'signed-test-response' });
    return route.fulfill({ json: student });
  });
  await page.goto('/login?next=%2Fstudent%2Fcourses');
  await page.getByRole('button', { name: 'Sign in with Google' }).click();
  await expect(page).toHaveURL(/\/student\/courses$/);
  await expect(page.getByRole('heading', { name: 'My courses', exact: true })).toBeVisible();
});

test('password login stays available when the Google script cannot load', async ({ page }) => {
  await page.route('**/api/v1/auth/csrf', route => route.fulfill({ json: { headerName: 'X-CSRF', token: 'fixture' } }));
  await page.route('**/api/v1/auth/google/challenge', route => route.fulfill({
    json: { clientId: 'test-client', nonce: 'test-nonce' },
  }));
  await page.route('https://accounts.google.com/gsi/client', route => route.abort());
  await page.goto('/login');
  await expect(page.getByRole('alert')).toContainText('Google sign-in is unavailable');
  await expect(page.getByRole('button', { name: 'Sign in', exact: true })).toBeEnabled();
});
