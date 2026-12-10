import type { ReactNode } from 'react';
import type { Profile } from '../identity/api';
import { Cover, CourseCards, courseHref, CourseRows, humanStatus, Load, PageHeading, Pill } from './course-ui';
import type { Course, Person } from './course-ui';
import { initials } from './WorkspaceShell';
import { CourseProgressCharts } from './ProgressCharts';

type Dashboard = {
  courses: number; students: number | null; teachers: number | null; recentCourses: Course[];
  recentTeachers: Person[]; activity: { action: string; courseTitle: string; occurredAt: string }[];
  upcomingLecture: { courseId: number; courseTitle: string; title: string;
    beginsAt: string; durationMinutes: number } | null;
  studentMetrics: { lessonsCompleted: number; present: number; absent: number } | null;
};

const activityLabel: Record<string, string> = {
  COURSE_CREATED: 'Course created', COURSE_UPDATED: 'Course updated', COURSE_ARCHIVED: 'Course archived',
  TEACHER_ASSIGNED: 'Teacher assigned', TEACHER_REVOKED: 'Assignment revoked',
  STUDENT_ENROLLED: 'Student enrolled', ENROLLMENT_REVOKED: 'Enrollment revoked',
  ENROLLMENT_RESTORED: 'Enrollment restored',
};
const studentDashboardRefreshMs = 20_000;

function Metrics({ values }: { values: [string, string, number | string | null][] }) {
  return <dl className="dashboard-metrics">{values.map(([icon, label, value]) => <div key={label}>
    <span aria-hidden="true">{icon}</span>
    <div><dt>{label}</dt><dd>{value ?? <><span aria-hidden="true">—</span><span className="visually-hidden">Not available</span></>}</dd></div>
  </div>)}</dl>;
}

function Panel({ title, children, className = '' }: { title: string; children: ReactNode; className?: string }) {
  return <section className={`workspace-panel ${className}`}><h2>{title}</h2>{children}</section>;
}

function Deferred({ title, message }: { title: string; message: string }) {
  return <Panel title={title}><p className="muted">{message}</p></Panel>;
}

export function DashboardPage({ profile }: { profile: Profile }) {
  const endpoint = `/${profile.role.toLowerCase()}/dashboard`;
  return <Load<Dashboard> endpoint={endpoint} loading="Loading your dashboard…"
    refreshMs={profile.role === 'STUDENT' ? studentDashboardRefreshMs : undefined}>{(data) => {
    if (profile.role === 'ADMIN') return <AdminDashboard data={data} />;
    const teacher = profile.role === 'TEACHER';
    const first = data.recentCourses[0];
    const myCourses = teacher ? '/teacher/courses' : '/student/courses';
    const progress = data.studentMetrics;
    const marked = progress ? progress.present + progress.absent : 0;
    const attendance = !progress ? null : marked ? `${Math.round(progress.present * 100 / marked)}%` : 'No marks';
    return <>
      <PageHeading title={teacher ? 'Your teaching day' : `Welcome back, ${profile.name.split(/\s+/)[0]}`}
        description={teacher ? `${profile.name} · Your courses and upcoming lectures` : 'A little progress, every day.'}>
        {teacher ? <a className="button-outline" href={myCourses}>Assigned courses</a>
          : <a className="button-outline" href="/student/explore">Browse courses</a>}
      </PageHeading>
      <Metrics values={teacher
        ? [['▤', 'Assigned courses', data.courses], ['♙', 'Students', data.students], ['▦', 'Lectures today', null]]
        : [['▤', 'Enrolled courses', data.courses], ['◇', 'Lessons completed', progress?.lessonsCompleted ?? null],
          ['▦', 'Attendance', attendance]]} />
      <div className="dashboard-grid">
        <section className="dashboard-hero">
          <div>
            <p className="course-code">{first ? `${first.code} · ${teacher ? 'Assigned course' : 'Continue learning'}` : 'Courses'}</p>
            <h2>{first?.title ?? (teacher ? 'No courses assigned yet' : 'Find your next course')}</h2>
            <p>{first?.category ?? (teacher ? 'Your administrator will assign your teaching courses.' : 'Browse the catalog and enroll for free.')}</p>
            <a className="workspace-button" href={first ? courseHref(first, profile.role) : teacher ? myCourses : '/student/explore'}>
              {first ? 'Open course' : teacher ? 'View assigned courses' : 'Browse courses'}
            </a>
          </div>
          <Cover course={first ?? { cover: 'LEARNING' }} />
        </section>
        {teacher ? <Panel title="Course attendance" className="dashboard-shortcut">
            <p className="muted">Review published attendance or upload marks for a live lecture.</p>
            <a className="button-outline" href="/teacher/attendance">Open attendance</a>
          </Panel>
          : <Panel title="Upcoming live">
            {data.upcomingLecture ? <>
              <h3>{data.upcomingLecture.title}</h3>
              <p className="muted">{data.upcomingLecture.courseTitle}</p>
              <p><time dateTime={data.upcomingLecture.beginsAt}>
                {new Date(data.upcomingLecture.beginsAt).toLocaleString()}
              </time> · {data.upcomingLecture.durationMinutes} min</p>
              <a className="button-outline" href={`/student/courses/${data.upcomingLecture.courseId}/live`}>View live lectures</a>
            </> : <p className="muted">No upcoming live lectures in your enrolled courses.</p>}
          </Panel>}
        <section className="dashboard-courses">
          <header className="panel-heading"><h2>{teacher ? 'Assigned courses' : 'My courses'}</h2><a href={myCourses}>View all</a></header>
          {teacher ? <CourseRows courses={data.recentCourses} role="TEACHER" />
            : <CourseCards courses={data.recentCourses.length > 1 ? data.recentCourses.slice(1) : data.recentCourses}
                role="STUDENT" />}
        </section>
        <div className="dashboard-stack">
          <Deferred title={teacher ? 'Recording ready' : 'Latest recording'} message="No recordings available." />
          <Deferred title={teacher ? 'Student work' : 'Due next'} message="No assignments available." />
        </div>
      </div>
      {!teacher && first && <div className="dashboard-progress"><CourseProgressCharts course={String(first.id)}
        courseTitle={first.title} refreshMs={studentDashboardRefreshMs} /></div>}
    </>;
  }}</Load>;
}

