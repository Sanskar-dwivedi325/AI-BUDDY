import { fileURLToPath } from 'node:url';
import { expect, test } from '@playwright/test';

test('student switches lessons in one video player without a download control', async ({ page }, info) => {
  const course = '/student/courses/4';
  await page.route('**/api/v1/student/session', route => route.fulfill({ json: {
    id: 7, name: 'Example Student', role: 'STUDENT', status: 'ACTIVE', email: 'student@example.invalid',
  } }));
  await page.route(`**/api/v1${course}`, route => route.fulfill({ json: {
    id: 4, code: 'CS-4', title: 'Database', description: 'Database foundations', category: 'Technical',
    cover: 'DATABASE', status: 'PUBLISHED', enrollmentOpen: true, enrolled: true,
  } }));
  await page.route(`**/api/v1${course}/lessons?*`, route => route.fulfill({ json: [1, 2].map(id => ({
    id, courseId: 4, title: `Lesson ${id}`, description: '', kind: 'LESSON', status: 'PUBLISHED',
    seconds: 0, completed: false,
  })) }));
  await page.route('**/api/v1/auth/csrf', route => route.fulfill({ json: {
    token: 'browser-test-token', headerName: 'X-CSRF-TOKEN',
  } }));
  await page.route(`**/api/v1${course}/lessons/*/progress`, route => route.fulfill({ json: {
    seconds: 0, completed: route.request().postDataJSON().completed,
  } }));
  await page.route(`**/api/v1${course}/lessons/*/playback`, route => {
    const id = new URL(route.request().url()).pathname.split('/').at(-2);
    return route.fulfill({ json: { url: `/fixture-video/${id}.webm`, posterUrl: null } });
  });
  await page.route('**/fixture-video/*.webm', route => route.fulfill({
    path: fileURLToPath(new URL('./fixtures/course-viewer.webm', import.meta.url)), contentType: 'video/webm',
  }));

  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto(`${course}#lesson-playlist-heading`);
  await expect(page.getByRole('heading', { name: 'Course lessons' })).toBeFocused();
  const player = page.locator('video');
  await expect(player).toHaveCount(1);
  await expect(player).toHaveAttribute('controlslist', 'nodownload');
  await player.evaluate((element) => {
    element.dataset.originalPlayer = 'true';
    element.addEventListener('playing', () => { element.dataset.played = element.getAttribute('src') ?? ''; });
  });
  for (const id of [1, 2]) {
    await page.getByRole('button', { name: new RegExp(`^Lesson ${id}`) }).click();
    await expect(player).toHaveAttribute('data-original-player', 'true');
    await expect(player).toHaveAttribute('data-played', `/fixture-video/${id}.webm`);
    await expect(page.getByRole('button', { name: new RegExp(`^Lesson ${id}`) })).toHaveAttribute('aria-current', 'true');
  }
  await page.screenshot({ path: info.outputPath('course-player-1440x900.png') });
  await page.setViewportSize({ width: 1600, height: 1000 });
  await page.screenshot({ path: info.outputPath('course-player-1600x1000.png') });
  await page.setViewportSize({ width: 390, height: 844 });
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
  expect(await player.evaluate((element) =>
    element.dispatchEvent(new MouseEvent('contextmenu', { bubbles: true, cancelable: true })))).toBe(false);
});

test('teacher publishes first and the video auto-plays in the publish panel', async ({ page }) => {
  const endpoint = '/teacher/courses/4/lessons/1';
  const lesson = {
    id: 1, courseId: 4, title: 'Lesson 1', description: 'Database foundations',
    kind: 'LESSON', status: 'READY', version: 1, seconds: 0, completed: false,
  };
  let playbackRequests = 0;
  await page.addInitScript(() => {
    document.addEventListener('playing', (event) => {
      if (event.target instanceof HTMLVideoElement) event.target.dataset.played = 'true';
    }, true);
  });
  await page.route('**/api/v1/teacher/session', route => route.fulfill({ json: {
    id: 5, name: 'Example Teacher', role: 'TEACHER', status: 'ACTIVE', email: 'teacher@example.invalid',
  } }));
  await page.route('**/api/v1/auth/csrf', route => route.fulfill({ json: {
    token: 'browser-test-token', headerName: 'X-CSRF-TOKEN',
  } }));
  await page.route(`**/api/v1${endpoint}`, route => route.fulfill({ json: lesson }));
  await page.route(`**/api/v1${endpoint}/publish`, route => {
    expect(route.request().method()).toBe('POST');
    lesson.status = 'PUBLISHED';
    return route.fulfill({ json: { ...lesson, version: 2 } });
  });
  await page.route(`**/api/v1${endpoint}/playback`, route => {
    playbackRequests++;
    expect(lesson.status).toBe('PUBLISHED');
    return route.fulfill({ json: { url: '/fixture-video/teacher.webm', posterUrl: null } });
  });
  await page.route('**/fixture-video/teacher.webm', route => route.fulfill({
    path: fileURLToPath(new URL('./fixtures/course-viewer.webm', import.meta.url)), contentType: 'video/webm',
  }));

  await page.goto(endpoint);
  const panel = page.locator('section').filter({ has: page.getByRole('heading', { name: 'Lesson video' }) });
  const publish = panel.getByRole('button', { name: 'Publish lesson' });
  await expect(publish).toBeVisible();
  await expect(panel.locator('video')).toHaveCount(0);
  expect(playbackRequests).toBe(0);

  await publish.click();
  await expect(publish).toHaveCount(0);
  await expect(panel.locator('video')).toHaveAttribute('data-played', 'true');
  await expect(panel.locator('video')).toHaveAttribute('controlslist', 'nodownload');
  await expect(page.getByRole('button', { name: 'Save changes' })).toBeVisible();
  await expect(page.getByText('Delete lesson', { exact: true })).toBeVisible();
  await expect(page).toHaveURL(new RegExp(`${endpoint}$`));

  await page.reload();
  await expect(panel.locator('video')).toHaveAttribute('data-played', 'true');
  await expect(publish).toHaveCount(0);
});
