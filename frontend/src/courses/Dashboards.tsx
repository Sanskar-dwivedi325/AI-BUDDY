import type { ReactNode } from 'react';
import type { Profile } from '../identity/api';
import { CourseRows, humanStatus, Load, PageHeading, Pill } from './course-ui';
import type { Course, Person } from './course-ui';
import { initials } from './WorkspaceShell';
import { CourseProgressCharts } from './ProgressCharts';
import { DashboardAnalytics, DashboardContacts } from './AnalyticsPages';
import { CourseCarousel, StudentCourseCarousel, useWorkspaceCourses } from './CourseCarousel';

type DailyActivity = { date: string; lessonsCompleted: number };

type Dashboard = {
  courses: number; students: number | null; teachers: number | null; recentCourses: Course[];
  recentTeachers: Person[]; activity: { action: string; courseTitle: string; occurredAt: string }[];
  upcomingLecture: { courseId: number; courseTitle: string; title: string;
    beginsAt: string; durationMinutes: number } | null;
  studentMetrics: { lessonsCompleted: number; present: number; absent: number; weeklyActivity?: DailyActivity[] } | null;
};

const activityLabel: Record<string, string> = {
  COURSE_CREATED: 'Course created', COURSE_UPDATED: 'Course updated', COURSE_ARCHIVED: 'Course archived',
  TEACHER_ASSIGNED: 'Teacher assigned', TEACHER_REVOKED: 'Assignment revoked',
  STUDENT_ENROLLED: 'Student enrolled', ENROLLMENT_REVOKED: 'Enrollment revoked',
  ENROLLMENT_RESTORED: 'Enrollment restored',
};
const studentDashboardRefreshMs = 20_000;
const weekdayLabel = new Intl.DateTimeFormat('en', { weekday: 'short', timeZone: 'UTC' });
const fullDayLabel = new Intl.DateTimeFormat('en', { weekday: 'long', month: 'short', day: 'numeric', timeZone: 'UTC' });

function WeeklyActivity({ days }: { days: DailyActivity[] }) {
  const maximum = Math.max(1, ...days.map(day => day.lessonsCompleted));
  const activeDays = days.filter(day => day.lessonsCompleted > 0).length;
  return <figure className="weekly-activity" aria-labelledby="weekly-activity-title">
    <figcaption className="weekly-activity-heading">
      <span className="dashboard-panel-icon" aria-hidden="true">▥</span>
      <div>
        <h3 id="weekly-activity-title">Weekly activity</h3>
        <p>{activeDays} of 7 days active · Lessons completed (UTC)</p>
      </div>
    </figcaption>
    <ol className="weekly-activity-bars">
      {days.map(({ date, lessonsCompleted }) => {
        const day = new Date(`${date}T00:00:00Z`);
        const label = `${fullDayLabel.format(day)}: ${lessonsCompleted} ${lessonsCompleted === 1 ? 'lesson' : 'lessons'} completed`;
        return <li key={date} title={label}>
          <span className="visually-hidden">{label}</span>
          <div className="weekly-activity-track" aria-hidden="true">
            <span style={{ blockSize: `${lessonsCompleted / maximum * 100}%` }} />
          </div>
          <time dateTime={date} aria-hidden="true">{weekdayLabel.format(day)}</time>
        </li>;
      })}
    </ol>
  </figure>;
}

function Metrics({ values }: { values: [string, string, number | string | null][] }) {
  return <dl className="dashboard-metrics">{values.map(([icon, label, value]) => <div key={label}>
    <span aria-hidden="true">{icon}</span>
    <div><dt>{label}</dt><dd>{value ?? <><span aria-hidden="true">—</span><span className="visually-hidden">Not available</span></>}</dd></div>
  </div>)}</dl>;
}

function Panel({ title, children, icon }: { title: string; children: ReactNode; icon?: string }) {
  return <section className="workspace-panel"><h2>
    {icon && <span className="dashboard-panel-icon" aria-hidden="true">{icon}</span>}{title}
  </h2>{children}</section>;
}

function Deferred({ title, message, icon }: { title: string; message: string; icon: string }) {
  return <Panel title={title} icon={icon}><p className="muted">{message}</p></Panel>;
}

export function DashboardPage({ profile }: { profile: Profile }) {
  const endpoint = `/${profile.role.toLowerCase()}/dashboard`;
  return <Load<Dashboard> endpoint={endpoint} loading="Loading your dashboard…"
    refreshMs={profile.role === 'STUDENT' ? studentDashboardRefreshMs : undefined}>{data =>
    profile.role === 'ADMIN' ? <AdminDashboard data={data} /> : <LearningDashboard data={data} profile={profile} />
  }</Load>;
}

