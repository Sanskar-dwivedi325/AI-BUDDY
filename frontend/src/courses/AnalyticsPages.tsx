import { useId, useState } from 'react';
import type { ReactNode } from 'react';
import { initials } from './WorkspaceShell';
import { Load, PageHeading, Paging } from './course-ui';
import { percent, TrendChart } from './DashboardVisuals';
import { formatIndiaDate, indiaDateTimeInput } from '../india-time';
import { CirclePlay, Radio, ListChecks, SquareCheck } from 'lucide-react';

type Staff = 'teacher' | 'admin';
type Scope = Staff | 'student';
type Contact = { id: number; name: string; courseId: number; courseTitle: string; hasPhoto: boolean };
type Person = { id: number; name: string; email?: string | null; photoCourseId: number; hasPhoto: boolean; courseCount: number };
type Metrics = {
  students: number;
  present: number; absent: number; unmarked: number;
  completedLessons: number; lessons: number;
  submittedQuizzes: number; quizzes: number;
  submittedAssignments: number; releasedAssignments: number; assignments: number;
  averageQuizPercent: number | null; averageAssignmentPercent: number | null;
};
type Analysis = {
  courseTitle: string | null;
  studentName: string | null;
  metrics: Metrics;
  teaching: { assigned: number; unassigned: number } | null;
};
type Slice = { label: string; count: number; tone: 'accent' | 'blush' | 'amber' | 'neutral' };
const metricIcons = { 'Live lecture attendance': Radio, 'Recorded lesson completion': CirclePlay,
  'Quiz submissions': SquareCheck, Assignments: ListChecks };

function MetricChart({ title, slices, empty, detail, href, markedOnly = false }: {
  title: string; slices: Slice[]; empty: string; detail?: string; href: string; markedOnly?: boolean;
}) {
  const id = useId();
  const Icon = metricIcons[title as keyof typeof metricIcons];
  const visibleSlices = markedOnly ? slices.slice(0, 2) : slices;
  const total = visibleSlices.reduce((sum, slice) => sum + slice.count, 0);
  let offset = 0;
  const stops = total ? visibleSlices.map(({ tone, count }) => {
    const start = offset / total * 100;
    offset += count;
    return `var(--analysis-${tone}) ${start}% ${offset / total * 100}%`;
  }).join(', ') : '';
  return <figure className="workspace-panel analysis-chart linked-panel" aria-labelledby={id}>
    <figcaption id={id}><a className="stretched-course-link" href={href}>{title}</a>
      {Icon && <Icon aria-hidden="true" size={17} />}</figcaption>
    {!total && <p className="muted">{empty}</p>}
    {(total > 0 || slices.some(slice => slice.count > 0)) && <>
      {total > 0 && <div className="analysis-ring" style={{ background: `conic-gradient(${stops})` }}>
        <strong>{title === 'Course status' ? total.toLocaleString() : percent(slices[0].count, total)}</strong>
      </div>}
      <dl className="analysis-legend">{slices.map(({ label, count, tone }) => <div key={label}>
        <dt><span data-tone={tone} aria-hidden="true" />{label}</dt><dd>{count.toLocaleString()}</dd>
      </div>)}</dl>
      {detail && <p className="analysis-note">{detail}</p>}
    </>}
  </figure>;
}

