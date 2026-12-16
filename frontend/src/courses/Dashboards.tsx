import { formatIndiaTime, indiaTimeZone } from '../india-time';
import { useEffect, useState } from 'react';
import type { ReactNode } from 'react';
import { get } from '../identity/api';
import type { Profile } from '../identity/api';
import { CourseRows, humanStatus, Load, PageHeading, Pill } from './course-ui';
import type { Course, Person } from './course-ui';
import { initials } from './WorkspaceShell';
import { CourseProgressCard, usePrepareCourseProgress, useProgressCache } from './ProgressCharts';
import { DashboardAnalytics, DashboardContacts, DashboardEnrollmentBreakdown, RecentEnrollmentTrend } from './AnalyticsPages';
import { CourseCarousel, StudentCourseCarousel, useWorkspaceCourses } from './CourseCarousel';
import { DashboardSlides, useCarouselRotation } from './DashboardSlides';
import type { PlatformSummary } from './AnalyticsPages';
import platformArtwork from '../assets/platform-analysis.png';
import courseArtwork from '../assets/study-books.png';
import { BookOpenCheck, CalendarDays, ChartColumn, GraduationCap, Layers, Mail, Settings, UserRound, UserRoundPlus, Users } from 'lucide-react';
import type { LucideIcon } from 'lucide-react';

type DailyActivity = { date: string; lessonsCompleted: number };
type UpcomingLecture = { id: number; courseId: number; courseTitle: string; title: string;
  beginsAt: string; durationMinutes: number };

type Dashboard = {
  courses: number; students: number | null; teachers: number | null; recentCourses: Course[];
  recentTeachers: Person[]; activity: { action: string; courseTitle: string; occurredAt: string }[];
  upcomingLectures?: UpcomingLecture[];
  lecturesToday: number | null;
  studentMetrics: { lessonsCompleted: number; present: number; absent: number; weeklyActivity?: DailyActivity[] } | null;
};

const activityLabel: Record<string, string> = {
  COURSE_CREATED: 'Course created', COURSE_UPDATED: 'Course updated', COURSE_ARCHIVED: 'Course archived',
  TEACHER_ASSIGNED: 'Teacher assigned', TEACHER_REVOKED: 'Assignment revoked',
  STUDENT_ENROLLED: 'Student enrolled', ENROLLMENT_REVOKED: 'Enrollment revoked',
  ENROLLMENT_RESTORED: 'Enrollment restored',
};
const dashboardRefreshMs = 20_000;
const weekdayLabel = new Intl.DateTimeFormat('en', { weekday: 'short', timeZone: 'UTC' });
const fullDayLabel = new Intl.DateTimeFormat('en', { weekday: 'long', month: 'short', day: 'numeric', timeZone: 'UTC' });
const noLectures: UpcomingLecture[] = [];

function UpcomingLectures({ lectures }: { lectures: UpcomingLecture[] }) {
  const [now, setNow] = useState(Date.now);
  const upcoming = lectures.filter(lecture => Date.parse(lecture.beginsAt) > now);
  const nextStart = upcoming[0] ? Date.parse(upcoming[0].beginsAt) : undefined;
  useEffect(() => {
    if (nextStart === undefined) return;
    const update = () => setNow(Date.now());
    const timer = window.setTimeout(update, Math.min(Math.max(0, nextStart - Date.now()), 2_147_483_647));
    document.addEventListener('visibilitychange', update);
    return () => {
      window.clearTimeout(timer);
      document.removeEventListener('visibilitychange', update);
    };
  }, [nextStart, now]);
  return <Panel title="Upcoming live lectures" icon="▦">
    {upcoming.length ? <DashboardSlides items={upcoming} label="upcoming lecture">{lecture =>
      <div className="dashboard-live-event linked-panel">
        <h3><a className="stretched-course-link" href={`/student/courses/${lecture.courseId}/live`}>{lecture.title}</a></h3>
        <p className="muted">{lecture.courseTitle}</p>
        <p><time dateTime={lecture.beginsAt}>{formatIndiaTime(lecture.beginsAt)}</time> · {lecture.durationMinutes} min</p>
      </div>
    }</DashboardSlides> : <p className="muted">No upcoming live lectures in your enrolled courses.</p>}
    <a href="/student/live">View live lectures</a>
  </Panel>;
}

