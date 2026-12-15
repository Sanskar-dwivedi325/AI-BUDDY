import { expect, test } from '@playwright/test';

const criterion = { completed: 0, total: 0, required: null };
const revoked = '8db362c7-9900-4a86-ab3e-65d64c92af32';

for (const scope of ['admin', 'teacher'] as const) {
  test(`${scope} can draw a signature to ${scope === 'admin' ? 'issue' : 'reissue'}`, async ({ page }) => {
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
    await expect(page.locator('input[type="file"]')).toHaveCount(0);
    const pad = page.locator('.certificate-signature-pad');
    await pad.scrollIntoViewIfNeeded();
    const box = (await pad.boundingBox())!;
    await page.mouse.move(box.x + 15, box.y + 18);
    await page.mouse.down();
    await page.mouse.move(box.x + 100, box.y + 35, { steps: 3 });
    await page.mouse.up();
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
  await page.goto('/certificates/verify?id=66b65daa-84cc-4777-a852-5697aa63eb24');
  await expect(page.getByText('Valid certificate', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Verify certificate' })).toHaveCount(0);
  await page.goto(`/certificates/verify?id=${revoked}`);
  await expect(page.getByRole('alert')).toContainText('invalid or has been revoked');
  await expect(page.getByText('Valid certificate', { exact: true })).toHaveCount(0);
});

test('an uploaded signature can be zoomed, centered and applied before issuing', async ({ page }) => {
  const endpoint = '/teacher/courses/8/certificates';
  await page.route('**/api/v1/**', route => route.fulfill({ json: [] }));
  await page.route('**/api/v1/teacher/session', route => route.fulfill({ json: {
    id: 1, role: 'TEACHER', name: 'Teacher fixture', status: 'ACTIVE',
  } }));
  await page.route('**/api/v1/auth/csrf', route => route.fulfill({ json: { token: 'test', headerName: 'X-Test' } }));
  await page.route(`**/api/v1${endpoint}/candidates?*`, route => route.fulfill({ json: [{
    id: 7, name: 'Test student', eligibility: { status: 'ELIGIBLE', meetsCriteria: true,
      assignments: criterion, quizzes: criterion, videos: criterion, liveAttendance: criterion },
  }] }));
  await page.route(`**/api/v1${endpoint}`, route => route.fulfill({ json: route.request().method() === 'GET' ? [] : {} }));
  await page.goto(endpoint);
  await page.getByText('Issue certificate', { exact: true }).click();
  await page.getByRole('combobox', { name: 'Signature method' }).selectOption('upload');
  const png = await page.evaluate(() => {
    const image = document.createElement('canvas');
    image.width = 96;
    image.height = 32;
    const context = image.getContext('2d')!;
    context.fillStyle = '#fff';
    context.fillRect(0, 0, 96, 32);
    context.fillStyle = '#21202a';
    context.fillRect(50, 15, 35, 5);
    return image.toDataURL('image/png').split(',')[1];
  });
  await page.getByLabel('Signature image').setInputFiles({
    name: 'signature.png', mimeType: 'image/png', buffer: Buffer.from(png, 'base64'),
  });
  const zoom = page.getByRole('slider', { name: /Zoom/ });
  await zoom.fill('75');
  await page.getByRole('slider', { name: 'Move left or right' }).fill('20');
  await page.getByRole('button', { name: 'Center signature' }).click();
  await expect(page.getByRole('slider', { name: 'Move left or right' })).toHaveValue('0');
  await page.getByRole('button', { name: 'Apply adjustments' }).click();
  await expect(page.getByText('Signature adjustments applied.')).toBeVisible();
  await page.getByRole('checkbox', { name: /authorized to use/ }).check();
  page.once('dialog', dialog => dialog.accept());
  const request = page.waitForRequest(item => item.method() === 'POST' && item.url().endsWith(endpoint));
  await page.getByRole('button', { name: 'Confirm issue certificate' }).click();
  expect((await request).postData()).toContain('name="signature"; filename="signature.png"');
});
