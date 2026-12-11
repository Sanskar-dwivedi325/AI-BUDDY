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
