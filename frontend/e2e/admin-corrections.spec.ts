import { expect, test } from '@playwright/test';
import type { Page } from '@playwright/test';

const base = '/admin/courses/8';
const course = {
  id: 8, title: 'Course fixture', code: 'FIX', category: 'Technical', cover: 'CODE',
  description: 'Course description', status: 'PUBLISHED', version: 2, enrollmentOpen: true,
  certificateCriteria: { assignments: 80, quizzes: null, videos: 90, liveAttendance: null },
};
const result = { completed: 1, total: 2, required: 80 };
const eligibility = {
  status: 'NOT_ELIGIBLE', policy: 'PERCENTAGE', assignments: result, quizzes: result,
  videos: result, liveAttendance: result, issuedAt: null,
};

async function session(page: Page, role: 'admin' | 'teacher' | 'student') {
  await page.route(`**/api/v1/${role}/session`, route => route.fulfill({ json: {
    id: 1, name: 'Account fixture', role: role.toUpperCase(), email: 'account@example.invalid', status: 'ACTIVE',
  } }));
  await page.route('**/api/v1/auth/csrf', route => route.fulfill({ json: {
    token: 'fixture', headerName: 'X-CSRF-TOKEN',
  } }));
}

test('admin edits percentage rules and confirms account disable and enable separately', async ({ page }, info) => {
  await session(page, 'admin');
  await page.route(`**/api/v1${base}`, async route => {
    if (route.request().method() === 'PUT') {
      expect(route.request().postDataJSON()).toMatchObject({ version: 2, course: {
        certificateCriteria: { assignments: 75, quizzes: null, videos: 90, liveAttendance: null },
      } });
    }
    await route.fulfill({ json: course });
  });
  await page.route(`**/api/v1${base}/lessons?*`, route => route.fulfill({ json: [] }));
  await page.goto(`${base}/edit`);
  await expect(page.getByRole('group', { name: 'Certificate eligibility' })).toBeVisible();
  await expect(page.getByLabel('Required % for quiz completion')).toBeDisabled();
  await page.getByLabel('Required % for assignment completion').fill('75');
  for (const size of [{ width: 1600, height: 1000 }, { width: 1440, height: 900 }]) {
    await page.setViewportSize(size);
    await page.screenshot({ path: info.outputPath(`course-edit-${size.width}.png`), fullPage: true });
  }
  await page.getByRole('button', { name: 'Save changes' }).click();
  await expect(page).toHaveURL(base);

  let status = 'ACTIVE';
  await page.route('**/api/v1/admin/students/13', route => route.fulfill({ json: {
    profile: { id: 13, name: 'Fixture Student', status }, enrollments: [],
  } }));
  await page.route('**/api/v1/admin/users/13/profile', route => route.fulfill({ json: {
    name: 'Fixture Student', email: 'student@example.invalid', phone: null, contactEmail: null,
  } }));
  await page.route('**/api/v1/admin/users/13/audit', route => route.fulfill({ json: [] }));
  await page.route('**/api/v1/admin/users/13/disable', route => {
    status = 'DISABLED';
    return route.fulfill({ status: 204 });
  });
  await page.route('**/api/v1/admin/users/13/enable', route => {
    status = 'ACTIVE';
    return route.fulfill({ status: 204 });
  });
  await page.goto('/admin/students/13');
  page.once('dialog', dialog => dialog.dismiss());
  await page.getByRole('button', { name: 'Disable account' }).click();
  await expect(page.getByRole('button', { name: 'Disable account' })).toBeEnabled();
  page.once('dialog', dialog => dialog.accept());
  await page.getByRole('button', { name: 'Disable account' }).click();
  await expect(page.getByRole('button', { name: 'Enable account' })).toBeVisible();
  page.once('dialog', dialog => dialog.accept());
  await page.getByRole('button', { name: 'Enable account' }).click();
  await expect(page.getByRole('button', { name: 'Disable account' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Delete account permanently' })).toBeVisible();
});

test('teacher sees separate student metrics and cannot choose an override', async ({ page }) => {
  await session(page, 'teacher');
  const path = '/teacher/courses/8';
  await page.route(`**/api/v1${path}/students/13/learning`, route => route.fulfill({ json: {
    eligibility, attendance: [{ id: 1, title: 'Live lecture', status: 'PRESENT' }],
    videos: [{ id: 1, title: 'Recorded lesson', status: 'NOT_COMPLETED' }],
  } }));
  await page.route(`**/api/v1${path}/certificates/candidates?*`, route => route.fulfill({ json: [
    { id: 13, name: 'Fixture Student', eligibility },
    { id: 14, name: 'Eligible Student', eligibility: { ...eligibility, status: 'ELIGIBLE' } },
  ] }));
  await page.goto(`${path}/students/13/learning`);
  await expect(page.getByRole('heading', { name: 'Live lecture attendance' })).toBeVisible();
  await expect(page.getByText('100% · 1 of 1 marked lectures attended')).toBeVisible();
  await expect(page.getByText('0% · 0 of 1 videos completed')).toBeVisible();
  await page.goto(`${path}/certificates`);
  await expect(page.getByRole('button', { name: /override/i })).toHaveCount(0);
  await expect(page.getByText('Issue certificate', { exact: true })).toHaveCount(1);
});

test('student eligibility is not an issued certificate or an issuance action', async ({ page }) => {
  await session(page, 'student');
  await page.route('**/api/v1/student/courses/8/certificates/status', route => route.fulfill({ json: {
    ...eligibility, status: 'ELIGIBLE',
  } }));
  await page.route('**/api/v1/student/courses/8/certificates', route => route.fulfill({ json: [] }));
  await page.goto('/student/courses/8/certificates');
  await expect(page.getByText('Eligible – Pending Issuance')).toBeVisible();
  await expect(page.getByText('No certificates issued.')).toBeVisible();
  await expect(page.getByRole('button', { name: /issue certificate/i })).toHaveCount(0);
});
