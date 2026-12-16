import { expect, test } from '@playwright/test';

test('student dashboard refreshes lesson and attendance metrics on return', async ({ page }) => {
  const weeklyActivity = Array.from({ length: 7 }, (_, index) => ({
    date: `2026-12-${21 + index}`, lessonsCompleted: 0,
  }));
  let studentMetrics = { lessonsCompleted: 0, present: 0, absent: 0, weeklyActivity };
  await page.route('**/api/v1/student/session', route => route.fulfill({ json: {
    id: 7, name: 'Example Student', email: 'student@example.invalid', role: 'STUDENT', status: 'ACTIVE',
  } }));
  await page.route('**/api/v1/student/dashboard', route => route.fulfill({ json: {
    courses: 1, studentMetrics, recentCourses: [], recentTeachers: [], activity: [], upcomingLecture: null,
  } }));

  await page.goto('/student');
  const lessons = page.locator('.dashboard-metrics > div').filter({ hasText: 'Lessons completed' });
  const attendance = page.locator('.dashboard-metrics > div').filter({ hasText: 'Attendance' });
  await expect(lessons.locator('dd')).toHaveText('0');
  await expect(attendance.locator('dd')).toHaveText('No marks');
  const chart = page.getByRole('figure', { name: 'Weekly activity' });
  await expect(chart.getByRole('listitem')).toHaveCount(7);
  await expect(chart).toContainText('0 of 7 days active');

  studentMetrics = { lessonsCompleted: 3, present: 1, absent: 3,
    weeklyActivity: weeklyActivity.map((day, index) => ({ ...day, lessonsCompleted: index === 2 ? 3 : 0 })) };
  await page.evaluate(() => window.dispatchEvent(new Event('focus')));
  await expect(lessons.locator('dd')).toHaveText('3');
  await expect(attendance.locator('dd')).toHaveText('25%');
  await expect(chart).toContainText('1 of 7 days active');
  await expect(chart.getByRole('listitem').nth(2)).toContainText('3 lessons completed');
});

test('student course cards rotate together without reloading progress and lectures disappear at start time', async ({ page }) => {
  const now = '2026-12-12T13:00:00Z';
  await page.clock.install({ time: new Date(now) });
  await page.clock.pauseAt(new Date('2026-12-12T13:00:01Z'));
  const courses = ['Databases', 'Networks'].map((title, i) => ({ id: i + 40, code: `C${i}`, title,
    category: 'Computing', cover: 'DATABASE', enrolled: true }));
  await page.route('**/api/v1/student/session', route => route.fulfill({ json: {
    id: 7, name: 'Example Student', email: 'student@example.invalid', role: 'STUDENT', status: 'ACTIVE',
  } }));
  await page.route(url => url.pathname === '/api/v1/student/courses', route => route.fulfill({ json: courses }));
  await page.route('**/api/v1/student/dashboard', route => route.fulfill({ json: {
    courses: 2, recentCourses: courses.slice(0, 1), recentTeachers: [], activity: [],
    studentMetrics: { lessonsCompleted: 0, present: 0, absent: 0,
      weeklyActivity: Array.from({ length: 7 }, (_, i) => ({ date: `2026-12-${String(i + 6).padStart(2, '0')}`, lessonsCompleted: 0 })) },
    upcomingLectures: ['12:00:00', '13:00:10', '14:00:00'].map((time, i) => ({ id: i + 20,
      title: ['Expired lecture', 'First upcoming lecture', 'Second upcoming lecture'][i], courseId: 40,
      courseTitle: 'Databases', beginsAt: `2026-12-12T${time}Z`, durationMinutes: 30 })),
  } }));
  const progressRequests = new Set<string>();
  let progressRequestCount = 0;
  await page.route(url => /^\/api\/v1\/student\/courses\/\d+\/progress$/.test(url.pathname), async route => {
    progressRequestCount++;
    progressRequests.add(route.request().url());
    await route.fulfill({ json: { lessons: 2, completed: 1, quizzes: 0, quizzesSubmitted: 0, present: 0, absent: 0 } });
  });
  await page.goto('/student');
  const weekly = page.getByRole('figure', { name: 'Weekly activity' });
  const progress = page.getByRole('region', { name: 'course progress' });
  const banner = page.getByRole('region', { name: 'Continue learning carousel' });
  await expect(weekly).toBeVisible();
  await expect(progress).toBeVisible();
  await expect(progress.getByText('Databases', { exact: true })).toBeVisible();
  const progressBox = (await progress.boundingBox())!;
  const weeklyBox = (await weekly.boundingBox())!;
  expect(weeklyBox.y > progressBox.y || weeklyBox.x > progressBox.x).toBe(true);
  expect((await weekly.boundingBox())!.y).toBeLessThan((await banner.boundingBox())!.y);
  await expect(progress.getByRole('button', { name: 'Pause course progress rotation' })).toBeVisible();
  await expect.poll(() => progressRequests.size).toBe(2);
  await expect(progress.getByRole('meter', { name: 'Lesson progress' })).toBeVisible();
  await page.clock.runFor(1_999);
  await expect(progress.getByText('Databases', { exact: true })).toBeVisible();
  await expect(banner.getByRole('heading')).toHaveText('Databases');
  await page.clock.runFor(1);
  await expect(progress.getByText('Networks', { exact: true })).toBeVisible();
  await expect(banner.getByRole('heading')).toHaveText('Networks');
  await expect(progress.getByRole('meter', { name: 'Lesson progress' })).toBeVisible();
  expect(progressRequestCount).toBe(2);
  await progress.getByRole('button', { name: 'Pause course progress rotation' }).click();
  await progress.getByRole('button', { name: 'Previous course progress' }).click();
  await expect(progress.getByText('Databases', { exact: true })).toBeVisible();
  await expect(banner.getByRole('heading')).toHaveText('Databases');
  await page.getByRole('heading', { name: 'Welcome back, Example' }).click();
  await page.clock.runFor(2_000);
  await expect(progress.getByText('Databases', { exact: true })).toBeVisible();
  const live = page.getByRole('region', { name: 'upcoming lecture' });
  await expect(live.getByRole('link', { name: 'First upcoming lecture' })).toBeVisible();
  await expect(page.getByText('Expired lecture')).toHaveCount(0);
  await live.getByRole('button', { name: 'Next upcoming lecture' }).click();
  await expect(live.getByRole('link', { name: 'Second upcoming lecture' })).toBeVisible();
  await live.getByRole('button', { name: 'Previous upcoming lecture' }).click();
  await page.clock.runFor(10_100);
  await expect(live.getByRole('link', { name: 'Second upcoming lecture' })).toBeVisible();
  await expect(live.getByRole('button', { name: 'Next upcoming lecture' })).toHaveCount(0);
});