function InsightCharts({ data, scope, course, lead }: { data: Analysis; scope: Staff; course?: string; lead?: ReactNode }) {
  const m = data.metrics;
  const courses = `/${scope}/courses`;
  const base = course ? `${courses}/${course}` : courses;
  const work = course ? `${base}/assessments` : courses;
  return <><div className={`analysis-grid${lead ? ' analysis-grid-with-trend' : ''}`}>
    {lead}
    <MetricChart title="Live lecture attendance"
      detail={m.present + m.absent > 0 ? `${Math.round(100 * m.present / (m.present + m.absent))}% of marked lectures attended` : undefined} href={course ? `${base}/live?view=attendance` : `/${scope}/attendance`} markedOnly empty="No attendance marks recorded." slices={[
      { label: 'Present', count: m.present, tone: 'accent' },
      { label: 'Absent', count: m.absent, tone: 'amber' },
      { label: 'Recorded as unmarked', count: m.unmarked, tone: 'neutral' },
    ]} />
    <MetricChart title="Recorded lesson completion"
      detail={m.lessons > 0 ? `${Math.round(100 * m.completedLessons / m.lessons)}% of published videos completed` : undefined} href={base} empty="No published lessons for this roster." slices={[
      { label: 'Completed', count: m.completedLessons, tone: 'accent' },
      { label: 'Not completed', count: m.lessons - m.completedLessons, tone: 'blush' },
    ]} />
    <MetricChart title="Quiz submissions" href={course ? `${work}#quizzes` : work} empty="No published quizzes for this roster."
      detail={m.averageQuizPercent != null ? `Average best score: ${Math.round(m.averageQuizPercent)}%` : undefined} slices={[
      { label: 'Submitted', count: m.submittedQuizzes, tone: 'accent' },
      { label: 'Not submitted', count: m.quizzes - m.submittedQuizzes, tone: 'neutral' },
    ]} />
    <MetricChart title="Assignments" href={course ? `${work}#assignments` : work} empty="No published assignments for this roster."
      detail={m.averageAssignmentPercent != null ? `Average released score: ${Math.round(m.averageAssignmentPercent)}%` : undefined} slices={[
      { label: 'Results released', count: m.releasedAssignments, tone: 'accent' },
      { label: 'Submitted, results pending', count: m.submittedAssignments - m.releasedAssignments, tone: 'amber' },
      { label: 'Not submitted', count: m.assignments - m.submittedAssignments, tone: 'neutral' },
    ]} />
  </div>
    {data.teaching && <div className="analysis-coverage"><MetricChart title="Teacher coverage" href="/admin/teachers" empty="No active teacher accounts." slices={[
      { label: 'Active teachers with courses', count: data.teaching.assigned, tone: 'accent' },
      { label: 'Active teachers without courses', count: data.teaching.unassigned, tone: 'neutral' },
    ]} /></div>}
  </>;
}

function CourseStudentCards({ people, scope }: { people: Contact[]; scope: Staff }) {
  return <ul className="insight-people">{people.map(person => {
    const course = `/${scope}/courses/${person.courseId}`;
    return <li key={`${person.courseId}:${person.id}`}>
      <a href={`${course}/analytics?student=${person.id}`} title="View student analysis">
        {person.hasPhoto ? <img className="avatar insight-avatar" src={`/api/v1${course}/contact-photos/${person.id}`} alt="" loading="lazy" />
          : <span className="avatar insight-avatar" aria-hidden="true">{initials(person.name)}</span>}
        <strong>{person.name}</strong><span>{person.courseTitle}</span>
      </a>
    </li>;
  })}</ul>;
}

function PersonAvatar({ person, scope }: { person: Person; scope: Scope }) {
  return person.hasPhoto
    ? <img className="avatar insight-avatar" src={`/api/v1/${scope}/courses/${person.photoCourseId}/contact-photos/${person.id}`} alt="" loading="lazy" />
    : <span className="avatar insight-avatar" aria-hidden="true">{initials(person.name)}</span>;
}

function PeopleCards({ people, scope }: { people: Person[]; scope: Scope }) {
  return <ul className="insight-people">{people.map(person => <li key={person.id}>
    <a href={scope === 'admin' ? `/admin/students/${person.id}` : `/${scope}/people/${person.id}`}>
      <PersonAvatar person={person} scope={scope} />
      <strong>{person.name}</strong>{scope !== 'student' && person.email && <span>{person.email}</span>}
      <span>{courseCount(person.courseCount)}</span>
    </a>
  </li>)}</ul>;
}

