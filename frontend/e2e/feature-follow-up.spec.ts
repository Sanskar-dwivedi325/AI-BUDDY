import { expect, test } from '@playwright/test';
import type { Page } from '@playwright/test';

test.use({ timezoneId: 'America/Los_Angeles' });

async function workspace(page: Page, role: 'STUDENT' | 'TEACHER' | 'ADMIN') {
  await page.route('**/api/v1/**', route => route.fulfill({ json: [] }));
  for (const path of ['/auth/me', `/${role.toLowerCase()}/session`]) {
    await page.route(`**/api/v1${path}`, route => route.fulfill({
      json: { id: 1, role, name: 'Profile fixture', email: 'fixture@example.invalid', status: 'ACTIVE' },
    }));
  }
  await page.route('**/api/v1/auth/csrf', route => route.fulfill({ json: { token: 'fixture', headerName: 'X-Test' } }));
}

for (const role of ['STUDENT', 'TEACHER', 'ADMIN'] as const) {
  test(`${role.toLowerCase()} profile validates email and country-specific phone before saving`, async ({ page }) => {
    await workspace(page, role);
    const details = { name: 'Profile fixture', email: 'fixture@example.invalid', phone: null, contactEmail: null };
    let saves = 0;
    await page.route('**/api/v1/auth/profile', route => {
      if (route.request().method() === 'GET') return route.fulfill({ json: details });
      saves++;
      expect(route.request().postData()).toContain('+442079460958');
      return route.fulfill({ json: { ...details, phone: '+442079460958', contactEmail: 'contact@example.invalid' } });
    });
    await page.goto('/account/profile');
    await page.getByLabel('Contact email', { exact: true }).fill('abc@com');
    await page.getByRole('button', { name: 'Save profile' }).click();
    await expect(page.getByLabel('Contact email', { exact: true })).toBeFocused();
    expect(saves).toBe(0);
    await page.getByLabel('Contact email', { exact: true }).fill('contact@example.invalid');
    await page.getByLabel('Phone country').selectOption('GB');
    await page.getByLabel('Phone number').fill('123');
    await page.getByRole('button', { name: 'Save profile' }).click();
    await expect(page.getByRole('alert')).toContainText('valid phone number');
    await page.getByLabel('Phone number').fill('020 7946 0958');
    await page.getByRole('button', { name: 'Save profile' }).click();
    await expect(page.getByText('Profile saved.')).toBeVisible();
    expect(saves).toBe(1);
  });
}

test('quiz waits for Start, then resumes against the original deadline and displays automatic submission', async ({ page }) => {
  await workspace(page, 'STUDENT');
  const path = '/student/courses/8/quizzes/5';
  let starts = 0;
  const timer = { id: 6, deadline: '2026-12-15T12:30:00Z', score: null, total: 2,
    timedOut: false, submitted: false, questions: [{ prompt: 'Pick an answer', options: ['A', 'B'] }], answers: {} };
  await page.route(`**/api/v1${path}`, route => route.fulfill({ json: {
    quiz: { title: 'Timed practice', durationMinutes: 30, maxAttempts: 1 }, attemptsUsed: 0, inProgress: false,
  } }));
  await page.route(`**/api/v1${path}/attempts`, route => {
    starts++;
    return route.fulfill({ json: { ...timer, serverTime: '2026-12-15T12:00:00Z' } });
  });
  let reads = 0;
  await page.route('**/api/v1/student/courses/8/attempts/6', route => {
    reads++;
    const expired = reads > 2;
    return route.fulfill({ json: { ...timer, timedOut: expired, submitted: expired, score: expired ? 0 : null,
      serverTime: reads === 1 ? '2026-12-15T12:00:00Z' : '2026-12-15T12:29:59Z' } });
  });
  await page.goto(path);
  await expect(page.getByRole('heading', { name: 'Time limit: 30 minutes' })).toBeVisible();
  expect(starts).toBe(0);
  await page.getByRole('button', { name: 'Start quiz' }).click();
  await expect(page.getByText(/Time remaining: (29|30)m/)).toBeVisible();
  await page.reload();
  await expect(page.getByText('Time expired. Your saved answers were submitted automatically.')).toBeVisible();
  await expect(page.getByText('Score: 0 / 2')).toBeVisible();
  expect(starts).toBe(1);
});