function AdminDashboard({ data }: { data: Dashboard }) {
  return <>
    <PageHeading title="Platform overview" description="Manage your people, courses and learning activity.">
      <a className="workspace-button" href="/admin/teachers/register">Register teacher</a>
      <a className="button-outline" href="/admin/teachers/assign-courses">Assign courses</a>
    </PageHeading>
    <Metrics values={ [['♙', 'Students', data.students], ['◇', 'Teachers', data.teachers], ['▤', 'Courses', data.courses]] } />
    <div className="dashboard-grid admin-dashboard">
      <section className="workspace-panel flush">
        <header className="panel-heading blush"><h2>Teaching team</h2><a href="/admin/teachers">Manage teachers</a></header>
        {data.recentTeachers.length
          ? <div className="table-scroll"><table className="workspace-table">
            <thead><tr><th scope="col">Teacher</th><th scope="col">Courses</th><th scope="col">Status</th></tr></thead>
            <tbody>{data.recentTeachers.map((teacher) => <tr key={teacher.id}>
              <td><a className="table-person" href={`/admin/teachers/${teacher.id}`}><span className="avatar">{initials(teacher.name)}</span>{teacher.name}</a></td>
              <td>{teacher.courseCount}</td><td><Pill tone={teacher.status === 'ACTIVE' ? 'positive' : ''}>{teacher.status === 'PENDING' ? 'Invited' : humanStatus(teacher.status)}</Pill></td>
            </tr>)}</tbody>
          </table></div> : <p className="panel-pad">No teachers invited yet.</p>}
      </section>
      <Panel title="Platform status">
        <ul className="status-list">
          <li>Zoom <Pill>Not configured</Pill></li><li>Live updates <Pill>Not available</Pill></li>
          <li>Recordings <Pill>Not available</Pill></li>
        </ul>
      </Panel>
      <section className="workspace-panel">
        <header className="panel-heading"><h2>Courses</h2><a href="/admin/courses">View all</a></header>
        <CourseRows courses={data.recentCourses} role="ADMIN" />
      </section>
      <Panel title="Recent activity">
        {!data.activity.length ? <p>No course activity yet.</p> :
          <ul className="activity-list">{data.activity.map((entry, index) => <li key={`${entry.occurredAt}-${index}`}>
            <strong>{activityLabel[entry.action] ?? 'Course activity'}</strong>
            <p>{entry.courseTitle}</p>
            <time dateTime={entry.occurredAt}>{new Date(entry.occurredAt).toLocaleString()}</time>
          </li>)}</ul>}
      </Panel>
    </div>
  </>;
}
