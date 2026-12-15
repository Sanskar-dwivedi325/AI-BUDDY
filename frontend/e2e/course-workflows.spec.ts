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
  await page.route(url => url.pathname === '/api/v1/teacher/dashboard', route => route.fulfill({ json: {
    courses: 2, students: 0, lecturesToday: 0, recentCourses: courses.slice(0, 1), studentMetrics: null,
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
  await page.getByRole('combobox', { name: /^Mark for Example Student/ }).selectOption('PRESENT');
  await page.getByRole('button', { name: 'Review selected marks' }).click();
  await expect(page.getByRole('heading', { name: 'Review attendance changes' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Publish attendance' })).toBeVisible();
});

test('the student Continue learning banner rotates every two seconds and supports manual navigation', async ({ page }) => {
  await page.clock.install();
  await page.route('**/api/v1/student/session', route => route.fulfill({ json: { ...teacher, role: 'STUDENT' } }));
  await page.route('**/api/v1/student/dashboard', route => route.fulfill({ json: {
    courses: courses.length, recentCourses: courses, studentMetrics: null,
  } }));
  await page.route('**/api/v1/student/courses?before=0', route => route.fulfill({ json: courses }));
  await page.route('**/api/v1/student/courses/*/progress', route => route.fulfill({ json: {
    lessons: 1, completed: 0, quizzes: 0, quizzesSubmitted: 0, present: 0, absent: 0,
  } }));
  await page.goto('/student');
  const banner = page.getByRole('region', { name: 'Continue learning carousel' });
  await expect(page.getByRole('meter', { name: 'Lesson progress' })).toBeVisible();
  await expect(banner.getByRole('heading')).toHaveText('Computer Networks');
  await page.clock.runFor(2050);
  await expect(banner.getByRole('heading')).toHaveText('Database');
  await banner.getByRole('button', { name: 'Previous course' }).click();
  await expect(banner.getByRole('link', { name: 'Open course' })).toHaveAttribute('href', '/student/courses/8');
});

test('lesson creation offers video upload immediately and lecture scheduling requires a link', async ({ page }, info) => {
  await teacherSession(page);
  const lecture = { id: 4, courseId: 8, courseTitle: courses[0].title, title: 'Network lecture',
    beginsAt: '2026-12-12T08:00:00Z', durationMinutes: 60, status: 'SCHEDULED' };
  await page.route(url => url.pathname === '/api/v1/teacher/live/lectures', route => route.fulfill({ json: [lecture,
    ...[5, 6, 7].map(id => ({ ...lecture, id, title: `Network lecture ${id}` }))] }));
  await page.route('**/api/v1/teacher/courses/8/live/4', route => route.fulfill({ json: lecture }));
  await page.route(url => url.pathname === '/api/v1/teacher/courses', route => route.fulfill({ json: courses }));
  await page.route('**/api/v1/teacher/courses/8/live/4/recordings', route => route.fulfill({ json: [] }));
  await page.goto('/teacher/courses/8/lessons/new');
  await expect(page.getByLabel(/Video file/)).toBeVisible();
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/teacher/live');
  await expect(page.getByRole('option', { name: 'Computer Networks · CN' })).toBeAttached();
  await expect(page.getByLabel('Meeting link')).toHaveAttribute('required', '');
  await expect(page.getByRole('checkbox')).toHaveCount(0);
  const schedule = page.getByRole('list', { name: 'Scroll through your scheduled lectures' });
  await expect(schedule).toContainText('Computer Networks');
  expect(await schedule.evaluate(list => Math.round(list.clientHeight / list.firstElementChild!.getBoundingClientRect().height))).toBe(3);
  const scheduleBox = await schedule.boundingBox();
  const formBox = await page.getByLabel('Title', { exact: true }).boundingBox();
  expect(scheduleBox!.x).toBeGreaterThan(formBox!.x);
  await page.screenshot({ path: info.outputPath('schedule-1440x900.png') });
  await page.setViewportSize({ width: 1600, height: 1000 });
  await page.screenshot({ path: info.outputPath('schedule-1600x1000.png') });
  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
  await schedule.focus();
  await schedule.press('End');
  await expect.poll(() => schedule.evaluate(list => list.scrollTop)).toBeGreaterThan(0);
  await schedule.getByRole('link', { name: /^Network lecture Computer Networks/ }).click();
  await expect(page).toHaveURL(/\/teacher\/courses\/8\/live\/4$/);
  await page.getByText('Upload or manage lecture video').click();
  await expect(page.getByRole('button', { name: 'Upload lecture video' })).toBeVisible();
});

test('course hub opens the lecture video folder directly and exposes attendance and assessments', async ({ page }) => {
  await teacherSession(page);
  await page.route('**/api/v1/teacher/courses/8', route => route.fulfill({ json: courses[0] }));
  await page.route(url => url.pathname === '/api/v1/teacher/courses/8/lessons', route => route.fulfill({ json: [] }));
  await page.route(url => url.pathname === '/api/v1/teacher/courses/8/lecture-videos', route => route.fulfill({ json: [
    { id: 15, title: 'Network lecture replay', status: 'PUBLISHED' },
  ] }));
  await page.goto('/teacher/courses/8');
  const tasks = page.getByRole('navigation', { name: 'Course tasks' });
  await expect(tasks.getByRole('link', { name: 'Attendance' })).toHaveAttribute('href', '/teacher/courses/8/live?view=attendance');
  await expect(tasks.getByRole('link', { name: 'Quizzes' })).toHaveAttribute('href', '/teacher/courses/8/assessments#quizzes');
  await tasks.getByRole('link', { name: 'Live lectures', exact: true }).click();
  await expect(page.getByRole('link', { name: /Network lecture replay/ })).toHaveAttribute('href', '/teacher/courses/8/lessons/15');
});

test('teacher can set quiz points and switch a manual quiz to Google Forms', async ({ page }) => {
  await teacherSession(page);
  const base = '/teacher/courses/8';
  await page.route(`**/api/v1${base}/assignments`, route => route.fulfill({ json: [] }));
  await page.route(`**/api/v1${base}/quizzes`, route => route.fulfill({ json: [] }));
  await page.goto(`${base}/assessments#quizzes`);
  await page.getByText('Upload quiz or use Google Forms', { exact: true }).click();
  const quiz = page.locator('#quizzes');
  await quiz.getByRole('combobox', { name: 'Submission method' }).selectOption('forms');
  await expect(quiz.getByLabel('Google Forms responder link')).toBeVisible();
  await expect(quiz.getByLabel('Maximum marks')).toBeVisible();
  await page.getByRole('link', { name: 'Write quiz' }).click();
  await page.getByLabel('Points', { exact: true }).fill('5');
  await expect(page.getByLabel('Points', { exact: true })).toHaveValue('5');
});

test('the new login shows the displaced device and a revoked workspace returns to sign-in', async ({ page }) => {
  await teacherSession(page);
  await page.route('**/api/v1/courses/popular', route => route.fulfill({ json: courses }));
  await page.route('**/api/v1/auth/login', route => route.fulfill({ json: {
    ...teacher, displacedDevice: 'Chrome on Android',
  } }));
  await page.route(url => url.pathname === '/api/v1/teacher/dashboard', route => route.fulfill({ json: {
    courses: 0, students: 0, lecturesToday: 0, recentCourses: [], studentMetrics: null,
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