function courseCount(count: number) {
  return `${count} ${count === 1 ? 'course' : 'courses'}`;
}

export function DashboardContacts({ scope }: { scope: Scope }) {
  const student = scope === 'student';
  return <section className="workspace-panel dashboard-insights">
    <header className="panel-heading">
      <h2>{student ? 'Your teachers' : 'Course students'}</h2>
      <div className="workspace-actions">
        <a href={`/${scope}/${student ? 'teachers' : 'students'}`}>{student ? 'Find a teacher' : 'Find a student'}</a>
        {student && <a href="/student/messages">All course messages</a>}
      </div>
    </header>
    <Load<Person[]> endpoint={`/${scope}/dashboard/contacts`}>{people => people.length
      ? <PeopleCards people={people} scope={scope} />
      : <p className="muted">{student ? 'No assigned teachers in your enrolled courses.' : 'No active students in published courses.'}</p>}
    </Load>
  </section>;
}

export function CoursePeople({ scope }: { scope: 'student' | 'teacher' }) {
  const student = scope === 'student';
  const path = student ? '/student/teachers' : '/teacher/students';
  const params = new URLSearchParams(location.search);
  const query = params.get('q')?.slice(0, 160) ?? '';
  const afterPerson = params.get('afterPerson') ?? '0';
  return <>
    <PageHeading title={student ? 'Find a teacher' : 'Find a student'}
      description={student ? 'Search teachers assigned to your enrolled courses.' : 'Search students in your published, assigned courses.'} />
    <form className="catalog-filter" action={path} role="search">
      <label>{student ? 'Teacher or course name' : 'Student name, email, or course'}
        <input name="q" type="search" maxLength={160} defaultValue={query} />
      </label><button type="submit">Search</button>
    </form>
    <section className="workspace-panel">
      <Load<Person[]> endpoint={`/${scope}/people?${new URLSearchParams({ q: query, afterPerson })}`}>{people => {
        const last = people.at(-1);
        return <>
          {people.length ? <PeopleCards people={people} scope={scope} /> : <p>No matching people in your courses.</p>}
          <Paging previous={afterPerson !== '0' ? `${path}?${new URLSearchParams({ q: query })}` : undefined}
            next={people.length === 24 && last ? `${path}?${new URLSearchParams({
              q: query, afterPerson: String(last.id),
            })}` : undefined} />
        </>;
      }}</Load>
    </section>
  </>;
}

export function CoursePerson({ scope, id }: { scope: 'student' | 'teacher'; id: string }) {
  const student = scope === 'student';
  const path = `/${scope}/people/${id}`;
  const after = new URLSearchParams(location.search).get('after') ?? '0';
  return <Load<{ person: Person; courses: Contact[] }> endpoint={`${path}?after=${encodeURIComponent(after)}`}>
    {({ person, courses }) => <>
      <PageHeading title={person.name} description={`${courseCount(person.courseCount)} shared with you`}>
        <a href={student ? '/student/teachers' : '/teacher/students'}>{student ? 'Find a teacher' : 'Find a student'}</a>
      </PageHeading>
      <section className="workspace-panel">
        <header className="panel-heading"><h2>{student ? 'Teaching assignments' : 'Course enrollments'}</h2>
          <PersonAvatar person={person} scope={scope} /></header>
        {!student && person.email && <p>Student email: {person.email}</p>}
        <ul className="person-course-list">{courses.map(course => {
          const base = `/${scope}/courses/${course.courseId}`;
          return <li key={course.courseId}><a href={base}>{course.courseTitle}</a>
            <div className="workspace-actions">
              {!student && <a href={`${base}/analytics?student=${id}`}>View progress</a>}
              <a href={`${base}/messages?with=${id}`}>Message</a>
            </div>
          </li>;
        })}</ul>
        {!courses.length && <p>No courses on this page.</p>}
        <Paging previous={after !== '0' ? path : undefined}
          next={courses.length === 24 ? `${path}?after=${courses.at(-1)!.courseId}` : undefined} />
      </section>
    </>}
  </Load>;
}