test('maintenance is previewed and confirmed separately, and the dashboard shows the configured schedule', async ({ page }, info) => {
  await workspace(page, 'ADMIN');
  await page.route('**/api/v1/admin/dashboard', route => route.fulfill({ json: {
    courses: 0, students: 0, teachers: 0, recentCourses: [], recentTeachers: [], activity: [], studentMetrics: null,
  } }));
  await page.route('**/api/v1/admin/analytics', route => route.fulfill({ json: {
    metrics: { students: 0, present: 0, absent: 0, unmarked: 0, completedLessons: 0, lessons: 0,
      submittedQuizzes: 0, quizzes: 0, submittedAssignments: 0, releasedAssignments: 0,
      assignments: 0, averageQuizPercent: null, averageAssignmentPercent: null },
    teaching: { assigned: 0, unassigned: 0 },
  } }));
  let sent = 0;
  let items: unknown[] = [];
  await page.route('**/api/v1/admin/maintenance', route => {
    if (route.request().method() === 'GET') return route.fulfill({ json: items });
    sent++;
    const { requestId, announcement } = route.request().postDataJSON();
    expect(announcement.description).toBe('Save your work before the service window.');
    expect(announcement.timezone).toBe('Asia/Kolkata');
    expect(announcement.startsAt).toBe('2029-12-15T12:30:00.000Z');
    expect(announcement.endsAt).toBe('2029-12-15T13:30:00.000Z');
    const item = { ...announcement, id: requestId, status: 'UPCOMING', version: 1, publishedAt: new Date().toISOString() };
    items = [item];
    return route.fulfill({ json: item });
  });
  await page.route('**/api/v1/maintenance', route => route.fulfill({ json: items }));
  await page.goto('/admin/maintenance');
  await page.getByLabel('Title', { exact: true }).fill('Database maintenance');
  await page.getByLabel('Description', { exact: true }).fill('Save your work before the service window.');
  await page.getByLabel('Maintenance start').fill('2029-12-15T18:00');
  await page.getByLabel('Maintenance end').fill('2029-12-15T19:00');
  await page.getByRole('button', { name: 'Preview announcement' }).click();
  const preview = page.getByRole('region', { name: 'Announcement preview' });
  await expect(preview).toContainText(/6:00\s*pm IST/i);
  expect(sent).toBe(0);
  for (const [width, height] of [[1600, 1000], [1440, 900]]) {
    await page.setViewportSize({ width, height });
    await page.screenshot({ fullPage: true, path: info.outputPath(`maintenance-preview-${width}.png`) });
  }
  await preview.getByRole('button', { name: 'Confirm and publish' }).click();
  await expect(page.getByRole('heading', { name: /Database maintenance/, level: 2 })).toBeVisible();
  expect(sent).toBe(1);
  await page.goto('/admin');
  await expect(page.getByRole('heading', { name: 'Platform overview' })).toBeVisible();
  await expect(page.getByRole('region', { name: 'Scheduled maintenance' })).toContainText('Upcoming maintenance: Database maintenance');
});

test('a timed Forms quiz hides the responder link until the student starts', async ({ page }) => {
  await workspace(page, 'STUDENT');
  const root = '/student/courses/8';
  const responder = 'https://forms.gle/test-responder';
  const assignment = { id: 17, title: 'Timed Forms quiz', instructions: '', dueAt: null, maxMarks: 10,
    durationMinutes: 20, published: true, kind: 'QUIZ', formUrl: null, hasAttachment: false };
  await page.route(`**/api/v1${root}/assignments`, route => route.fulfill({ json: [assignment] }));
  await page.route(`**/api/v1${root}/progress`, route => route.fulfill({ json: {
    lessons: 0, completed: 0, quizzes: 1, quizzesSubmitted: 0, present: 0, absent: 0, unmarked: 0,
  } }));
  await page.route(`**/api/v1${root}/assignments/17/quiz-attempt`, route => {
    const started = route.request().method() === 'POST';
    return route.fulfill({ json: { deadline: started ? '2026-12-15T12:20:00Z' : null,
      serverTime: '2026-12-15T12:00:00Z', submitted: false, timedOut: false, canStart: !started,
      formUrl: started ? responder : null, instructions: started ? 'Answer in Google Forms.' : null } });
  });
  await page.goto(`${root}/assessments#quizzes`);
  await page.getByText('Open timed quiz', { exact: true }).click();
  await expect(page.getByText(/You have 20 minutes/)).toBeVisible();
  await expect(page.getByRole('link', { name: 'Open Google Form' })).toHaveCount(0);
  await page.getByRole('button', { name: 'Start quiz' }).click();
  await expect(page.getByRole('link', { name: 'Open Google Form' })).toHaveAttribute('href', responder);
  await expect(page.getByRole('button', { name: 'Confirm Google Form submission' })).toBeVisible();
});

test('a live notification automatically closes its toast but stays unread', async ({ page }) => {
  await workspace(page, 'STUDENT');
  const notice = { id: 4, label: 'New quiz', target: '/student/courses/8/quizzes/5',
    detail: 'Review quiz', read: false };
  const snapshot = (unread: number, notices: unknown[]) =>
    `event: notifications\ndata: ${JSON.stringify({ unread, notices })}\n\n`;
  await page.route('**/api/v1/notifications/events', route => route.fulfill({
    contentType: 'text/event-stream', body: snapshot(0, []) + snapshot(1, [notice]),
  }));
  await page.route('**/api/v1/notifications/unread', route => route.fulfill({ json: { count: 1, unread: true } }));
  await page.goto('/notifications');
  const toast = page.locator('.notification-toast');
  await expect(toast).toContainText('Review quiz');
  await expect(toast.getByRole('link', { name: 'View update' })).toHaveAttribute('href', notice.target);
  await expect(page.locator('.notification-count')).toHaveText('1');
  await expect(toast).toHaveCount(0, { timeout: 4500 });
  await expect(page.locator('.notification-count')).toHaveText('1');
});

