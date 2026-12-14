import { useId } from 'react';
import { initials } from './WorkspaceShell';
import { Load, PageHeading, Paging } from './course-ui';

type Staff = 'teacher' | 'admin';
type Scope = Staff | 'student';
type Contact = { id: number; name: string; courseId: number; courseTitle: string; hasPhoto: boolean };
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

function MetricChart({ title, slices, empty, ring = false, detail, href }: {
  title: string; slices: Slice[]; empty: string; ring?: boolean; detail?: string; href: string;
}) {
  const id = useId();
  const total = slices.reduce((sum, slice) => sum + slice.count, 0);
  let offset = 0;
  const stops = total ? slices.map(({ tone, count }) => {
    const start = offset / total * 100;
    offset += count;
    return `var(--analysis-${tone}) ${start}% ${offset / total * 100}%`;
  }).join(', ') : '';
  return <figure className="workspace-panel analysis-chart linked-panel" aria-labelledby={id}>
    <figcaption id={id}><a className="stretched-course-link" href={href}>{title}</a></figcaption>
    {total === 0 ? <p className="muted">{empty}</p> : <>
      {ring
        ? <div className="analysis-ring" aria-hidden="true" style={{ background: `conic-gradient(${stops})` }}>
          <strong>{total.toLocaleString()}</strong>
        </div>
        : <div className="analysis-track" aria-hidden="true" style={{ background: `linear-gradient(to right, ${stops})` }} />}
      <dl className="analysis-legend">{slices.map(({ label, count, tone }) => <div key={label}>
        <dt><span data-tone={tone} aria-hidden="true" />{label}</dt><dd>{count.toLocaleString()}</dd>
      </div>)}</dl>
      {detail && <p className="analysis-note">{detail}</p>}
    </>}
  </figure>;
}