export function DashboardAnalytics({ scope, lead }: { scope: Staff; lead?: ReactNode }) {
  return <section className="dashboard-insights" aria-label="Learning analysis">
    <header className={lead ? 'visually-hidden' : 'panel-heading'}>
      <div><h2>Learning analysis</h2><p className="muted">Active enrollments in published courses</p></div>
      {scope === 'admin' && !lead && <a href="/admin/teachers">Manage teachers</a>}
    </header>
    <Load<Analysis> endpoint={`/${scope}/analytics`} refreshMs={20_000}>{data => <InsightCharts data={data} scope={scope} lead={lead} />}</Load>
  </section>;
}

export function CourseAnalytics({ scope, course }: { scope: Staff; course: string }) {
  const base = `/${scope}/courses/${course}`;
  const query = new URLSearchParams(location.search);
  const student = query.get('student') ?? '0';
  const after = query.get('after') ?? '0';
  const endpoint = `${base}/analytics`;
  return <Load<Analysis> endpoint={`${endpoint}?student=${encodeURIComponent(student)}`} refreshMs={20_000}>{data => <>
    <PageHeading title={data.studentName ?? 'Course analysis'} description={data.courseTitle ?? undefined}>
      <a className="button-outline" href={student === '0' ? base : endpoint}>{student === '0' ? 'Back to course' : 'All students'}</a>
      {scope === 'teacher' && student !== '0' && <a className="workspace-button" href={`${base}/messages?with=${encodeURIComponent(student)}`}>Message student</a>}
    </PageHeading>
    <InsightCharts data={data} scope={scope} course={course} />
    {student === '0' && <section className="workspace-panel dashboard-insights">
      <h2>Course students <span className="muted">({data.metrics.students})</span></h2>
      <Load<Contact[]> endpoint={`${base}/analytic-students?after=${encodeURIComponent(after)}`}>{people => <>
        {people.length ? <CourseStudentCards people={people} scope={scope} /> : <p>No active students on this page.</p>}
        <Paging previous={after !== '0' ? endpoint : undefined}
          next={people.length === 24 ? `${endpoint}?after=${people.at(-1)!.id}` : undefined} />
      </>}</Load>
    </section>}
  </>}</Load>;
}

type Workload = { courseId: number; courseTitle: string; status: string; students: number };
export type PlatformSummary = {
  courses: { published: number; draft: number; archived: number };
  teachers: { active: number; disabled: number; pending: number };
  enrollments: number; recentEnrollments: { date: string; count: number }[]; topCourses: Workload[];
};

export function RecentEnrollmentTrend({ summary }: { summary?: PlatformSummary }) {
  const [days, setDays] = useState('30');
  const today = indiaDateTimeInput(new Date().toISOString())!.slice(0, 10);
  const start = Date.parse(today) - (Number(days) - 1) * 86_400_000;
  const active = summary?.recentEnrollments.filter(item => Date.parse(item.date) >= start) ?? [];
  const enrollments = new Map(active.map(item => [item.date, item.count]));
  let cumulative = (summary?.enrollments ?? 0) - active.reduce((sum, item) => sum + item.count, 0);
  const points = [];
  if (summary) {
    for (let index = 0; index < Number(days); index++) {
      const day = new Date(start + index * 86_400_000).toISOString().slice(0, 10);
      cumulative += enrollments.get(day) ?? 0;
      points.push({ label: formatIndiaDate(day), value: cumulative });
    }
  }
  return <TrendChart title="Learning analysis" description="Active enrollments in published courses"
      points={points} empty="Enrollment totals unavailable."
      actions={<select aria-label="Enrollment period" value={days} onChange={event => setDays(event.target.value)}>
        <option value="30">Last 30 days</option><option value="90">Last 90 days</option>
      </select>} />;
}

