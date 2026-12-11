import { expect, test } from '@playwright/test';
import type { Page } from '@playwright/test';

const teacher = { id: 15, name: 'Example teacher', email: 'teacher@example.invalid', role: 'TEACHER', status: 'ACTIVE' };
const courses = [
  { id: 8, title: 'Computer Networks', code: 'CN', cover: 'CODE', category: 'Technical', status: 'PUBLISHED' },
  { id: 7, title: 'Database', code: 'DB', cover: 'DATABASE', category: 'Technical', status: 'PUBLISHED' },
];

async function teacherSession(page: Page) {
  await page.route('**/api/v1/teacher/session', route => route.fulfill({ json: teacher }));
  await page.route('**/api/v1/auth/csrf', route => route.fulfill({ json: { headerName: 'X-CSRF-TOKEN', token: 'fixture' } }));
}

test('the teacher carousel rotates, swipes, and the course artwork opens its card', async ({ page }) => {
  await teacherSession(page);
  await page.clock.install();
  await page.route('**/api/v1/teacher/dashboard', route => route.fulfill({ json: {
    courses: 2, students: 0, recentCourses: courses.slice(0, 1), studentMetrics: null,
  } }));
  await page.route(/\/api\/v1\/teacher\/courses(?:\?.*)?$/, route => route.fulfill({ json: courses }));
  await page.route('**/api/v1/teacher/courses/8', route => route.fulfill({ json: courses[0] }));
  await page.goto('/teacher');
  const carousel = page.getByRole('region', { name: 'Assigned course carousel' });
  await expect(carousel.getByRole('heading')).toHaveText('Computer Networks');
  await expect(carousel.getByRole('button', { name: 'Next course' })).toBeVisible();
  await page.clock.runFor(1050);
  await expect(carousel.getByRole('heading')).toHaveText('Database');
  await carousel.locator('.dashboard-hero').evaluate(element => {
    const gesture = (type: 'touchstart' | 'touchend', x: number) => {
      const touch = new Touch({ identifier: 1, target: element, clientX: x, clientY: 70 });
      element.dispatchEvent(new TouchEvent(type, { bubbles: true, touches: type === 'touchstart' ? [touch] : [],
        changedTouches: [touch] }));
    };
    gesture('touchstart', 120);
    gesture('touchend', 40);
  });
  await expect(carousel.getByRole('heading')).toHaveText('Computer Networks');
  await page.goto('/teacher/courses');
  await page.locator('.course-card').filter({ hasText: 'Computer Networks' }).click({ position: { x: 20, y: 25 } });
  await expect(page).toHaveURL(/\/teacher\/courses\/8$/);
});

