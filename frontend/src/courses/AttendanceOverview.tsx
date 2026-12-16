import { useEffect, useState } from 'react';
import { CalendarCheck, CalendarDays, CalendarX, ChartColumn, CirclePlay, Clock3, Download, Layers, MonitorPlay } from 'lucide-react';
import attendanceArt from '../assets/attendance-calendar.png';
import { formatIndiaDate, formatIndiaTime } from '../india-time';
import { humanStatus, PageHeading, Pill } from './course-ui';
import { OverviewBand, percent, TrendChart } from './DashboardVisuals';
import { useOverviewData } from './useOverviewData';

export type AttendanceLecture = {
  id: number; title: string; beginsAt: string; durationMinutes: number; status: string; courseId: number; courseTitle: string;
};
type AttendanceScope = 'admin' | 'student' | 'teacher';
type Mark = { status: string };
type Row = { lecture: AttendanceLecture; mark: string };
const day = 86_400_000;
const attendancePath = (scope: AttendanceScope, lecture: AttendanceLecture) =>
  `/${scope}/courses/${lecture.courseId}/live/${lecture.id}/attendance`;

export function AttendanceOverview({ lectures, scope }: { lectures: AttendanceLecture[]; scope: AttendanceScope }) {
  const [now, setNow] = useState(Date.now);
  useEffect(() => {
    const tick = () => setNow(Date.now());
    const timer = window.setInterval(tick, 15_000);
    window.addEventListener('focus', tick);
    return () => { window.clearInterval(timer); window.removeEventListener('focus', tick); };
  }, []);
  const [range, setRange] = useState('all');
  const [courseState, setCourseState] = useState('All courses');
  const [course, setCourse] = useState('');
  const [query, setQuery] = useState('');
  const student = scope === 'student';
  const courseChoices = Array.from(new Map(lectures.map(item => [item.courseId, item.courseTitle])));
  const { data: progress } = useOverviewData<{ lessons: number; completed: number }>(
    student ? courseChoices.map(([id]) => `/student/courses/${id}/progress`) : []);
  const completed = new Set(courseChoices.filter(([id]) => {
    const item = progress?.[`/student/courses/${id}/progress`];
    return item && item.lessons > 0 && item.completed >= item.lessons;
  }).map(([id]) => id));
  const hasProgress = !!progress && Object.values(progress).every(item => item !== null);
  const statusCounts: Record<string, number> = {
    'All courses': courseChoices.length, Ongoing: courseChoices.length - completed.size, Completed: completed.size,
  };
  const needle = query.trim().toLocaleLowerCase();
  const matches = lectures.filter(item => (!course || course === String(item.courseId))
    && (!hasProgress || courseState === 'All courses' || (courseState === 'Completed') === completed.has(item.courseId))
    && (!needle || `${item.title} ${item.courseTitle}`.toLocaleLowerCase().includes(needle)));
  const past = matches.filter(item => Date.parse(item.beginsAt) <= now
    && (range === 'all' || Date.parse(item.beginsAt) >= now - Number(range) * day));
  const upcoming = matches.filter(item => item.status === 'SCHEDULED' && Date.parse(item.beginsAt) > now)
    .sort((a, b) => a.beginsAt.localeCompare(b.beginsAt));
  const { data, retry } = useOverviewData<Mark[]>(student ? lectures.filter(item => Date.parse(item.beginsAt) <= now)
    .map(item => attendancePath(scope, item)) : [], student ? 30_000 : undefined);
  const rows: Row[] = past.map(lecture => {
    const marks = data?.[attendancePath(scope, lecture)];
    return { lecture, mark: !student ? (lecture.status === 'SCHEDULED' ? '' : lecture.status)
      : marks === null ? 'UNAVAILABLE' : marks ? marks[0]?.status ?? 'UNMARKED' : 'LOADING' };
  });
  const present = rows.filter(row => row.mark === 'PRESENT').length;
  const absent = rows.filter(row => row.mark === 'ABSENT').length;
  const unmarked = rows.filter(row => row.mark === 'UNMARKED').length;
  const complete = !!data && rows.every(row => row.mark !== 'UNAVAILABLE');
  const metrics = student ? [
    { icon: ChartColumn, label: 'Overall attendance', value: complete ? percent(present, present + absent) : null },
    { icon: CalendarCheck, label: 'Attended sessions', value: complete ? present : null },
    { icon: CalendarX, label: 'Missed sessions', value: complete ? absent : null },
    { icon: CalendarDays, label: 'Total sessions', value: past.length },
  ] : [
    { icon: CalendarDays, label: 'Recent sessions', value: past.length },
    { icon: Clock3, label: 'Upcoming sessions', value: upcoming.length },
    { icon: Layers, label: 'Courses shown', value: new Set(matches.map(item => item.courseId)).size },
  ];
  const group = new Map<string, { present: number; total: number }>();
  for (const { lecture, mark } of [...rows].sort((a, b) => Date.parse(a.lecture.beginsAt) - Date.parse(b.lecture.beginsAt))) {
    if (mark !== 'PRESENT' && mark !== 'ABSENT') continue;
    const key = formatIndiaDate(lecture.beginsAt);
    const counts = group.get(key) ?? { present: 0, total: 0 };
    counts.present += Number(mark === 'PRESENT');
    counts.total++;
    group.set(key, counts);
  }
  const points = Array.from(group, ([label, counts]) => ({ label, value: Math.round(100 * counts.present / counts.total) }));
  const validRows = student ? rows.filter(row => row.mark !== 'LOADING' && row.mark !== 'UNAVAILABLE') : rows;
  const sessionsToTarget = Math.max(0, 4 * absent - present);

  return <>
    <PageHeading title="Attendance" eyebrow={`${scope} workspace`}
      description={student ? 'Track your attendance, view trends, and stay on top of upcoming sessions.'
        : 'Review attendance and manage marks for your course sessions.'}>
      {student && <button type="button" className="button-outline" disabled={!complete || !validRows.length}
        onClick={() => exportAttendance(validRows)}><Download size={16} />Export report (CSV)</button>}
    </PageHeading>
    <OverviewBand title="Attendance at a glance" artwork={attendanceArt}
      description={lectures.length === 24 ? 'Showing the latest 24 sessions.' : 'A quick overview of your course sessions.'} metrics={metrics} />
    <div className="collection-toolbar attendance-toolbar">
      {student && <div role="group" aria-label="Course status" className="segmented-control">
        {Object.entries(statusCounts).map(([label, count]) => <button key={label} type="button"
          disabled={!hasProgress && label !== 'All courses'} aria-pressed={courseState === label}
          onClick={() => { setCourseState(label); setCourse(''); }}>
          {label}{hasProgress && ` (${count})`}
        </button>)}
      </div>}
      <input type="search" aria-label="Search course or session" placeholder="Search course or session…"
        value={query} onChange={event => setQuery(event.target.value)} />
      <select aria-label="Filter attendance by course" value={course} onChange={event => {
        setCourse(event.target.value);
        setCourseState('All courses');
      }}>
        <option value="">All courses</option>
        {courseChoices.map(([id, title]) => <option value={id} key={id}>{title}</option>)}
      </select>
      <select aria-label="Attendance date range" value={range} onChange={event => setRange(event.target.value)}>
        <option value="all">All dates</option><option value="30">Last 30 days</option><option value="90">Last 90 days</option>
      </select>
    </div>
    {student && data && !complete && <p className="collection-status" role="status">Some marks could not be loaded.{' '}
      <button type="button" className="button-outline" onClick={retry}>Retry</button></p>}
    <div className={`attendance-insights${student ? '' : ' attendance-insights-staff'}`}>
      {student && <>
        <TrendChart title="Attendance trend" points={points} maximum={100} suffix="%" description="Attendance percentage over time"
          actions={<div className="segmented-control">{['30', '90'].map(days =>
            <button type="button" key={days} aria-pressed={range === days} onClick={() => setRange(days)}>{days} days</button>)}</div>}
          empty={data ? 'No published marks in the selected sessions.' : 'Loading published attendance…'} />
        <section className="workspace-panel attendance-distribution"><h2>Attendance breakdown</h2>
          <div className="attendance-breakdown"><div className="analysis-ring" aria-hidden="true" style={{ background: present + absent
            ? `conic-gradient(var(--chart-primary) ${present / (present + absent) * 100}%, var(--chart-secondary) 0)`
            : 'var(--chart-neutral)' }}><strong>{complete ? percent(present, present + absent) : '—'}</strong></div>
          <dl className="analysis-legend">
            <div><dt><span data-tone="accent" />Attended</dt><dd>{complete ? present : '—'}</dd></div>
            <div><dt><span data-tone="blush" />Missed</dt><dd>{complete ? absent : '—'}</dd></div>
            <div><dt><span data-tone="neutral" />Unmarked</dt><dd>{complete ? unmarked : '—'}</dd></div>
          </dl></div>
          <p className="attendance-explanation">{complete && present + absent > 0 ? <>
            <strong>80% attendance goal</strong><br />
            {sessionsToTarget ? `Attend the next ${sessionsToTarget} marked ${sessionsToTarget === 1 ? 'session' : 'sessions'} to reach 80% in this selection.`
              : 'You’ve reached this goal for the selected sessions.'}
          </> : 'Only marked sessions count towards attendance.'}</p>
        </section>
      </>}
      <section className="workspace-panel"><header className="panel-heading">
        <h2><CalendarDays size={18} /> Upcoming sessions</h2>{scope !== 'admin' && <a href={`/${scope}/live`}>Live lectures</a>}
      </header>
        {upcoming.length ? <SessionRows scope={scope} rows={upcoming.map(lecture => ({ lecture, mark: 'SCHEDULED' }))} />
          : <p className="muted">No upcoming sessions in this view.</p>}
      </section>
    </div>
    <div className="attendance-details">
      <section className="workspace-panel"><h2><CirclePlay size={18} /> Recent lectures</h2>
        {rows.length ? <SessionRows scope={scope} rows={rows} /> : <p>No recent lectures in this view.</p>}
      </section>
      {student && <section className="workspace-panel"><h2><Layers size={18} /> Course attendance</h2>
        <div className="table-scroll"><table className="workspace-table">
          <thead><tr><th scope="col">Course</th><th scope="col">Attended</th><th scope="col">Missed</th><th scope="col">Total</th><th scope="col">Attendance</th></tr></thead>
          <tbody>{courseChoices.filter(([id]) => rows.some(row => row.lecture.courseId === id)).map(([id, title]) => {
            const marks = rows.filter(row => row.lecture.courseId === id);
            const attended = marks.filter(row => row.mark === 'PRESENT').length;
            const missed = marks.filter(row => row.mark === 'ABSENT').length;
            const loaded = !!data && marks.every(row => row.mark !== 'UNAVAILABLE');
            return <tr key={id}><th scope="row"><a href={`/student/courses/${id}/live?view=attendance`}>{title}</a></th>
              <td>{loaded ? attended : '—'}</td><td>{loaded ? missed : '—'}</td><td>{marks.length}</td><td>{loaded ? percent(attended, attended + missed) : '—'}
                {loaded && attended + missed > 0 && <meter aria-label={`Attendance for ${title}`} min={0} max={attended + missed}
                  value={attended} />}</td></tr>;
          })}</tbody>
        </table></div>
        {!rows.length && <p className="muted">No recent sessions to summarize.</p>}
      </section>}
    </div>
  </>;
}

