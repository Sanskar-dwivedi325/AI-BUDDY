import { expect, test } from '@playwright/test';

const criterion = { completed: 0, total: 0, required: null };
const revoked = '8db362c7-9900-4a86-ab3e-65d64c92af32';

for (const scope of ['admin', 'teacher'] as const) {
  test(`${scope} can ${scope === 'admin' ? 'upload a signature to issue' : 'draw a signature to reissue'}`, async ({ page }) => {
    const endpoint = `/${scope}/courses/8/certificates`;
    await page.route('**/api/v1/**', route => route.fulfill({ json: [] }));
    await page.route(`**/api/v1/${scope}/session`, route => route.fulfill({ json: {
      id: 1, role: scope.toUpperCase(), name: 'Staff fixture', status: 'ACTIVE',
    } }));
    await page.route('**/api/v1/auth/csrf', route => route.fulfill({ json: { token: 'test', headerName: 'X-Test' } }));
    await page.route(`**/api/v1${endpoint}/candidates?*`, route => route.fulfill({ json: [{
      id: 7, name: 'Test student', eligibility: {
        status: scope === 'teacher' ? 'REVOKED' : 'ELIGIBLE', meetsCriteria: true,
        assignments: criterion, quizzes: criterion, videos: criterion, liveAttendance: criterion,
        certificateId: scope === 'teacher' ? revoked : null,
      },
    }] }));
    await page.route(`**/api/v1${endpoint}`, route => {
      if (route.request().method() === 'GET') return route.fulfill({ json: [] });
      expect(route.request().headers()['content-type']).toContain('multipart/form-data');
      const body = route.request().postData()!;
      expect(body).toContain('name="signature"');
      expect(body).toContain('"studentId":7');
      if (scope === 'teacher') expect(body).toContain(`"reissueOf":"${revoked}"`);
      else expect(body).not.toContain('"reissueOf"');
      return route.fulfill({ json: {} });
    });
    await page.goto(endpoint);
    const action = scope === 'teacher' ? 'Reissue certificate' : 'Issue certificate';
    await page.getByText(action, { exact: true }).click();
    if (scope === 'admin') {
      await page.getByLabel(/Signature image/).setInputFiles({
        name: 'teacher.png', mimeType: 'image/png', buffer: Buffer.from('upload fixture'),
      });
    } else {
      await page.getByRole('combobox', { name: 'Teacher signature', exact: true }).selectOption('draw');
      const pad = page.locator('.certificate-signature-pad');
      await pad.scrollIntoViewIfNeeded();
      const box = (await pad.boundingBox())!;
      await page.mouse.move(box.x + 15, box.y + 18);
      await page.mouse.down();
      await page.mouse.move(box.x + 100, box.y + 35, { steps: 3 });
      await page.mouse.up();
    }
    await page.getByRole('checkbox', { name: 'I’m authorized to use this signature.' }).check();
    page.once('dialog', dialog => dialog.accept());
    const request = page.waitForRequest(r => r.method() === 'POST' && r.url().endsWith(endpoint));
    await page.getByRole('button', { name: `Confirm ${action.toLowerCase()}` }).click();
    await request;
  });
}

test('a revoked certificate cannot verify and clears a previous successful result', async ({ page }) => {
  await page.route('**/api/v1/certificates/verify?*', route =>
    route.request().url().endsWith(revoked) ? route.fulfill({ status: 404, json: {} })
      : route.fulfill({ json: { courseTitle: 'Course fixture', issuedAt: '2026-12-14T00:00:00Z', revoked: false } }));
  await page.goto('/certificates/verify');
  await page.getByLabel('Certificate ID').fill('66b65daa-84cc-4777-a852-5697aa63eb24');
  await page.getByRole('button', { name: 'Verify certificate' }).click();
  await expect(page.getByText(/Course fixture · Valid/)).toBeVisible();
  await page.getByLabel('Certificate ID').fill(revoked);
  await page.getByRole('button', { name: 'Verify certificate' }).click();
  await expect(page.getByRole('alert')).toContainText('Certificate could not be verified');
  await expect(page.getByText(/Course fixture · Valid/)).toHaveCount(0);
});