function LearningDashboard({ data, profile }: { data: Dashboard; profile: Profile }) {
  const teacher = profile.role === 'TEACHER';
  const first = data.recentCourses[0];
  const courses = useWorkspaceCourses(teacher ? 'teacher' : 'student', data.recentCourses);
  const myCourses = teacher ? '/teacher/courses' : '/student/courses';
  const progress = data.studentMetrics;
  const marked = progress ? progress.present + progress.absent : 0;
  const attendance = !progress ? null : marked ? `${Math.round(progress.present * 100 / marked)}%` : 'No marks';
  const metrics = <Metrics values={teacher
    ? [['▤', 'Assigned courses', data.courses], ['♙', 'Students', data.students], ['▦', 'Lectures today', null]]
    : [['▤', 'Enrolled courses', data.courses], ['◇', 'Lessons completed', progress?.lessonsCompleted ?? null],
      ['▦', 'Attendance', attendance]]} />;
  return <>
    <PageHeading title={teacher ? 'Your teaching day' : `Welcome back, ${profile.name.split(/\s+/)[0]}`}
      description={teacher ? `${profile.name} · Your courses and upcoming lectures` : 'A little progress, every day.'}>
      {teacher ? <a className="button-outline" href={myCourses}>Assigned courses</a>
        : <a className="button-outline" href="/student/explore">Browse courses</a>}
      {teacher && <a className="workspace-button" href="/teacher/support">Contact admin</a>}
    </PageHeading>
    {teacher && metrics}
    <div className="dashboard-grid">
      <div className="dashboard-primary">
        <CourseCarousel courses={courses} role={teacher ? 'TEACHER' : 'STUDENT'} />
        {!teacher && metrics}
        <DashboardContacts scope={teacher ? 'teacher' : 'student'} />
        <section className="dashboard-courses">
          <header className="panel-heading"><h2>{teacher ? 'Assigned courses' : 'My courses'}</h2><a href={myCourses}>View all</a></header>
          {teacher ? <CourseRows courses={data.recentCourses} role="TEACHER" />
            : <StudentCourseCarousel courses={courses} />}
        </section>
      </div>
      <div className="dashboard-stack">
        {teacher ? <Panel title="Course attendance" icon="▦">
            <p className="muted">Review published attendance or upload marks for a live lecture.</p>
            <a className="button-outline" href="/teacher/attendance">Open attendance</a>
          </Panel>
          : <Panel title="Upcoming live lectures" icon="▦">
            {data.upcomingLecture ? <div className="dashboard-live-event">
              <h3>{data.upcomingLecture.title}</h3>
              <p className="muted">{data.upcomingLecture.courseTitle}</p>
              <p><time dateTime={data.upcomingLecture.beginsAt}>
                {new Date(data.upcomingLecture.beginsAt).toLocaleString()}
              </time> · {data.upcomingLecture.durationMinutes} min</p>
              <a className="button-outline" href={`/student/courses/${data.upcomingLecture.courseId}/live`}>View live lectures</a>
            </div> : <p className="muted">No upcoming live lectures in your enrolled courses.</p>}
          </Panel>}
        <Deferred title={teacher ? 'Recording ready' : 'Latest recording'} message="No recordings available." icon="▣" />
        <Deferred title={teacher ? 'Student work' : 'Due next'} message="No assignments available." icon="▤" />
        {progress?.weeklyActivity?.length === 7 && <WeeklyActivity days={progress.weeklyActivity} />}
      </div>
    </div>
    {teacher && <DashboardAnalytics scope="teacher" />}
    {!teacher && first && <div className="dashboard-progress"><CourseProgressCharts course={String(first.id)}
      courseTitle={first.title} refreshMs={studentDashboardRefreshMs} /></div>}
  </>;
}

function AdminDashboard({ data }: { data: Dashboard }) {
  return <>
    <PageHeading title="Platform overview" description="Manage your people, courses and learning activity.">
      <a className="workspace-button" href="/admin/teachers/register">Register teacher</a>
      <a className="button-outline" href="/admin/teachers/assign-courses">Assign courses</a>
      <a className="button-outline" href="/admin/support">Teacher support inbox</a>
      <a className="button-outline" href="/admin/administrators">Manage administrators</a>
    </PageHeading>
    <DashboardAnalytics scope="admin" />
    <DashboardContacts scope="admin" />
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
