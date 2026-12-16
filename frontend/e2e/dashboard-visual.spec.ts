import { expect, test } from '@playwright/test';

const mockCourses = [
  { id: 701, code: 'CS204', title: 'Machine Learning Foundations', category: 'Data science', cover: 'LEARNING' },
  { id: 702, code: 'CS101', title: 'Python Programming', category: 'Programming', cover: 'CODE' },
  { id: 703, code: 'CS208', title: 'Database Systems', category: 'Databases', cover: 'DATABASE' },
];

const roles = [
  { role: 'student', name: 'Aarav Sharma', title: 'Welcome back, Aarav', page: 12 },
  { role: 'teacher', name: 'Meera Shah', title: 'Your teaching day', page: 48 },
  { role: 'admin', name: 'Administrator', title: 'Platform overview', page: 90 },
];

test('signed-in account security uses workspace navigation without a sign-in link', async ({ page }) => {
  await page.route('**/api/v1/auth/me', (route) => route.fulfill({ json: {
    id: 7, name: 'Aarav Sharma', email: 'fixture@example.invalid', role: 'STUDENT', status: 'ACTIVE',
  } }));
  await page.goto('/account/security');
  await expect(page.getByRole('heading', { name: 'Account security' })).toBeVisible();
  await page.getByLabel('Account menu').click();
  await expect(page.getByRole('link', { name: 'Account security' })).toHaveAttribute('aria-current', 'page');
  await expect(page.getByRole('link', { name: 'Sign in', exact: true })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Update password' })).toBeVisible();
});

for (const fixture of roles) {
  test(`captures the ${fixture.role} dashboard at both approved viewports`, async ({ page }, info) => {
    // Only visual baselines use fixed data. Course authorization is exercised with real MySQL in integration tests.
    await page.route(`**/api/v1/${fixture.role}/session`, (route) => route.fulfill({ json: {
      id: 7, name: fixture.name, email: 'fixture@example.invalid', role: fixture.role.toUpperCase(), status: 'ACTIVE',
    } }));
    let lectureCount = 0;
    await page.route(url => url.pathname === `/api/v1/${fixture.role}/dashboard`, (route) => route.fulfill({ json: {
      courses: 3, students: 88, teachers: 12,
      lecturesToday: fixture.role === 'teacher' ? lectureCount : null,
      studentMetrics: fixture.role === 'student' ? { lessonsCompleted: 4, present: 5, absent: 1,
        weeklyActivity: [0, 1, 2, 0, 1, 0, 0].map((lessonsCompleted, index) => ({
          date: `2026-12-${21 + index}`, lessonsCompleted,
        })) } : null,
      recentCourses: mockCourses.map((course) => ({ ...course, status: 'PUBLISHED', enrollmentOpen: true,
        enrolled: fixture.role === 'student', enrolledCount: fixture.role === 'student' ? null : 24 })),
      recentTeachers: [
        { id: 201, name: 'Meera Shah', status: 'ACTIVE', courseCount: 3 },
        { id: 202, name: 'Arjun Rao', status: 'ACTIVE', courseCount: 2 },
        { id: 203, name: 'Neha Kapoor', status: 'PENDING', courseCount: 1 },
      ],
      activity: [{ action: 'TEACHER_ASSIGNED', courseTitle: 'Machine Learning Foundations', occurredAt: '2026-12-09T08:00:00Z' }],
    } }));
    const contact = fixture.role === 'student' ? { id: 201, name: 'Meera Shah' } : { id: 301, name: 'Course Student' };
    await page.route(`**/api/v1/${fixture.role}/dashboard/contacts`, route => route.fulfill({ json: [
      { ...contact, photoCourseId: 701, courseCount: 2, hasPhoto: false },
    ] }));
    if (fixture.role !== 'student') {
      await page.route(`**/api/v1/${fixture.role}/analytics`, route => route.fulfill({ json: {
        metrics: { students: 4, present: 6, absent: 2, unmarked: 2, completedLessons: 8, lessons: 16,
          submittedQuizzes: 3, quizzes: 4, submittedAssignments: 3, releasedAssignments: 2,
          assignments: 4, averageQuizPercent: 78, averageAssignmentPercent: 85 },
        teaching: fixture.role === 'admin' ? { assigned: 5, unassigned: 2 } : null,
      } }));
    }
    if (fixture.role === 'admin') {
      const now = Date.now();
      await page.route('**/api/v1/admin/dashboard/summary', route => route.fulfill({ json: {
        enrollments: 72, teachers: { active: 12, disabled: 2, pending: 1 }, courses: { published: 3, draft: 1, archived: 1 },
        recentEnrollments: [2, 3, 6, 8, 12, 15, 20, 26].map((days, index) => ({
          date: new Date(now - days * 86_400_000).toISOString().slice(0, 10), count: (index % 4) + 2,
        })),
        topCourses: mockCourses.map((course, index) => ({
          courseId: course.id, courseTitle: course.title, students: 24 - index * 5, status: 'PUBLISHED',
        })),
      } }));
    }
    if (fixture.role === 'student') {
      await page.route(`**/api/v1/student/courses/${mockCourses[0].id}/progress`, route => route.fulfill({ json: {
        lessons: 7, completed: 4, quizzes: 4, quizzesSubmitted: 2, present: 5, absent: 1,
      } }));
    }
    for (const [width, height] of [[1600, 1000], [1440, 900]]) {
      await page.setViewportSize({ width, height });
      await page.goto(`/${fixture.role}`);
      await expect(page.getByRole('heading', { name: fixture.title })).toBeVisible();
      await expect(page.getByRole('link', { name: 'AI Buddy', exact: true })).toBeVisible();
      const sidebar = page.locator('.workspace-sidebar');
      const nav = sidebar.getByRole('navigation', { name: `${fixture.role} workspace` });
      await expect(nav).toBeVisible();
      expect((await sidebar.boundingBox())!.x).toBeLessThan((await page.locator('.workspace-topbar').boundingBox())!.x);
      await page.getByLabel('Account menu').click();
      await expect(page.getByRole('link', { name: 'My profile' })).toBeVisible();
      await expect(page.getByRole('link', { name: 'Account security' })).toBeVisible();
      await page.getByLabel('Account menu').click();
      const contactLink = page.getByRole('link', { name: new RegExp(contact.name + ' 2 courses') });
      await expect(contactLink).toHaveAttribute('href', fixture.role === 'admin'
        ? '/admin/students/301' : `/${fixture.role}/people/${contact.id}`);
      if (fixture.role !== 'student') {
        await expect(page.getByRole('figure', { name: 'Quiz submissions' })).toContainText('Average best score: 78%');
        await expect(page.getByRole('figure', { name: 'Assignments' })).toContainText('Average released score: 85%');
        if (fixture.role === 'admin') await expect(page.getByRole('figure', { name: 'Teacher coverage' })).toBeVisible();
        if (fixture.role === 'teacher') {
          const analysis = await page.getByRole('region', { name: 'Learning analysis' }).boundingBox();
          const courses = await page.getByRole('heading', { name: 'Assigned courses' }).boundingBox();
          expect(analysis!.y).toBeLessThan(courses!.y);
          const count = page.locator('.dashboard-metrics > div').filter({
            has: page.getByRole('link', { name: 'Lectures today', exact: true }),
          }).locator('dd');
          await expect(count).toHaveText(String(lectureCount));
          lectureCount += 1;
          await page.evaluate(() => window.dispatchEvent(new Event('focus')));
          await expect(count).toHaveText(String(lectureCount));
        }
        await page.getByRole('region', { name: 'Learning analysis' })
          .screenshot({ path: info.outputPath(`analysis-${width}x${height}.png`) });
      }
      await page.screenshot({ path: info.outputPath(`page-${fixture.page}-${width}x${height}.png`) });
      await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight));
      expect((await sidebar.boundingBox())!.y).toBe(0);
      expect(await sidebar.evaluate(element => element.scrollHeight <= element.clientHeight)).toBe(true);
      await page.evaluate(() => window.scrollTo(0, 0));
    }
    await page.setViewportSize({ width: 390, height: 844 });
    await expect(page.getByRole('heading', { name: fixture.title })).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
    if (fixture.role === 'student') {
      const carousel = page.getByRole('region', { name: 'My courses carousel' });
      await carousel.getByRole('button', { name: 'Next enrolled course' }).click();
      await expect.poll(() => carousel.locator('.student-course-track').evaluate(track => track.scrollLeft)).toBeGreaterThan(0);
    }
    const attendanceCard = fixture.role === 'student' ? page.locator('.dashboard-metrics > div').filter({
      has: page.getByRole('link', { name: 'Attendance', exact: true }),
    }) : page.getByRole('figure', { name: 'Live lecture attendance', exact: true });
    await attendanceCard.click({ position: { x: 12, y: 12 } });
    await expect(page).toHaveURL(new RegExp(`/${fixture.role}/attendance$`));
  });
}
