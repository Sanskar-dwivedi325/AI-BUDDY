import { useEffect, useRef, useState } from 'react';
import { get } from '../identity/api';
import { Cover, CourseCards, courseHref, Load } from './course-ui';
import type { Course } from './course-ui';

export function useWorkspaceCourses(scope: 'student' | 'teacher', initial: Course[]) {
  const [loaded, setLoaded] = useState<Course[]>();
  useEffect(() => {
    let active = true;
    async function load() {
      let before = 0;
      const courses: Course[] = [];
      do {
        const page = await get<Course[]>(`/${scope}/courses?before=${before}`);
        if (!active) return;
        courses.push(...page);
        before = page.length === 24 ? page.at(-1)!.id : 0;
      } while (before);
      if (active) setLoaded(courses);
    }
    void load().catch(() => { /* Keep the dashboard's course preview if the full list is unavailable. */ });
    return () => { active = false; };
  }, [scope]);
  return loaded ?? initial;
}

export function StudentCourseCarousel({ courses }: { courses: Course[] }) {
  const track = useRef<HTMLDivElement>(null);
  function move(direction: number) {
    const card = track.current?.querySelector('.course-card');
    if (track.current && card?.parentElement) {
      const gap = parseFloat(getComputedStyle(card.parentElement).columnGap) || 0;
      track.current.scrollBy({ left: direction * (card.getBoundingClientRect().width + gap),
        behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth' });
    }
  }
  if (!courses.length) return <p className="workspace-panel">No enrolled courses yet.</p>;
  return <div className="student-course-carousel" role="region" aria-label="My courses carousel">
    <div className="student-course-track" ref={track}>
      <CourseCards courses={courses} role="STUDENT" />
    </div>
    {courses.length > 1 && <div className="student-course-controls workspace-actions">
      <button type="button" aria-label="Previous enrolled course" onClick={() => move(-1)}>‹</button>
      <button type="button" aria-label="Next enrolled course" onClick={() => move(1)}>›</button>
    </div>}
  </div>;
}

export function PopularCourses() {
  return <div className="popular-courses">
    <Load<Course[]> endpoint="/courses/popular">{courses => courses.length
      ? <CourseCarousel courses={courses} /> : <p className="workspace-panel">No published courses to browse yet.</p>}
    </Load>
    <a className="button-outline" href="/courses">Browse courses</a>
  </div>;
}

export function CourseCarousel({ courses, role }: { courses: Course[]; role?: 'STUDENT' | 'TEACHER' }) {
  const [index, setIndex] = useState(0);
  const [paused, setPaused] = useState(() => matchMedia('(prefers-reduced-motion: reduce)').matches);
  const [hover, setHover] = useState(false);
  const [focused, setFocused] = useState(false);
  const start = useRef<{ x: number; y: number } | null>(null);
  const count = courses.length;
  const course = count ? courses[index % count] : undefined;
  const label = role === 'TEACHER' ? 'Assigned course' : role === 'STUDENT' ? 'Continue learning' : 'Popular course';

  useEffect(() => {
    if (count < 2 || paused || hover || focused) return;
    const timer = window.setInterval(() => {
      if (!document.hidden) setIndex(current => (current + 1) % count);
    }, 1000);
    return () => window.clearInterval(timer);
  }, [count, focused, hover, paused]);

  if (!course) return <section className="dashboard-hero">
    <div><h2>{role === 'TEACHER' ? 'No courses assigned yet' : 'Find your next course'}</h2>
      <p>{role === 'TEACHER' ? 'Your administrator will assign your teaching courses.' : 'Browse the catalog and enroll for free.'}</p>
      <a className="workspace-button" href={role === 'TEACHER' ? '/teacher/courses' : '/student/explore'}>
        {role === 'TEACHER' ? 'View assigned courses' : 'Browse courses'}
      </a></div>
    <Cover course={{ cover: 'LEARNING' }} />
  </section>;

  function move(step: number) { setIndex(current => (current + count + step) % count); }
  return <section className="course-carousel" aria-label={`${label} carousel`}
    onMouseEnter={() => setHover(true)} onMouseLeave={() => setHover(false)}
    onFocusCapture={() => setFocused(true)}
    onBlurCapture={event => { if (!event.currentTarget.contains(event.relatedTarget)) setFocused(false); }}>
    <div className="dashboard-hero" onTouchStart={event => {
      const touch = event.touches[0];
      start.current = touch ? { x: touch.clientX, y: touch.clientY } : null;
    }} onTouchEnd={event => {
      const touch = event.changedTouches[0];
      const origin = start.current;
      start.current = null;
      if (!origin || !touch || count < 2) return;
      const x = touch.clientX - origin.x;
      if (Math.abs(x) > 45 && Math.abs(x) > Math.abs(touch.clientY - origin.y)) move(x < 0 ? 1 : -1);
    }}>
      <div><p className="course-code">{course.code} · {label}</p>
        <h2>{course.title}</h2><p>{course.category}</p>
        <a className="workspace-button stretched-course-link" href={courseHref(course, role)}>Open course</a>
      </div>
      <Cover course={course} />
    </div>
    {count > 1 && <div className="carousel-controls">
      <button type="button" aria-label="Previous course" onClick={() => move(-1)}>‹</button>
      <span>{index % count + 1} / {count}</span>
      <button type="button" aria-label="Next course" onClick={() => move(1)}>›</button>
      <button type="button" aria-label={paused ? 'Resume course rotation' : 'Pause course rotation'}
        onClick={() => setPaused(value => !value)}>{paused ? '▶' : 'Ⅱ'}</button>
    </div>}
  </section>;
}
