import { expect, test } from '@playwright/test';
import type { Page } from '@playwright/test';

async function workspace(page: Page, scope: string) {
  await page.route('**/api/v1/**', route => route.fulfill({ json: [] }));
  await page.route('**/api/v1/notifications/events', route => route.fulfill({ status: 204 }));
  await page.route(`**/api/v1/${scope}/session`, route => route.fulfill({
    json: { id: scope === 'student' ? 9 : 7, role: scope.toUpperCase(), name: scope, status: 'ACTIVE' },
  }));
  await page.route('**/api/v1/auth/csrf', route => route.fulfill({ json: { token: 'fixture', headerName: 'X-Test' } }));
}

test('two open conversations receive new messages and retain drafts without navigating', async ({ browser, baseURL }) => {
  const teacher = await browser.newPage({ baseURL });
  const student = await browser.newPage({ baseURL });
  const messages: { id: number; senderId: number; sender: string; body: string; createdAt: string }[] = [];
  try {
    for (const [page, scope, senderId, peer] of [[teacher, 'teacher', 7, 9], [student, 'student', 9, 7]] as const) {
      await workspace(page, scope);
      const path = `/${scope}/courses/8/messages`;
      await page.route(`**/api/v1${path}/${peer}?before=0`, route => route.fulfill({ json: messages }));
      await page.route(`**/api/v1${path}/${peer}`, route => {
        const { body } = route.request().postDataJSON() as { body: string };
        messages.unshift({ id: messages.length + 1, senderId, sender: scope, body, createdAt: new Date().toISOString() });
        return route.fulfill({ status: 201, json: messages[0] });
      });
      await page.goto(`${path}?with=${peer}`);
    }
    const navigations: string[] = [];
    for (const page of [teacher, student]) page.on('framenavigated', () => navigations.push(page.url()));
    const studentDraft = student.getByRole('textbox', { name: 'Message', exact: true });
    await studentDraft.fill('Reply in progress');
    await teacher.getByRole('textbox', { name: 'Message', exact: true }).fill('New teacher message');
    await teacher.getByRole('button', { name: 'Send message' }).click();
    await expect(teacher.getByRole('log')).toContainText('New teacher message');
    await expect(student.getByRole('log')).toContainText('New teacher message', { timeout: 8_000 });
    await expect(studentDraft).toHaveValue('Reply in progress');
    await student.getByRole('button', { name: 'Send message' }).click();
    await expect(teacher.getByRole('log')).toContainText('Reply in progress', { timeout: 8_000 });
    expect(navigations).toEqual([]);
  } finally {
    await teacher.close();
    await student.close();
  }
});

test('a person profile shows the shared course count and per-course messages', async ({ page }) => {
  await workspace(page, 'student');
  const person = { id: 7, name: 'Teacher profile', hasPhoto: false, photoCourseId: 8, courseCount: 2 };
  await page.route('**/api/v1/student/people?*', route => route.fulfill({ json: [person] }));
  await page.route('**/api/v1/student/people/7?*', route => route.fulfill({ json: {
    person, courses: [{ courseId: 8, courseTitle: 'Python' }, { courseId: 9, courseTitle: 'SQL' }],
  } }));
  await page.goto('/student/teachers');
  const card = page.getByRole('link', { name: 'Teacher profile 2 courses' });
  await expect(card).toHaveCount(1);
  await card.click();
  await expect(page.getByRole('heading', { name: 'Teacher profile' })).toBeVisible();
  await expect(page.getByText('2 courses shared with you')).toBeVisible();
  await expect(page.getByRole('link', { name: 'Message', exact: true }).last())
    .toHaveAttribute('href', '/student/courses/9/messages?with=7');
});

test('admin reports opens from the navigation and shows current enrollment bars', async ({ page }) => {
  await workspace(page, 'admin');
  await page.route('**/api/v1/admin/administrators?*', route =>
    route.fulfill({ json: { ownerId: 7, canRemove: true, administrators: [] } }));
  await page.route('**/api/v1/admin/reports/enrollments?*', route => route.fulfill({ json: [
    { courseId: 8, courseTitle: 'Python', status: 'PUBLISHED', students: 17 },
    { courseId: 9, courseTitle: 'SQL', status: 'PUBLISHED', students: 4 },
  ] }));
  await page.route('**/api/v1/admin/analytics', route => route.fulfill({ json: {
    metrics: { students: 21, present: 12, absent: 4, unmarked: 0, completedLessons: 6, lessons: 21,
      submittedQuizzes: 4, quizzes: 21, submittedAssignments: 3, releasedAssignments: 1, assignments: 21 },
    teaching: { assigned: 2, unassigned: 1 },
  } }));
  await page.goto('/admin/administrators');
  await page.getByRole('link', { name: 'Reports', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Platform reports' })).toBeVisible();
  await expect(page.getByRole('figure', { name: 'Live lecture attendance' })).toContainText('75%');
  await expect(page.getByText('17 students', { exact: true })).toBeVisible();
  const download = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Export enrollment page (CSV)' }).click();
  expect((await download).suggestedFilename()).toBe('ai-buddy-enrollments.csv');
});

test('quiz draft controls have horizontal and vertical separation', async ({ page }) => {
  await workspace(page, 'teacher');
  const path = '/teacher/courses/8/quizzes/1';
  await page.route(`**/api/v1${path}`, route => route.fulfill({ json: {
    quiz: { id: 1, title: 'Draft quiz', durationMinutes: 20, maxAttempts: 1, published: false, version: 0 },
    questions: [{ prompt: 'Pick A', options: ['A', 'B'], correct: 0, points: 1 }],
  } }));
  await page.goto(path);
  const add = await page.getByRole('button', { name: 'Add question' }).boundingBox();
  const save = await page.getByRole('button', { name: 'Save draft' }).boundingBox();
  const publish = await page.getByRole('button', { name: 'Publish saved draft' }).boundingBox();
  expect(save!.x - add!.x - add!.width).toBeGreaterThan(5);
  expect(publish!.y - save!.y - save!.height).toBeGreaterThan(5);
});
