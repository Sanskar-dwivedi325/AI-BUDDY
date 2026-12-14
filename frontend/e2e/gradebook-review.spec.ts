import { expect, test } from '@playwright/test';
import type { Page } from '@playwright/test';

const course = { id: 8, code: 'NET', title: 'Networks', description: 'Course fixture', status: 'PUBLISHED',
  enrollmentOpen: true, enrolledCount: 1, cover: 'CODE', category: 'Technology' };

async function signInFixture(page: Page, scope: 'teacher' | 'admin') {
  await page.route('**/api/v1/**', route => route.fulfill({ json: [] }));
  await page.route(`**/api/v1/${scope}/session`, route => route.fulfill({ json: {
    id: 1, name: 'Staff fixture', email: 'staff@example.invalid', role: scope.toUpperCase(), status: 'ACTIVE',
  } }));
}

test('course actions are spaced and lesson numbers are not colored badges', async ({ page }, info) => {
  await signInFixture(page, 'admin');
  await page.route('**/api/v1/admin/courses/8', route => route.fulfill({ json: course }));
  await page.route('**/api/v1/admin/courses/8/lessons?*', route => route.fulfill({ json:
    [1, 2, 3].map(id => ({ id, title: `Lesson ${id}`, status: 'PUBLISHED' })),
  }));
  await page.goto('/admin/courses/8');
  const archive = page.getByRole('button', { name: 'Archive course' });
  const remove = page.getByRole('button', { name: 'Delete course permanently' });
  await expect(archive).toBeVisible();
  await expect(remove).toBeVisible();
  const a = (await archive.boundingBox())!;
  const b = (await remove.boundingBox())!;
  expect(Math.max(b.x - a.x - a.width, b.y - a.y - a.height)).toBeGreaterThan(6);
  const numbers = page.locator('.lesson-card-list .lesson-choice-number');
  await expect(numbers).toHaveText(['1', '2', '3']);
  await expect(numbers.first()).toHaveCSS('background-color', 'rgba(0, 0, 0, 0)');
  for (const viewport of [{ width: 1600, height: 1000 }, { width: 1440, height: 900 }]) {
    await page.setViewportSize(viewport);
    await page.screenshot({ path: info.outputPath(`course-actions-${viewport.width}.png`), fullPage: true });
  }
});

test('attendance separates recent lectures from courses and gradebook shows the four percentages', async ({ page }) => {
  await signInFixture(page, 'teacher');
  await page.route('**/api/v1/teacher/courses', route => route.fulfill({ json: [course] }));
  await page.route('**/api/v1/teacher/attendance/lectures', route => route.fulfill({ json: [{
    id: 10, title: 'Live lecture', courseId: 8, courseTitle: course.title,
    beginsAt: '2026-12-12T10:00:00Z', durationMinutes: 45, status: 'ENDED',
  }] }));
  await page.goto('/teacher/attendance');
  await expect(page.getByRole('heading', { name: 'Recent lectures' })).toBeVisible();
  await expect(page.getByRole('region', { name: 'Courses' }).getByRole('link', { name: course.title })).toBeVisible();
  await page.route('**/api/v1/teacher/courses/8/gradebook?*', route => route.fulfill({ json: [{
    studentId: 7, studentName: 'Graded student', assignmentAveragePercent: 75, quizAveragePercent: 62.5,
    liveAttendancePercent: 100, videoCompletionPercent: 0,
  }, {
    studentId: 9, studentName: 'Not graded', assignmentAveragePercent: null, quizAveragePercent: null,
    liveAttendancePercent: null, videoCompletionPercent: null,
  }] }));
  await page.goto('/teacher/courses/8/gradebook');
  await expect(page.getByRole('row', { name: /Graded student/ }).getByRole('cell')).toHaveText(['75%', '62.5%', '100%', '0%']);
  await expect(page.getByRole('row', { name: /Not graded/ }).getByRole('cell')).toHaveText(['—', '—', '—', '—']);
});