for (const role of ['TEACHER', 'ADMIN'] as const) {
  test(`${role.toLowerCase()} can preview and request a download of an issued certificate`, async ({ page }) => {
    await workspace(page, role);
    const endpoint = `/${role.toLowerCase()}/courses/8/certificates`;
    const id = '66b65daa-84cc-4777-a852-5697aa63eb24';
    await page.route(`**/api/v1${endpoint}`, route => route.fulfill({ json: [
      { id, courseTitle: 'Course fixture', issuedAt: '2026-12-14T00:00:00Z', revoked: false },
    ] }));
    await page.route(`**/api/v1${endpoint}/${id}/download`, route => route.fulfill({
      json: { url: new URL('/issued-certificate.pdf', route.request().url()).href },
    }));
    await page.route('**/issued-certificate.pdf', route => route.fulfill({
      contentType: 'application/pdf', body: certificateFixture(),
    }));
    await page.goto(endpoint);
    const download = page.getByRole('button', { name: 'Request certificate download' });
    const preview = page.getByRole('button', { name: 'Preview certificate' });
    const downloadBox = await download.boundingBox();
    const previewBox = await preview.boundingBox();
    expect(previewBox!.x - downloadBox!.x - downloadBox!.width).toBeGreaterThan(5);
    await page.getByRole('button', { name: 'Preview certificate' }).click();
    await expect(page.getByTitle('Issued certificate PDF preview')).toHaveAttribute('src', /^blob:/);
    await page.getByRole('button', { name: 'Close preview' }).click();
    await page.getByRole('button', { name: 'Request certificate download' }).click();
    await expect(page.getByRole('link', { name: 'Download certificate PDF' })).toHaveAttribute('href', /\/issued-certificate.pdf$/);
  });
}

test('a teacher can save a private signature and choose it when issuing', async ({ page }) => {
  await workspace(page, 'TEACHER');
  let saved = false;
  const signature = '/teacher/certificates/signature';
  await page.route(`**/api/v1${signature}`, route => {
    if (route.request().method() === 'GET') return route.fulfill({ json: { saved } });
    expect(route.request().method()).toBe('PUT');
    expect(route.request().postData()).toContain('name="signature"');
    saved = true;
    return route.fulfill({ status: 204 });
  });
  await page.goto('/teacher/certificates');
  await expect(page.getByRole('button', { name: 'Upload signature' })).toBeVisible();
  const pad = page.locator('.certificate-signature-pad');
  await pad.scrollIntoViewIfNeeded();
  const box = (await pad.boundingBox())!;
  await page.mouse.move(box.x + 15, box.y + 18);
  await page.mouse.down();
  await page.mouse.move(box.x + 100, box.y + 35, { steps: 3 });
  await page.mouse.up();
  await page.getByRole('button', { name: 'Align on certificate' }).click();
  await page.getByRole('checkbox', { name: /authorized to use this signature/ }).check();
  await page.getByRole('button', { name: 'Save signature' }).click();
  await expect(page.getByRole('button', { name: 'Replace saved signature' })).toBeVisible();

  const course = '/teacher/courses/8/certificates';
  const empty = { completed: 0, total: 0, required: null };
  await page.route(`**/api/v1${course}/candidates?*`, route => route.fulfill({ json: [{
    id: 9, name: 'Eligible Learner', eligibility: {
      status: 'ELIGIBLE', meetsCriteria: true, assignments: empty, quizzes: empty, videos: empty, liveAttendance: empty,
    },
  }] }));
  await page.route(`**/api/v1${course}`, route =>
    route.request().method() === 'GET' ? route.fulfill({ json: [] }) : route.fulfill({ json: {} }));
  await page.goto(course);
  await page.getByText('Issue certificate', { exact: true }).click();
  await expect(page.getByRole('button', { name: 'Use saved signature' })).toHaveAttribute('aria-pressed', 'true');
  await expect(page.getByRole('checkbox', { name: /authorized to use this signature/ })).toHaveCount(0);
  page.once('dialog', dialog => dialog.accept());
  const issuance = page.waitForRequest(request => request.method() === 'POST' && request.url().endsWith(course));
  await page.getByRole('button', { name: 'Confirm issue certificate' }).click();
  const body = (await issuance).postData();
  expect(body).toContain('"useSavedSignature":true');
  expect(body).not.toContain('name="signature"');
});

function certificateFixture() {
  let pdf = '%PDF-1.4\n';
  const offsets = [0];
  const objects = [
    '<< /Type /Catalog /Pages 2 0 R >>',
    '<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
    '<< /Type /Page /Parent 2 0 R /MediaBox [0 0 792 612] /Resources << >> >>',
  ];
  for (const object of objects) {
    offsets.push(pdf.length);
    pdf += `${offsets.length - 1} 0 obj\n${object}\nendobj\n`;
  }
  const xref = pdf.length;
  pdf += 'xref\n0 4\n0000000000 65535 f \n';
  pdf += offsets.slice(1).map(offset => `${String(offset).padStart(10, '0')} 00000 n \n`).join('');
  return pdf + `trailer\n<< /Size 4 /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`;
}
