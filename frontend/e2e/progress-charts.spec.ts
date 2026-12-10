import { expect, test } from '@playwright/test';

test('course charts display counts from the signed-in student’s progress response', async ({ page }, info) => {
  const course = '/student/courses/4';
  await page.route('**/api/v1/student/session', route => route.fulfill({ json: {
    id: 7, name: 'Example Student', role: 'STUDENT', status: 'ACTIVE', email: 'student@example.invalid',
  } }));
  await page.route(`**/api/v1${course}/progress`, route => route.fulfill({ json: {
    lessons: 5, completed: 3, quizzes: 2, quizzesSubmitted: 0, present: 2, absent: 1,
  } }));
  for (const resource of ['quizzes', 'assignments']) {
    await page.route(`**/api/v1${course}/${resource}`, route => route.fulfill({ json: [] }));
  }
  for (const [width, height] of [[1600, 1000], [1440, 900], [390, 844]]) {
    await page.setViewportSize({ width, height });
    await page.goto(`${course}/assessments`);
    const charts = page.locator('.progress-section');
    await expect(charts.getByRole('meter', { name: 'Lesson progress' })).toHaveAttribute('value', '3');
    await expect(charts.getByRole('meter', { name: 'Quiz progress' })).toHaveAttribute('value', '0');
    await expect(charts.getByText('2 / 3 marked present')).toBeVisible();
    await expect(charts.locator('img')).toHaveJSProperty('complete', true);
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
    await page.screenshot({ path: info.outputPath(`course-progress-${width}x${height}.png`) });
  }
});
