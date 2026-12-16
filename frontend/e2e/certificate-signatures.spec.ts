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
    await expect(page.getByRole('button', { name: 'Upload signature' })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Save signature' })).toHaveCount(0);
    const pad = page.locator('.certificate-signature-pad');
    await pad.scrollIntoViewIfNeeded();
    const box = (await pad.boundingBox())!;
    await page.mouse.move(box.x + 15, box.y + 18);
    await page.mouse.down();
    await page.mouse.move(box.x + 100, box.y + 35, { steps: 3 });
    await page.mouse.up();
    await page.getByRole('button', { name: 'Align on certificate' }).click();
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

test('a drawn signature keeps its demo placement when saved and reused for issuance', async ({ page }, info) => {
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
  let savedPng: Buffer | undefined;
  await page.route('**/api/v1/teacher/certificates/signature/image?*', route => {
    if (!savedPng) return route.fulfill({ status: 404 });
    return route.fulfill({ body: savedPng, contentType: 'image/png' });
  });
  await page.route('**/api/v1/teacher/certificates/signature', async route => {
    if (route.request().method() === 'GET') return route.fulfill({ json: { saved: !!savedPng } });
    expect(route.request().method()).toBe('PUT');
    const request = route.request();
    const body = await new Response(new Uint8Array(request.postDataBuffer()!), {
      headers: { 'content-type': request.headers()['content-type'] },
    }).formData();
    const file = body.get('signature') as File;
    savedPng = Buffer.from(await file.arrayBuffer());
    return route.fulfill({ status: 204 });
  });
  const issues: string[] = [];
  page.on('request', request => {
    if (request.method() === 'POST' && request.url().endsWith(endpoint)) issues.push(request.postData() ?? '');
  });
  await page.goto(endpoint);
  await page.getByText('Issue certificate', { exact: true }).click();
  await expect(page.getByRole('button', { name: 'Upload signature' })).toBeVisible();
  const align = page.getByRole('button', { name: 'Align on certificate' });
  await expect(align).toBeDisabled();
  const pad = page.locator('.certificate-signature-pad');
  await pad.scrollIntoViewIfNeeded();
  const padBox = (await pad.boundingBox())!;
  await page.mouse.move(padBox.x + 15, padBox.y + 18);
  await page.mouse.down();
  await page.mouse.move(padBox.x + 70, padBox.y + 38, { steps: 4 });
  await page.mouse.move(padBox.x + 135, padBox.y + 17, { steps: 4 });
  await page.mouse.up();
  await align.click();
  const preview = page.getByLabel('Signature placement on demo certificate');
  await expect(preview).toBeVisible();
  const paper = page.getByAltText(/Sample AI Buddy certificate/);
  await expect.poll(() => paper.evaluate((img: HTMLImageElement) => img.naturalWidth)).toBeGreaterThan(0);
  for (const [width, height] of [[1600, 1000], [1440, 900]]) {
    await page.setViewportSize({ width, height });
    const paperBox = (await paper.boundingBox())!;
    const previewBox = (await preview.boundingBox())!;
    expect((previewBox.x - paperBox.x) / paperBox.width).toBeCloseTo(122 / 792);
    expect((previewBox.y - paperBox.y) / paperBox.height).toBeCloseTo(399 / 612);
    await page.screenshot({ fullPage: true, path: info.outputPath(`signature-${width}.png`) });
  }
  const zoom = page.getByRole('slider', { name: /Zoom/ });
  await zoom.fill('75');
  await preview.focus();
  await preview.hover();
  await page.mouse.wheel(0, -70);
  await expect(zoom).toHaveValue('80');
  await page.mouse.wheel(0, 70);
  await expect(zoom).toHaveValue('75');
  const bounds = (await preview.boundingBox())!;
  await page.mouse.move(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2);
  await page.mouse.down();
  await page.mouse.move(bounds.x + bounds.width / 2 + 12, bounds.y + bounds.height / 2 + 4);
  await page.mouse.up();
  await expect(page.getByRole('slider', { name: 'Move left or right' })).not.toHaveValue('0');
  await page.getByRole('slider', { name: 'Move left or right' }).fill('20');
  await page.getByRole('button', { name: 'Center signature' }).click();
  await expect(page.getByRole('slider', { name: 'Move left or right' })).toHaveValue('0');
  await page.getByRole('slider', { name: 'Move left or right' }).fill('50');
  await page.getByRole('checkbox', { name: /authorized to use/ }).check();
  await page.getByRole('button', { name: 'Save signature', exact: true }).click();
  await expect(page.getByText('Signature saved privately. No certificate was issued.')).toBeVisible();
  expect(issues).toEqual([]);
  const placement = await preview.evaluate((canvas: HTMLCanvasElement) => canvas.toDataURL());
  await page.getByRole('button', { name: 'Use saved signature' }).click();
  const savedPreview = page.getByRole('img', { name: 'Your saved signature placement' });
  await expect.poll(() => savedPreview.evaluate((img: HTMLImageElement) => img.naturalWidth)).toBe(612);
  const samePlacement = await savedPreview.evaluate(async (saved: HTMLImageElement, expectedUrl) => {
    const expected = new Image();
    expected.src = expectedUrl;
    await expected.decode();
    const canvas = document.createElement('canvas');
    canvas.width = expected.width;
    canvas.height = expected.height;
    const context = canvas.getContext('2d')!;
    context.drawImage(expected, 0, 0);
    const expectedPixels = context.getImageData(0, 0, canvas.width, canvas.height).data;
    context.clearRect(0, 0, canvas.width, canvas.height);
    context.drawImage(saved, 0, 0);
    const savedPixels = context.getImageData(0, 0, canvas.width, canvas.height).data;
    return expectedPixels.every((value, index) => index % 4 !== 3 || value === savedPixels[index]);
  }, placement);
  expect(samePlacement).toBe(true);
  page.once('dialog', dialog => dialog.accept());
  const request = page.waitForRequest(item => item.method() === 'POST' && item.url().endsWith(endpoint));
  await page.getByRole('button', { name: 'Confirm issue certificate' }).click();
  const body = (await request).postData();
  expect(body).toContain('"useSavedSignature":true');
  expect(body).not.toContain('name="signature"');
});

test('staff review the cleaned upload before aligning and saving it', async ({ page }, info) => {
  const endpoint = '/teacher/certificates/signature';
  await page.route('**/api/v1/**', route => route.fulfill({ json: [] }));
  await page.route('**/api/v1/teacher/session', route => route.fulfill({ json: {
    id: 1, role: 'TEACHER', name: 'Teacher fixture', status: 'ACTIVE',
  } }));
  await page.route('**/api/v1/auth/csrf', route => route.fulfill({ json: { token: 'test', headerName: 'X-Test' } }));
  let saves = 0;
  await page.route(`**/api/v1${endpoint}`, route => {
    if (route.request().method() === 'GET') return route.fulfill({ json: { saved: saves > 0 } });
    expect(route.request().method()).toBe('PUT');
    expect(route.request().postData()).toContain('name="signature"; filename="signature.png"');
    saves++;
    return route.fulfill({ status: 204 });
  });
  await page.goto('/teacher/certificates#saved-signature');
  const file = page.getByLabel('Signature image file');
  const save = page.getByRole('button', { name: 'Save signature', exact: true });
  const placement = page.getByLabel('Signature placement on demo certificate');
  await file.setInputFiles({ name: 'unreadable.png', mimeType: 'image/png', buffer: Buffer.from('not an image') });
  await expect(page.getByRole('alert')).toContainText('could not be opened');
  await expect(save).toBeDisabled();
  const photo = await page.evaluate(() => {
    const canvas = document.createElement('canvas');
    canvas.width = 160;
    canvas.height = 70;
    const context = canvas.getContext('2d')!;
    context.fillStyle = '#bdb9b7';
    context.fillRect(0, 0, 160, 70);
    context.strokeStyle = '#202031';
    context.lineWidth = 5;
    context.beginPath();
    context.moveTo(30, 20);
    context.lineTo(60, 48);
    context.lineTo(132, 12);
    context.stroke();
    return canvas.toDataURL().split(',')[1];
  });
  const chooser = page.waitForEvent('filechooser');
  await page.getByRole('button', { name: 'Choose another image' }).click();
  await (await chooser).setFiles({ name: 'signature.png', mimeType: 'image/png', buffer: Buffer.from(photo, 'base64') });
  const cleaned = page.getByLabel('Signature with background removed');
  await expect(cleaned).toBeVisible();
  await expect.poll(() => cleaned.evaluate((canvas: HTMLCanvasElement) => {
    const pixels = canvas.getContext('2d')!.getImageData(0, 0, canvas.width, canvas.height).data;
    return pixels[3] === 0 && pixels.some((value, index) => index % 4 === 3 && value === 255);
  })).toBe(true);
  await expect(placement).toHaveCount(0);
  await expect(save).toBeDisabled();
  expect(saves).toBe(0);
  for (const [width, height] of [[1600, 1000], [1440, 900]]) {
    await page.setViewportSize({ width, height });
    await page.screenshot({ fullPage: true, path: info.outputPath(`background-review-${width}.png`) });
  }
  const approve = page.getByRole('button', { name: /Background looks good/ });
  await approve.click();
  await expect(placement).toBeVisible();
  await page.getByRole('button', { name: 'Back to background review' }).click();
  await expect(save).toBeDisabled();
  await expect(cleaned).toBeVisible();
  await approve.click();
  await page.getByRole('slider', { name: 'Move left or right' }).fill('30');
  await page.getByRole('checkbox', { name: /authorized to use/ }).check();
  await save.click();
  await expect(page.getByRole('button', { name: 'Replace saved signature' })).toBeVisible();
  expect(saves).toBe(1);
});