function SessionRows({ rows, scope }: { rows: Row[]; scope: AttendanceScope }) {
  return <ul className="session-rows">{rows.map(({ lecture, mark }) => <li key={lecture.id}>
    <span className="overview-icon" aria-hidden="true"><MonitorPlay size={18} /></span>
    <div><a href={attendancePath(scope, lecture)}>{lecture.title}</a>
      <span>{lecture.courseTitle} · <time dateTime={lecture.beginsAt}>{formatIndiaTime(lecture.beginsAt)}</time> · {lecture.durationMinutes} min</span>
    </div>
    {mark && <Pill tone={mark === 'PRESENT' ? 'positive' : mark === 'ABSENT' || mark === 'SCHEDULED' ? 'pending' : ''}>
      {humanStatus(mark)}
    </Pill>}
  </li>)}</ul>;
}

function exportAttendance(rows: Row[]) {
  const csvField = (value: string) => {
    const safe = /^[\s]*[=+\-@]/.test(value) ? "'" + value : value;
    return `"${safe.replaceAll('"', '""')}"`;
  };
  const csv = [['Course', 'Lecture', 'Start time (IST)', 'Attendance'],
    ...rows.map(({ lecture, mark }) => [lecture.courseTitle, lecture.title, formatIndiaTime(lecture.beginsAt), humanStatus(mark)])]
    .map(row => row.map(csvField).join(',')).join('\r\n');
  const url = URL.createObjectURL(new Blob([csv], { type: 'text/csv;charset=utf-8' }));
  const link = document.createElement('a');
  link.href = url;
  link.download = 'ai-buddy-attendance.csv';
  link.click();
  window.setTimeout(() => URL.revokeObjectURL(url), 1000);
}
