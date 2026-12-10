import { expect, test } from '@playwright/test';

test('student dashboard refreshes lesson and attendance metrics on return', async ({ page }) => {
  let studentMetrics = { lessonsCompleted: 0, present: 0, absent: 0 };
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

  studentMetrics = { lessonsCompleted: 3, present: 1, absent: 3 };
  await page.evaluate(() => window.dispatchEvent(new Event('focus')));
  await expect(lessons.locator('dd')).toHaveText('3');
  await expect(attendance.locator('dd')).toHaveText('25%');
});