test('attendance cards open the lecture, and manual marks go to the existing review', async ({ page }) => {
  await teacherSession(page);
  const base = '/teacher/courses/8/live/4/attendance';
  const roster = [{ studentId: 17, name: 'Example Student', status: 'UNMARKED' }];
  await page.route('**/api/v1/teacher/attendance/lectures', route => route.fulfill({ json: [{
    id: 4, courseId: 8, courseTitle: courses[0].title, title: 'Network lecture',
    beginsAt: '2026-12-12T08:00:00Z', durationMinutes: 60, status: 'SCHEDULED',
  }] }));
  await page.route('**/api/v1/teacher/courses', route => route.fulfill({ json: courses }));
  await page.route(`**/api/v1${base}`, route => route.fulfill({ json: roster }));
  await page.route(`**/api/v1${base}/manual?*`, route => route.fulfill({ json: roster }));
  const preview = { id: 100, version: 0, state: 'REVIEW', rows: [
    { row: 1, identifier: '17', studentId: 17, previous: null, proposed: 'PRESENT', resolution: 'MATCHED', issue: null },
  ] };
  await page.route(`**/api/v1${base}/manual`, route => {
    expect(route.request().postDataJSON()).toEqual({ marks: [{ studentId: 17, status: 'PRESENT' }] });
    return route.fulfill({ json: preview });
  });
  await page.route(`**/api/v1${base}/imports/100`, route => route.fulfill({ json: preview }));
  await page.goto('/teacher/attendance');
  await page.getByRole('link', { name: /Network lecture/ }).click({ position: { x: 10, y: 10 } });
  await expect(page.getByRole('heading', { name: 'Published attendance' })).toBeVisible();
  await page.getByLabel('Mark for Example Student (17)').selectOption('PRESENT');
  await page.getByRole('button', { name: 'Review selected marks' }).click();
  await expect(page.getByRole('heading', { name: 'Review attendance changes' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Publish attendance' })).toBeVisible();
});

test('the student Continue learning banner rotates each second and supports manual navigation', async ({ page }) => {
  await page.clock.install();
  await page.route('**/api/v1/student/session', route => route.fulfill({ json: { ...teacher, role: 'STUDENT' } }));
  await page.route('**/api/v1/student/dashboard', route => route.fulfill({ json: {
    courses: courses.length, recentCourses: courses, studentMetrics: null,
  } }));
  await page.route('**/api/v1/student/courses?before=0', route => route.fulfill({ json: courses }));
  await page.goto('/student');
  const banner = page.getByRole('region', { name: 'Continue learning carousel' });
  await expect(banner.getByRole('heading')).toHaveText('Computer Networks');
  await page.clock.runFor(1050);
  await expect(banner.getByRole('heading')).toHaveText('Database');
  await banner.getByRole('button', { name: 'Previous course' }).click();
  await expect(banner.getByRole('link', { name: 'Open course' })).toHaveAttribute('href', '/student/courses/8');
});

test('lesson creation offers video upload immediately and lecture scheduling requires a link', async ({ page }) => {
  await teacherSession(page);
  await page.route('**/api/v1/teacher/courses/8/live', route => route.fulfill({ json: [{
    id: 4, title: 'Network lecture', beginsAt: '2026-12-12T08:00:00Z', durationMinutes: 60, status: 'SCHEDULED',
  }] }));
  await page.route('**/api/v1/teacher/courses/8/live/4/recordings', route => route.fulfill({ json: [] }));
  await page.goto('/teacher/courses/8/lessons/new');
  await expect(page.getByLabel(/Video file/)).toBeVisible();
  await page.goto('/teacher/courses/8/live');
  await expect(page.getByLabel('Meeting link')).toHaveAttribute('required', '');
  await expect(page.getByRole('checkbox')).toHaveCount(0);
  await page.getByText('Upload or manage lecture video').click();
  await expect(page.getByRole('button', { name: 'Upload lecture video' })).toBeVisible();
});

test('the new login shows the displaced device and a revoked workspace returns to sign-in', async ({ page }) => {
  await teacherSession(page);
  await page.route('**/api/v1/courses/popular', route => route.fulfill({ json: courses }));
  await page.route('**/api/v1/auth/login', route => route.fulfill({ json: {
    ...teacher, displacedDevice: 'Chrome on Android',
  } }));
  await page.route('**/api/v1/teacher/dashboard', route => route.fulfill({ json: {
    courses: 0, students: 0, recentCourses: [], studentMetrics: null,
  } }));
  await page.goto('/');
  await expect(page.getByRole('heading', { name: 'Popular courses' })).toBeVisible();
  await expect(page.getByText('Learn at your pace.', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Sign in' })).toHaveCount(0);
  await page.getByRole('link', { name: 'Sign in', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Popular courses' })).toHaveCount(0);
  await page.getByLabel('Email address').fill(teacher.email);
  await page.getByLabel('Password', { exact: true }).fill('fixture-password');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page.getByText('Previous device (Chrome on Android) was signed out successfully.')).toBeVisible();
  await page.getByRole('button', { name: 'Dismiss notification' }).click();
  await page.route('**/api/v1/teacher/session', route => route.fulfill({ status: 401 }));
  await page.evaluate(() => window.dispatchEvent(new Event('focus')));
  await expect(page).toHaveURL(/\/login\?session=ended$/);
});

test('public enrollment opens sign-in and resumes that course afterwards', async ({ page }) => {
  const student = { ...teacher, role: 'STUDENT', email: 'student@example.invalid' };
  const course = { ...courses[0], description: 'Course details', enrollmentOpen: true, enrolled: false };
  let signedIn = false;
  await page.route('**/api/v1/courses/8', route => route.fulfill({ json: course }));
  await page.route('**/api/v1/auth/csrf', route => route.fulfill({ json: { headerName: 'X-CSRF-TOKEN', token: 'fixture' } }));
  await page.route('**/api/v1/student/session', route => signedIn
    ? route.fulfill({ json: student }) : route.fulfill({ status: 401 }));
  await page.route('**/api/v1/auth/login', route => {
    signedIn = true;
    return route.fulfill({ json: student });
  });
  await page.goto('/courses/8');
  await page.getByRole('link', { name: 'Enroll now' }).click();
  await expect(page).toHaveURL(/\/login\?next=/);
  await page.getByLabel('Email address').fill(student.email);
  await page.getByLabel('Password', { exact: true }).fill('fixture-password');
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page).toHaveURL(/\/student\/courses\/8\/enroll$/);
  await expect(page.getByRole('button', { name: 'Confirm enrollment' })).toBeVisible();
});
