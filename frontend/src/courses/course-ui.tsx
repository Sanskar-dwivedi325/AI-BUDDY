import { useEffect, useState } from 'react';
import type { ReactNode } from 'react';
import { ApiError, get } from '../identity/api';
import type { Role } from '../identity/api';
import learningArt from '../assets/course-ml-reference.png';
import codeArt from '../assets/course-python-reference.png';
import databaseArt from '../assets/course-db-reference.png';
import pythonArt from '../assets/python-cover.png';
import webArt from '../assets/web-cover.png';
import analysisArt from '../assets/analytics-cover.png';

export const certificateCriteria = {
  assignments: 'Assignment completion', quizzes: 'Quiz completion',
  videos: 'Recorded video completion', liveAttendance: 'Live lecture attendance',
} as const;
export type Criteria = Record<keyof typeof certificateCriteria, number | null>;

export type Course = {
  id: number;
  code: string;
  title: string;
  description: string;
  category: string;
  cover: 'LEARNING' | 'CODE' | 'DATABASE';
  status: 'DRAFT' | 'PUBLISHED' | 'ARCHIVED';
  enrollmentOpen: boolean;
  version: number;
  enrolledCount: number | null;
  enrolled: boolean;
  certificateCriteria?: Criteria | null;
  customThumbnail?: boolean;
  hasCurriculum?: boolean;
  teacherNames?: string | null;
};

export type Person = { id: number; name: string; email: string | null; status: string; courseCount: number };

const covers = { LEARNING: learningArt, CODE: codeArt, DATABASE: databaseArt };

export function Cover({ course, className, role }: {
  course: Pick<Course, 'cover'> & Partial<Pick<Course, 'id' | 'status' | 'customThumbnail' | 'title'>>;
  className?: string; role?: Role;
}) {
  const scope = course.status === 'PUBLISHED' || !role ? '' : `/${role.toLowerCase()}`;
  const image = course.customThumbnail ? `/api/v1${scope}/courses/${course.id}/thumbnail`
    : /\bpython\b/i.test(course.title ?? '') ? pythonArt
      : course.cover === 'CODE' ? webArt
        : /\b(data science|analytics|statistics)\b/i.test(course.title ?? '') ? analysisArt : covers[course.cover];
  return <img src={image} alt="" className={className} />;
}

export function Load<T>({ endpoint, children, loading = 'Loading…', refreshMs, refreshEvent, keepDataOnRefreshError }: {
  endpoint: string;
  children: (data: T) => ReactNode;
  loading?: string;
  refreshMs?: number;
  refreshEvent?: string;
  keepDataOnRefreshError?: boolean;
}) {
  const [result, setResult] = useState<{ endpoint: string; data?: T; error?: Error }>();
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    let current = true;
    void get<T>(endpoint).then((data) => {
      if (current) setResult({ endpoint, data });
    }).catch((failure: unknown) => {
      if (!current) return;
      const error = failure instanceof Error ? failure : new Error();
      const accessDenied = error instanceof ApiError && [401, 403, 404].includes(error.status);
      setResult(previous => keepDataOnRefreshError && !accessDenied && previous?.endpoint === endpoint
        && previous.data !== undefined ? previous : { endpoint, error });
    });
    return () => { current = false; };
  }, [endpoint, attempt, keepDataOnRefreshError]);
  useEffect(() => {
    if (!refreshMs && !refreshEvent) return;
    function refresh() {
      if (!document.hidden) setAttempt((value) => value + 1);
    }
    const timer = refreshMs ? window.setInterval(refresh, refreshMs) : undefined;
    if (refreshEvent) window.addEventListener(refreshEvent, refresh);
    window.addEventListener('focus', refresh);
    document.addEventListener('visibilitychange', refresh);
    return () => {
      window.clearInterval(timer);
      if (refreshEvent) window.removeEventListener(refreshEvent, refresh);
      window.removeEventListener('focus', refresh);
      document.removeEventListener('visibilitychange', refresh);
    };
  }, [refreshMs, refreshEvent]);

  if (!result || result.endpoint !== endpoint) return <p role="status" className="workspace-panel">{loading}</p>;
  if (result.error) {
    if (result.error instanceof ApiError && result.error.status === 401) {
      return <p role="alert" className="workspace-panel">Your session has ended. <a href="/login">Sign in</a></p>;
    }
    if (result.error instanceof ApiError && [403, 404].includes(result.error.status)) {
      return <p role="alert" className="workspace-panel">{result.error.message}</p>;
    }
    return <div role="alert" className="workspace-panel">Unable to load this page.{' '}
      <button type="button" onClick={() => {
        setResult(undefined);
        setAttempt((value) => value + 1);
      }}>Try again</button>
    </div>;
  }
  return result.data === undefined ? null : children(result.data);
}

export function PageHeading({ title, description, eyebrow, children }: {
  title: string; description?: string; eyebrow?: string; children?: ReactNode;
}) {
  return <header className="page-heading">
    <div>{eyebrow && <span className="page-eyebrow">{eyebrow}</span>}
      <h1>{title}</h1>{description && <p>{description}</p>}</div>
    {children && <div className="workspace-actions">{children}</div>}
  </header>;
}

export function Pill({ children, tone = '' }: { children: ReactNode; tone?: string }) {
  return <span className={`workspace-pill ${tone}`}>{children}</span>;
}

export function humanStatus(status: string): string {
  if (status === 'PENDING') return 'Pending';
  return status.toLowerCase().replace(/_/g, ' ').replace(/^./, (letter) => letter.toUpperCase());
}

export function courseHref(course: Course, role?: Role): string {
  return role ? `/${role.toLowerCase()}/courses/${course.id}` : `/courses/${course.id}`;
}

export function CourseCards({ courses, role, link, action }: {
  courses: Course[]; role?: Role; link?: (course: Course) => string; action?: (course: Course) => ReactNode;
}) {
  if (!courses.length) return <p className="workspace-panel">No courses found.</p>;
  return <div className="course-grid">{courses.map((course) =>
    <article className="course-card" key={course.id}>
      <Cover course={course} role={role} />
      <div>
        <p className="course-code">{course.code}</p>
        <h3><a className="stretched-course-link" href={link?.(course) ?? courseHref(course, role)}>{course.title}</a></h3>
        <p>{course.category}</p>
        <Pill tone={course.enrolled ? 'positive' : ''}>{course.enrolled ? 'Enrolled'
          : role === 'ADMIN' || role === 'TEACHER' ? humanStatus(course.status)
            : course.enrollmentOpen ? 'Free enrollment' : 'Enrollment closed'}</Pill>
        {action?.(course)}
      </div>
    </article>
  )}</div>;
}

export function CourseRows({ courses, role }: { courses: Course[]; role: Role }) {
  if (!courses.length) return <p className="workspace-panel">No courses yet.</p>;
  return <ul className="dashboard-course-rows">{courses.map((course) => <li key={course.id}>
    <Cover course={course} role={role} />
    <div><a className="stretched-course-link" href={courseHref(course, role)}>{course.title}</a><p>{course.code}</p></div>
    {course.enrolledCount !== null && <span>{course.enrolledCount} enrolled</span>}
    <span className="row-arrow" aria-hidden="true">→</span>
  </li>)}</ul>;
}

export function Paging({ next, previous }: { next?: string; previous?: string }) {
  if (!next && !previous) return null;
  return <nav className="workspace-actions paging" aria-label="Page navigation">
    {previous && <a className="button-outline" href={previous}>First page</a>}
    {next && <a className="button-outline" href={next}>Next page</a>}
  </nav>;
}