export function DashboardEnrollmentBreakdown({ summary }: { summary: PlatformSummary }) {
  return <>
    <MetricChart title="Course status" href="/admin/courses" empty="No courses yet." slices={[
      { label: 'Published', count: summary.courses.published, tone: 'accent' },
      { label: 'Draft', count: summary.courses.draft, tone: 'amber' },
      { label: 'Archived', count: summary.courses.archived, tone: 'neutral' },
    ]} />
    <section><h3>Enrollments by course (Top 5)</h3>
      <EnrollmentBars courses={summary.topCourses} empty="No active enrollments to compare." />
    </section>
  </>;
}

export function AdminReports() {
  const path = '/admin/reports';
  const after = new URLSearchParams(location.search).get('after') ?? '0';
  return <>
    <PageHeading title="Platform reports" description="Enrollment, engagement and assessment results across published courses." />
    <DashboardAnalytics scope="admin" />
    <section className="workspace-panel dashboard-insights">
      <h2>Active enrollments by course</h2>
      <Load<Workload[]> endpoint={`${path}/enrollments?after=${encodeURIComponent(after)}`} refreshMs={20_000}>{courses => <>
        <EnrollmentBars courses={courses} empty="No published courses on this page." />
        {!!courses.length && <button type="button" className="button-outline" onClick={() => exportEnrollments(courses)}>
          Export enrollment page (CSV)
        </button>}
        <Paging previous={after !== '0' ? path : undefined}
          next={courses.length === 24 ? `${path}?after=${courses.at(-1)!.courseId}` : undefined} />
      </>}</Load>
    </section>
  </>;
}

function exportEnrollments(courses: Workload[]) {
  const rows = courses.map(({ courseTitle, students }) => {
    const title = /^[\s]*[=+\-@]/.test(courseTitle) ? "'" + courseTitle : courseTitle;
    return `"${title.replaceAll('"', '""')}",${students}`;
  });
  const url = URL.createObjectURL(new Blob([['Course,Active students', ...rows].join('\r\n')], { type: 'text/csv;charset=utf-8' }));
  const link = document.createElement('a');
  link.href = url;
  link.download = 'ai-buddy-enrollments.csv';
  link.click();
  window.setTimeout(() => URL.revokeObjectURL(url), 1000);
}

function EnrollmentBars({ courses, empty }: { courses: Workload[]; empty: string }) {
  const maximum = Math.max(1, ...courses.map(course => course.students));
  return courses.length ? <ul className="workload-list">{courses.map(course => <li key={course.courseId}>
    <a href={`/admin/courses/${course.courseId}${course.status === 'PUBLISHED' ? '/analytics' : ''}`}>{course.courseTitle}</a>
    <div className="workload-track" aria-hidden="true"><span style={{ width: `${course.students / maximum * 100}%` }} /></div>
    <strong>{course.students.toLocaleString()} students</strong>
  </li>)}</ul> : <p>{empty}</p>;
}

export function TeacherWorkload({ teacher }: { teacher: number }) {
  const path = `/admin/teachers/${teacher}`;
  const after = new URLSearchParams(location.search).get('after') ?? '0';
  return <section className="workspace-panel dashboard-insights" aria-label="Teacher workload">
    <h2>Teacher workload</h2>
    <p className="muted">Active students per assigned course</p>
    <Load<Workload[]> endpoint={`${path}/workload?after=${encodeURIComponent(after)}`}>{courses => {
      return <>
        <EnrollmentBars courses={courses} empty="No assigned courses on this page." />
        <Paging previous={after !== '0' ? path : undefined}
          next={courses.length === 24 ? `${path}?after=${courses.at(-1)!.courseId}` : undefined} />
      </>;
    }}</Load>
  </section>;
}