function InsightCharts({ data, scope, course }: { data: Analysis; scope: Staff; course?: string }) {
  const m = data.metrics;
  const courses = `/${scope}/courses`;
  const base = course ? `${courses}/${course}` : courses;
  const work = course ? `${base}/assessments` : courses;
  return <div className="analysis-grid">
    <MetricChart title="Live lecture attendance"
      detail={m.present + m.absent > 0 ? `${Math.round(100 * m.present / (m.present + m.absent))}% of marked lectures attended` : undefined} href={course ? `${base}/live?view=attendance` : `/${scope}/attendance`} ring empty="No attendance marks recorded." slices={[
      { label: 'Present', count: m.present, tone: 'accent' },
      { label: 'Absent', count: m.absent, tone: 'amber' },
      { label: 'Recorded as unmarked', count: m.unmarked, tone: 'neutral' },
    ]} />
    <MetricChart title="Recorded lesson completion"
      detail={m.lessons > 0 ? `${Math.round(100 * m.completedLessons / m.lessons)}% of published videos completed` : undefined} href={base} ring empty="No published lessons for this roster." slices={[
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
    {data.teaching && <MetricChart title="Teacher coverage" href="/admin/teachers" ring empty="No active teacher accounts." slices={[
      { label: 'Active teachers with courses', count: data.teaching.assigned, tone: 'accent' },
      { label: 'Active teachers without courses', count: data.teaching.unassigned, tone: 'neutral' },
    ]} />}
  </div>;
}

function PeopleCards({ people, scope }: { people: Contact[]; scope: Scope }) {
  return <ul className="insight-people">{people.map(person => {
    const course = `/${scope}/courses/${person.courseId}`;
    const destination = scope === 'student'
      ? `${course}/messages?with=${person.id}`
      : `${course}/analytics?student=${person.id}`;
    return <li key={`${person.courseId}:${person.id}`}>
      <a href={destination} title={scope === 'student' ? 'Open course message' : 'View student analysis'}>
        {person.hasPhoto ? <img className="avatar insight-avatar" src={`/api/v1${course}/contact-photos/${person.id}`} alt="" loading="lazy" />
          : <span className="avatar insight-avatar" aria-hidden="true">{initials(person.name)}</span>}
        <strong>{person.name}</strong><span>{person.courseTitle}</span>
      </a>
    </li>;
  })}</ul>;
}

export function DashboardContacts({ scope }: { scope: Scope }) {
  const student = scope === 'student';
  return <section className="workspace-panel dashboard-insights">
    <header className="panel-heading">
      <h2>{student ? 'Your teachers' : 'Course students'}</h2>
      <div className="workspace-actions">
        <a href={student ? '/student/teachers' : `/${scope}/students`}>{student ? 'Find a teacher' : 'Find a student'}</a>
        {student && <a href="/student/messages">All course messages</a>}
      </div>
    </header>
    <Load<Contact[]> endpoint={`/${scope}/dashboard/contacts`}>{people => people.length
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
  const beforeCourse = params.get('beforeCourse') ?? '0';
  const afterPerson = params.get('afterPerson') ?? '0';
  return <>
    <PageHeading title={student ? 'Find a teacher' : 'Find a student'}
      description={student ? 'Search teachers assigned to your enrolled courses.' : 'Search students in your published, assigned courses.'} />
    <form className="catalog-filter" action={path} role="search">
      <label>{student ? 'Teacher or course name' : 'Student name, email, ID, or course'}
        <input name="q" type="search" maxLength={160} defaultValue={query} />
      </label><button type="submit">Search</button>
    </form>
    <section className="workspace-panel">
      <Load<Contact[]> endpoint={`/${scope}/people?${new URLSearchParams({ q: query, beforeCourse, afterPerson })}`}>{people => {
        const last = people.at(-1);
        return <>
          {people.length ? <PeopleCards people={people} scope={scope} /> : <p>No matching people in your courses.</p>}
          <Paging previous={beforeCourse !== '0' ? `${path}?${new URLSearchParams({ q: query })}` : undefined}
            next={people.length === 24 && last ? `${path}?${new URLSearchParams({
              q: query, beforeCourse: String(last.courseId), afterPerson: String(last.id),
            })}` : undefined} />
        </>;
      }}</Load>
    </section>
  </>;
}

export function DashboardAnalytics({ scope }: { scope: Staff }) {
  return <section className="dashboard-insights" aria-label="Learning analysis">
    <header className="panel-heading">
      <div><h2>Learning analysis</h2><p className="muted">Active enrollments in published courses</p></div>
      {scope === 'admin' && <a href="/admin/teachers">Manage teachers</a>}
    </header>
    <Load<Analysis> endpoint={`/${scope}/analytics`} refreshMs={20_000}>{data => <InsightCharts data={data} scope={scope} />}</Load>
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
        {people.length ? <PeopleCards people={people} scope={scope} /> : <p>No active students on this page.</p>}
        <Paging previous={after !== '0' ? endpoint : undefined}
          next={people.length === 24 ? `${endpoint}?after=${people.at(-1)!.id}` : undefined} />
      </>}</Load>
    </section>}
  </>}</Load>;
}

type Workload = { courseId: number; courseTitle: string; status: string; students: number };

export function TeacherWorkload({ teacher }: { teacher: number }) {
  const path = `/admin/teachers/${teacher}`;
  const after = new URLSearchParams(location.search).get('after') ?? '0';
  return <section className="workspace-panel dashboard-insights" aria-label="Teacher workload">
    <h2>Teacher workload</h2>
    <p className="muted">Active students per assigned course</p>
    <Load<Workload[]> endpoint={`${path}/workload?after=${encodeURIComponent(after)}`}>{courses => {
      const maximum = Math.max(1, ...courses.map(course => course.students));
      return <>
        {courses.length ? <ul className="workload-list">{courses.map(course => <li key={course.courseId}>
          <a href={`/admin/courses/${course.courseId}${course.status === 'PUBLISHED' ? '/analytics' : ''}`}>{course.courseTitle}</a>
          <div className="workload-track" aria-hidden="true"><span style={{ width: `${course.students / maximum * 100}%` }} /></div>
          <strong>{course.students.toLocaleString()} students</strong>
        </li>)}</ul> : <p>No assigned courses on this page.</p>}
        <Paging previous={after !== '0' ? path : undefined}
          next={courses.length === 24 ? `${path}?after=${courses.at(-1)!.courseId}` : undefined} />
      </>;
    }}</Load>
  </section>;
}
