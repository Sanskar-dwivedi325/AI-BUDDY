import { expect, test } from '@playwright/test';

const courses = [
  { id: 81, title: 'Python Programming', code: 'CODE-81', category: 'Programming', cover: 'CODE', status: 'PUBLISHED', enrolled: true },
  { id: 82, title: 'Database Systems', code: 'DATA-82', category: 'Databases', cover: 'DATABASE', status: 'PUBLISHED', enrolled: true },
  { id: 83, title: 'Machine Learning', code: 'AI-83', category: 'Data science', cover: 'LEARNING', status: 'PUBLISHED', enrolled: true },
];
const completed = { completed: 3, total: 3, required: 100 };
const incomplete = { completed: 1, total: 3, required: 100 };

test.beforeEach(async ({ page }) => {
  await page.route('**/api/v1/**', route => route.fulfill({ json: [] }));
  await page.route('**/api/v1/student/session', route => route.fulfill({ json: {
    id: 7, name: 'Workspace Learner', role: 'STUDENT', status: 'ACTIVE',
  } }));
  await page.route(url => url.pathname === '/api/v1/student/courses', route => route.fulfill({ json: courses }));
  for (const [index, course] of courses.entries()) {
    await page.route(`**/api/v1/student/courses/${course.id}/progress`, route =>
      route.fulfill({ json: { lessons: 3, completed: [3, 1, 0][index] } }));
    await page.route(`**/api/v1/student/courses/${course.id}/certificates/status`, route => route.fulfill({ json: {
      status: ['ISSUED', 'NOT_ELIGIBLE', 'ELIGIBLE'][index],
      assignments: index === 1 ? incomplete : completed,
      quizzes: completed, videos: completed, liveAttendance: completed,
      certificateId: index === 0 ? '54c580c0-00e4-4493-91c6-16497ac02b0c' : null,
      issuedAt: index === 0 ? '2026-12-16T13:00:00Z' : null,
    } }));
  }
});

test('past staff lectures stay accessible without the stale Scheduled label', async ({ page }) => {
  await page.route('**/api/v1/admin/session', route => route.fulfill({ json: {
    id: 6, name: 'Staff fixture', role: 'ADMIN', status: 'ACTIVE',
  } }));
  await page.route('**/api/v1/admin/attendance/lectures', route => route.fulfill({ json: [
    { id: 7, courseId: 81, courseTitle: 'Computing', title: 'Past lecture', beginsAt: '2020-01-01T00:00:00Z',
      durationMinutes: 60, status: 'SCHEDULED' },
  ] }));
  await page.goto('/admin/attendance');
  await expect(page.getByRole('link', { name: 'Past lecture' })).toHaveAttribute('href', '/admin/courses/81/live/7/attendance');
  await expect(page.getByText('Scheduled', { exact: true })).toHaveCount(0);
});

test('course status, category and search use scoped progress and keep course navigation', async ({ page }, info) => {
  await page.goto('/student/courses');
  await expect(page.getByRole('heading', { name: 'My courses', exact: true })).toBeVisible();
  await expect(page.getByRole('meter', { name: 'Lesson progress for Python Programming' })).toHaveAttribute('value', '3');
  await expect(page.getByRole('link', { name: 'Review course' })).toHaveAttribute('href', '/student/courses/81#lesson-playlist-heading');
  for (const [width, height] of [[1600, 1000], [1440, 900]]) {
    await page.setViewportSize({ width, height });
    await page.screenshot({ fullPage: true, path: info.outputPath(`my-courses-${width}.png`) });
  }
  await page.getByRole('button', { name: 'In progress (1)', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Database Systems' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Machine Learning' })).toHaveCount(0);
  await page.getByRole('button', { name: 'All courses (3)', exact: true }).click();
  await page.getByLabel('Category', { exact: true }).selectOption('Programming');
  await expect(page.getByRole('heading', { name: 'Python Programming' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Database Systems' })).toHaveCount(0);
  await page.getByRole('searchbox', { name: 'Search in my courses' }).fill('not matching');
  await expect(page.getByRole('heading', { name: 'No matches for these filters' })).toBeVisible();
  await page.keyboard.press('Control+k');
  await expect(page.getByRole('searchbox', { name: 'Search courses', exact: true })).toBeFocused();
  await page.setViewportSize({ width: 390, height: 850 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
});

test('certificate gallery uses real eligibility and the original signed download action', async ({ page }, info) => {
  const endpoint = '**/api/v1/student/certificates/54c580c0-00e4-4493-91c6-16497ac02b0c/download';
  await page.route(endpoint, route => route.fulfill({ json: { url: '/signed-certificate.pdf' } }));
  await page.goto('/student/certificates');
  await expect(page.getByText('Requirements met · awaiting issuance')).toBeVisible();
  for (const [width, height] of [[1600, 1000], [1440, 900]]) {
    await page.setViewportSize({ width, height });
    await page.screenshot({ fullPage: true, path: info.outputPath(`my-certificates-${width}.png`) });
  }
  await page.getByRole('button', { name: 'Earned (1)', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Database Systems' })).toHaveCount(0);
  await page.getByRole('button', { name: 'Download certificate' }).click();
  await expect(page.getByRole('link', { name: 'Download certificate PDF' })).toHaveAttribute('href', '/signed-certificate.pdf');
});

test('attendance uses own published marks for the chart, excludes unmarked and keeps lecture links', async ({ page }, info) => {
  const dates = [-3, -2, -1, 3].map(offset => new Date(Date.now() + offset * 86_400_000).toISOString());
  await page.route('**/api/v1/student/attendance/lectures', route => route.fulfill({ json: dates.map((beginsAt, index) => ({
    id: 601 + index, beginsAt, title: `Lesson ${index + 1}`, courseId: courses[index === 1 ? 1 : 0].id,
    courseTitle: courses[index === 1 ? 1 : 0].title, status: index === 3 ? 'SCHEDULED' : 'ENDED', durationMinutes: 30,
  })) }));
  await page.route('**/api/v1/student/courses/81/live/601/attendance', route => route.fulfill({ json: [{ status: 'PRESENT' }] }));
  await page.route('**/api/v1/student/courses/82/live/602/attendance', route => route.fulfill({ json: [{ status: 'ABSENT' }] }));
  await page.goto('/student/attendance');
  await expect(page.getByRole('region', { name: 'Attendance at a glance' })).toContainText('50%');
  await expect(page.getByRole('link', { name: 'Lesson 4' })).toHaveAttribute('href', '/student/courses/81/live/604/attendance');
  await expect(page.getByRole('slider', { name: 'Explore attendance trend' })).toBeVisible();
  for (const [width, height] of [[1600, 1000], [1440, 900]]) {
    await page.setViewportSize({ width, height });
    await page.screenshot({ fullPage: true, path: info.outputPath(`attendance-${width}.png`) });
  }
  await page.getByLabel('Filter attendance by course').selectOption('81');
  await expect(page.getByRole('region', { name: 'Attendance at a glance' })).toContainText('100%');
  const download = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Export report (CSV)' }).click();
  expect((await download).suggestedFilename()).toBe('ai-buddy-attendance.csv');
});