function WeeklyActivity({ days }: { days: DailyActivity[] }) {
  const maximum = Math.max(1, ...days.map(day => day.lessonsCompleted));
  const activeDays = days.filter(day => day.lessonsCompleted > 0).length;
  return <figure className="weekly-activity" aria-labelledby="weekly-activity-title">
    <figcaption className="weekly-activity-heading">
      <span className="dashboard-panel-icon" aria-hidden="true">▥</span>
      <div>
        <h3 id="weekly-activity-title">Weekly activity</h3>
      <p>{activeDays} of 7 days active · Lessons completed (IST)</p>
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

function Metrics({ values }: { values: [LucideIcon, string, number | string | null, string][] }) {
  return <dl className="dashboard-metrics">{values.map(([Icon, label, value, href]) => <div key={label} className="linked-panel">
    <span aria-hidden="true"><Icon size={23} /></span>
    <div><dt><a className="stretched-course-link" href={href}>{label}</a></dt><dd>{value ?? <><span aria-hidden="true">—</span><span className="visually-hidden">Not available</span></>}</dd></div>
  </div>)}</dl>;
}

function Panel({ title, children, icon, href }: { title: string; children: ReactNode; icon?: string; href?: string }) {
  return <section className={`workspace-panel${href ? ' linked-panel' : ''}`}><h2>
    {icon && <span className="dashboard-panel-icon" aria-hidden="true">{icon}</span>}
    {href ? <a className="stretched-course-link" href={href}>{title}</a> : title}
  </h2>{children}</section>;
}

export function DashboardPage({ profile }: { profile: Profile }) {
  const endpoint = profile.role === 'TEACHER' ? `/teacher/dashboard?timeZone=${encodeURIComponent(indiaTimeZone)}`
    : `/${profile.role.toLowerCase()}/dashboard`;
  return <Load<Dashboard> endpoint={endpoint} loading="Loading your dashboard…"
    refreshMs={profile.role === 'ADMIN' ? undefined : dashboardRefreshMs}>{data =>
    profile.role === 'ADMIN' ? <AdminDashboard data={data} name={profile.name} /> : <LearningDashboard data={data} profile={profile} />
  }</Load>;
}

function LearningDashboard({ data, profile }: { data: Dashboard; profile: Profile }) {
  const teacher = profile.role === 'TEACHER';
  const courses = useWorkspaceCourses(teacher ? 'teacher' : 'student', data.recentCourses);
  const { entries, load } = useProgressCache(dashboardRefreshMs);
  const rotation = useCarouselRotation(courses, teacher ? undefined : 2_000, id => entries[id] !== undefined);
  const selected = courses[rotation.index];
  const next = courses[(rotation.index + 1) % courses.length];
  const previous = courses[(rotation.index + courses.length - 1) % courses.length];
  usePrepareCourseProgress(load, dashboardRefreshMs, teacher ? undefined : selected?.id,
    teacher ? undefined : next?.id, teacher ? undefined : previous?.id);
  const shortcutCourse = teacher ? data.recentCourses[0] : selected;
  const myCourses = teacher ? '/teacher/courses' : '/student/courses';
  const progress = data.studentMetrics;
  const marked = progress ? progress.present + progress.absent : 0;
  const attendance = !progress ? null : marked ? `${Math.round(progress.present * 100 / marked)}%` : 'No marks';
  const metrics = <Metrics values={teacher
    ? [[Layers, 'Assigned courses', data.courses, myCourses], [Users, 'Students', data.students, '/teacher/students'],
      [CalendarDays, 'Lectures today', data.lecturesToday, '/teacher/live']]
    : [[Layers, 'Enrolled courses', data.courses, myCourses], [BookOpenCheck, 'Lessons completed', progress?.lessonsCompleted ?? null, myCourses],
      [ChartColumn, 'Attendance', attendance, '/student/attendance']]} />;
  return <div className="role-dashboard">
    <PageHeading title={teacher ? 'Your teaching day' : `Welcome back, ${profile.name.split(/\s+/)[0]}`}
      eyebrow={teacher ? `Welcome back, ${profile.name.split(/\s+/)[0]}` : 'Student workspace'}
      description={teacher ? 'Your assigned courses, students and live lectures.' : 'Pick up where you left off and see what’s coming up.'}>
      {teacher ? <a className="button-outline" href={myCourses}>Assigned courses</a>
        : <a className="button-outline" href="/student/explore">Browse courses</a>}
      {teacher && <a className="workspace-button" href="/teacher/support">Contact admin</a>}
    </PageHeading>
    <div className="dashboard-summary"><img src={teacher ? platformArtwork : courseArtwork} alt="" />{metrics}</div>
    {teacher && <DashboardAnalytics scope="teacher" />}
    {!teacher && <div className="dashboard-progress">
      <DashboardSlides items={courses} label="course progress" rotation={rotation}>{course => <CourseProgressCard
        data={entries[course.id]} courseTitle={course.title} retry={() => { void load(course.id, true); }} />}</DashboardSlides>
      {progress?.weeklyActivity?.length === 7 && <WeeklyActivity days={progress.weeklyActivity} />}
    </div>}
    <div className="dashboard-grid">
      <div className="dashboard-primary">
        <CourseCarousel courses={courses} role={teacher ? 'TEACHER' : 'STUDENT'} rotation={teacher ? undefined : rotation} />
        <DashboardContacts scope={teacher ? 'teacher' : 'student'} />
        <section className="dashboard-courses">
          <header className="panel-heading"><h2>{teacher ? 'Assigned courses' : 'My courses'}</h2><a href={myCourses}>View all</a></header>
          {teacher ? <CourseRows courses={data.recentCourses} role="TEACHER" />
            : <StudentCourseCarousel courses={courses} />}
        </section>
      </div>
      <div className="dashboard-stack">
        {teacher ? <Panel title="Course attendance" icon="▦" href="/teacher/attendance">
            <p className="muted">Review published attendance or upload marks for a live lecture.</p>
          </Panel>
          : <UpcomingLectures lectures={data.upcomingLectures ?? noLectures} />}
        {shortcutCourse && <>
          <Panel title="Live lecture videos" icon="▣" href={`${myCourses}/${shortcutCourse.id}/live?view=videos`}>
            <p className="muted">{shortcutCourse.title}</p>
          </Panel>
          <Panel title="Assessments" icon="▤" href={`${myCourses}/${shortcutCourse.id}/assessments`}>
            <p className="muted">{shortcutCourse.title}</p>
          </Panel>
        </>}
      </div>
    </div>
  </div>;
}

function AdminDashboard({ data, name }: { data: Dashboard; name: string }) {
  const [summary, setSummary] = useState<PlatformSummary>();
  useEffect(() => {
    let active = true;
    async function refresh() {
      if (document.hidden) return;
      try {
        const result = await get<PlatformSummary>('/admin/dashboard/summary');
        if (active && result?.courses && result?.teachers) setSummary(result);
      } catch {
        if (active) setSummary(undefined);
      }
    }
    void refresh();
    const timer = window.setInterval(refresh, dashboardRefreshMs);
    window.addEventListener('focus', refresh);
    return () => { active = false; window.clearInterval(timer); window.removeEventListener('focus', refresh); };
  }, []);
  return <div className="role-dashboard admin-overview">
    <PageHeading title="Platform overview" eyebrow={`Welcome back, ${name.split(/\s+/)[0]}`}
      description="Manage your people, courses and learning activity across AI Buddy.">
      <a className="workspace-button" href="/admin/teachers/register"><UserRoundPlus size={17} />Register teacher</a>
      <a className="button-outline" href="/admin/teachers/assign-courses"><Layers size={17} />Assign courses</a>
      <a className="button-outline" href="/admin/support"><Mail size={17} />Teacher support inbox</a>
      <a className="button-outline" href="/admin/administrators"><Settings size={17} />Manage administrators</a>
    </PageHeading>
    <div className="dashboard-summary"><img src={platformArtwork} alt="" />
      <Metrics values={ [[Users, 'Total students', data.students, '/admin/students'], [UserRound, 'Total teachers', data.teachers, '/admin/teachers'],
        [Layers, 'Total courses', data.courses, '/admin/courses'], [GraduationCap, 'Total enrollments',
          summary?.enrollments ?? null, '/admin/enrollments']] } />
    </div>
    <DashboardAnalytics scope="admin" lead={<RecentEnrollmentTrend summary={summary} />} />
    <div className="dashboard-grid admin-dashboard">
      <DashboardContacts scope="admin" />
      <section className="workspace-panel flush">
        <header className="panel-heading blush"><h2>Teaching team</h2><a href="/admin/teachers">Manage teachers</a></header>
        {summary && <div className="team-totals">
          <span><Users size={25} /><strong>{summary.teachers.active + summary.teachers.disabled + summary.teachers.pending}</strong> Teachers</span>
          <dl>{Object.entries(summary.teachers).map(([status, count]) => <div key={status}>
            <dt data-status={status}>{status === 'pending' ? 'Pending activation' : humanStatus(status)}</dt>
            <dd>{count}</dd></div>)}</dl>
        </div>}
        {data.recentTeachers.length
          ? <details className="recent-teachers"><summary>Recent teachers</summary>
          <div className="table-scroll"><table className="workspace-table">
            <thead><tr><th scope="col">Teacher</th><th scope="col">Courses</th><th scope="col">Status</th></tr></thead>
            <tbody>{data.recentTeachers.map((teacher) => <tr key={teacher.id}>
              <td><a className="table-person" href={`/admin/teachers/${teacher.id}`}><span className="avatar">{initials(teacher.name)}</span>{teacher.name}</a></td>
              <td>{teacher.courseCount}</td><td><Pill tone={teacher.status === 'ACTIVE' ? 'positive' : ''}>{teacher.status === 'PENDING' ? 'Invited' : humanStatus(teacher.status)}</Pill></td>
            </tr>)}</tbody>
          </table></div></details> : <p className="panel-pad">No teachers invited yet.</p>}
      </section>
      <section className="workspace-panel">
        <header className="panel-heading"><h2>Course overview</h2><a href="/admin/courses">View all courses</a></header>
        <div className="admin-course-overview">
          {summary ? <DashboardEnrollmentBreakdown summary={summary} /> : <CourseRows courses={data.recentCourses} role="ADMIN" />}
        </div>
      </section>
      <Panel title="Recent activity">
        {!data.activity.length ? <p>No course activity yet.</p> :
          <ul className="activity-list">{data.activity.map((entry, index) => <li key={`${entry.occurredAt}-${index}`}>
            <strong>{activityLabel[entry.action] ?? 'Course activity'}</strong>
            <p>{entry.courseTitle}</p>
            <time dateTime={entry.occurredAt}>{formatIndiaTime(entry.occurredAt)}</time>
          </li>)}</ul>}
      </Panel>
    </div>
  </div>;
}
