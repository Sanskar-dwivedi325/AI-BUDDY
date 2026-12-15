import { useEffect, useState } from 'react';
import { AuthForm } from '../identity/AuthForm';
import { ApiError, get, post, postForm, put, remove } from '../identity/api';
import { CourseCards, Load, PageHeading, Paging, Pill } from './course-ui';
import type { Course } from './course-ui';
import { LessonPlayer, uploadCourseVideo, VideoFileField, videoFile } from './LessonPages';
import type { Lesson } from './LessonPages';
import { useWorkspaceCourses } from './CourseCarousel';

type Lecture = { id: number; title: string; description?: string; beginsAt: string; durationMinutes: number;
  status: string; zoomConnected: boolean; joinConfigured: boolean };
type ManagedLecture = { lecture: Lecture; teacherId: number; manualJoinUrl: string | null };
type HostChoice = { id: number; name: string };
type Mark = { studentId: number; name: string; email?: string | null; status: string };
type Correction = { id: number; studentName: string; previous: string; requested: string; reason: string;
  state: string; reviewerNote: string | null };
type Preview = { id: number; version: number; state: string; rows: {
  row: number; identifier: string; previous: string | null; proposed: string | null; resolution: string; issue: string | null;
}[] };
type Scope = 'teacher' | 'student' | 'admin';
type AttendanceLecture = Pick<Lecture, 'id' | 'title' | 'beginsAt' | 'durationMinutes' | 'status'> & {
  courseId: number; courseTitle: string;
};
type TeachingSchedule = Omit<AttendanceLecture, 'durationMinutes'>;

export function LiveCourses({ scope, attendance }: { scope: Scope; attendance: boolean }) {
  if (scope === 'teacher' && !attendance) return <>
    <PageHeading title="Live lectures" />
    <TeacherSchedule />
  </>;
  return <>
    <PageHeading title={attendance ? 'Attendance' : 'Live lectures'} description="Choose a course to continue." />
    {attendance && <section className="lecture-attendance-section">
      <h2>Recent lectures</h2>
      <Load<AttendanceLecture[]> endpoint={`/${scope}/attendance/lectures`}>{items =>
        <AttendanceLectureCards items={items} scope={scope} />}</Load>
    </section>}
    <section aria-labelledby="lecture-courses-heading">
      <h2 id="lecture-courses-heading">Courses</h2>
      <Load<Course[]> endpoint={`/${scope}/courses`}>{(courses) => <CourseCards courses={courses}
        link={(course) => `/${scope}/courses/${course.id}/live${attendance ? '?view=attendance' : ''}`} />}</Load>
    </section>
  </>;
}

function AttendanceLectureCards({ items, scope }: { items: AttendanceLecture[]; scope: Scope }) {
  if (!items.length) return <p className="workspace-panel">No lectures to show.</p>;
  return <div className="course-grid">{items.map(lecture =>
    <a className="workspace-panel attendance-lecture-card" key={lecture.id}
      href={`/${scope}/courses/${lecture.courseId}/live/${lecture.id}/attendance`}>
      <strong>{lecture.title}</strong>
      {lecture.courseTitle && <span>{lecture.courseTitle}</span>}
      <span><time dateTime={lecture.beginsAt}>{new Date(lecture.beginsAt).toLocaleString()}</time> · {lecture.durationMinutes} min</span>
      <span><Pill>{lecture.status.toLowerCase()}</Pill></span>
      <span>View attendance →</span>
    </a>)}</div>;
}

export function CourseLive({ course, scope, lecture }: { course: string; scope: Scope; lecture?: string }) {
  const path = `/${scope}/courses/${course}/live`;
  const view = new URLSearchParams(location.search).get('view');
  if (view === 'attendance') return <>
    <PageHeading title="Lecture attendance"><a className="button-outline" href={`/${scope}/attendance`}>All attendance</a></PageHeading>
    <Load<Lecture[]> endpoint={path}>{items => <AttendanceLectureCards scope={scope}
      items={items.map(lecture => ({ ...lecture, courseId: Number(course), courseTitle: '' }))} />}</Load>
  </>;
  if (view === 'videos') return <CourseLectureVideos course={course} scope={scope} />;
  if (scope === 'admin') return <Load<Course> endpoint={`/admin/courses/${course}`}>
    {item => <AdminLive course={course} lecture={lecture} archived={item.status === 'ARCHIVED'} />}
  </Load>;
  if (scope === 'teacher' && lecture) return <>
    <PageHeading title="Scheduled lecture"><a className="button-outline" href={path}>Back to schedules</a></PageHeading>
    <Load<Lecture> endpoint={`${path}/${lecture}`}>{item => <LectureCard item={item} course={course} scope={scope} />}</Load>
  </>;
  return <>
    <PageHeading title="Live lectures">
      <a className="button-outline" href={`/${scope}/courses/${course}`}>Back to course</a>
      <a className="button-outline" href={`${path}?view=videos`}>Live lecture videos</a>
    </PageHeading>
    {scope === 'teacher' ? <TeacherSchedule course={course} /> :
      <Load<Lecture[]> endpoint={path}>{items => !items.length ? <p className="workspace-panel">No lectures scheduled.</p>
        : <div className="course-grid">{items.map(item => <LectureCard key={item.id} item={item} course={course} scope={scope} />)}</div>}
      </Load>}
  </>;
}

const noCourses: Course[] = [];

function ScheduleFields({ course }: { course?: string }) {
  const courses = useWorkspaceCourses('teacher', noCourses);
  return <section className="workspace-panel edit-panel">
      <h2>Schedule lecture</h2>
      <AuthForm label="Schedule" onSubmit={async (f) => {
        const starts = new Date(String(f.get('starts')));
        if (!Number.isFinite(starts.getTime())) throw new ApiError(400, 'Choose a valid local date and time.');
        await post(`/teacher/courses/${course ?? Number(f.get('course'))}/live`, {
          title: f.get('title'), description: f.get('description'), beginsAt: starts.toISOString(),
          durationMinutes: Number(f.get('duration')), manualJoinUrl: f.get('join'),
        });
        location.reload();
      }}>
        {!course && <label>Course<select name="course" required defaultValue="">
          <option value="" disabled>Select an assigned course</option>
          {courses.map(item => <option key={item.id} value={item.id}>{item.title} · {item.code}</option>)}
        </select></label>}
        <label>Title<input name="title" required maxLength={160} /></label>
        <label>Description<textarea name="description" maxLength={4000} /></label>
        <div className="course-form-grid">
          <label>Start time (your local time)<input name="starts" type="datetime-local" required /></label>
          <label>Duration in minutes<input name="duration" type="number" min={5} max={480} defaultValue={60} required /></label>
        </div>
        <label>Meeting link<input name="join" type="url" maxLength={2048} required placeholder="https://…" /></label>
        <p className="muted">Use a Zoom, Google Meet, or Microsoft Teams join link.</p>
      </AuthForm>
    </section>;
}

function TeacherSchedule({ course }: { course?: string }) {
  const before = new URLSearchParams(location.search).get('before') ?? '0';
  const path = course ? `/teacher/courses/${course}/live` : '/teacher/live';
  const query = new URLSearchParams({ course: course ?? '0', before });
  return <div className="lecture-schedule-layout">
    <ScheduleFields course={course} />
    <section className="workspace-panel" aria-label="Your scheduled lectures">
      <h2>Your scheduled lectures</h2>
      <Load<TeachingSchedule[]> endpoint={`/teacher/live/lectures?${query}`}>{items => <>
        {items.length ? <ul className="lecture-schedule-list" tabIndex={0} aria-label="Scroll through your scheduled lectures">
          {items.map(item => <li key={item.id}>
            <a href={`/teacher/courses/${item.courseId}/live/${item.id}`}>
              <strong title={item.title}>{item.title}</strong>
              <span title={item.courseTitle}>{item.courseTitle}</span>
              <time dateTime={item.beginsAt}>{new Date(item.beginsAt).toLocaleString()}</time>
              <Pill>{item.status.toLowerCase()}</Pill>
            </a>
          </li>)}
        </ul> : <p>No lectures scheduled.</p>}
        {items.length > 3 && <p className="muted">Scroll the list for more lectures.</p>}
        <Paging previous={before !== '0' ? path : undefined}
          next={items.length === 50 ? `${path}?before=${items.at(-1)!.id}` : undefined} />
      </>}</Load>
    </section>
  </div>;
}

function LectureCard({ item, course, scope }: { item: Lecture; course: string; scope: Scope }) {
  const path = `/${scope}/courses/${course}/live/${item.id}`;
  const teacher = scope === 'teacher';
  const [link, setLink] = useState<string>();
  return <article className="workspace-panel">
    <h2>{item.title}</h2>
    <p><time dateTime={item.beginsAt}>{new Date(item.beginsAt).toLocaleString()}</time> · {item.durationMinutes} min</p>
    <p><Pill>{item.status.toLowerCase()}</Pill></p>
    {scope !== 'admin' && (item.joinConfigured || teacher && item.zoomConnected) && <AuthForm
      label={teacher && item.zoomConnected ? 'Request host access' : 'Get meeting link'} onSubmit={async () => {
        const grant = teacher ? await post<{ url: string }>(`${path}/host`) : await get<{ url: string }>(`${path}/join`);
        setLink(grant.url);
        return 'Meeting link ready.';
      }} />}
    {link && <p><a href={link} target="_blank" rel="noreferrer">Open meeting link</a></p>}
    <p><a href={`${path}/attendance`}>Attendance</a></p>
    {scope !== 'admin' && <LectureVideo course={course} lecture={item} teacher={teacher} />}
  </article>;
}

function AdminLive({ course, lecture, archived }: { course: string; lecture?: string; archived: boolean }) {
  const base = `/admin/courses/${course}`;
  const path = `${base}/live`;
  return <>
    <PageHeading title={lecture ? 'Manage lecture' : 'Live lectures'}>
      <a className="button-outline" href={lecture ? path : base}>{lecture ? 'Back to schedule' : 'Back to course'}</a>
      <a className="button-outline" href={`${path}?view=videos`}>Lecture recordings</a>
    </PageHeading>
    {lecture ? <Load<ManagedLecture> endpoint={`${path}/${lecture}`}>{item => <>
      <LectureCard item={item.lecture} course={course} scope="admin" />
      <p><a href={`${path}/${lecture}/recordings`}>View and manage recordings</a></p>
      {!archived && item.lecture.status !== 'CANCELLED' && <>
        <AdminLectureEditor path={path} item={item} />
        <section className="workspace-panel"><AuthForm label="Remove lecture" onSubmit={async () => {
          const message = item.lecture.zoomConnected
            ? 'Remove this lecture from AI Buddy? The provider meeting is not cancelled; historical attendance is retained.'
            : 'Remove this lecture from the schedule? Historical attendance and recordings are retained.';
          if (!confirm(message)) return;
          await remove(`${path}/${lecture}`);
          location.assign(path);
        }} /></section>
      </>}
    </>}</Load> : <>
      {!archived && <AdminLectureEditor path={path} />}
      <Load<Lecture[]> endpoint={path}>{items => <section className="workspace-panel">
        {items.length ? <ul className="lesson-card-list">{items.map(item => <li key={item.id}>
          <a href={`${path}/${item.id}`}><strong>{item.title}</strong> · {new Date(item.beginsAt).toLocaleString()}
            <Pill>{item.status.toLowerCase()}</Pill></a>
        </li>)}</ul> : <p>No lectures scheduled.</p>}
      </section>}</Load>
    </>}
  </>;
}

function AdminLectureEditor({ path, item }: { path: string; item?: ManagedLecture }) {
  const lecture = item?.lecture;
  const scheduleLocked = !!lecture && (lecture.zoomConnected || lecture.status !== 'SCHEDULED'
    || Date.parse(lecture.beginsAt) <= Date.now());
  const time = lecture ? new Date(lecture.beginsAt) : undefined;
  const local = time ? new Date(time.getTime() - time.getTimezoneOffset() * 60_000).toISOString().slice(0, 16) : undefined;
  return <section className="workspace-panel edit-panel">
    <h2>{lecture ? 'Edit lecture' : 'Schedule lecture'}</h2>
    <AuthForm label={lecture ? 'Save lecture changes' : 'Schedule lecture'} onSubmit={async fields => {
      const start = scheduleLocked ? lecture.beginsAt : new Date(String(fields.get('start'))).toISOString();
      const input = {
        teacherId: scheduleLocked ? item.teacherId : Number(fields.get('teacher')),
        lecture: { title: fields.get('title'), description: fields.get('description'), beginsAt: start,
          durationMinutes: scheduleLocked ? lecture.durationMinutes : Number(fields.get('duration')),
          manualJoinUrl: scheduleLocked ? item.manualJoinUrl : fields.get('join') },
      };
      if (lecture) await put(`${path}/${lecture.id}`, input);
      else await post(path, input);
      location.reload();
    }}>
      <label>Title<input name="title" defaultValue={lecture?.title} required maxLength={160} /></label>
      <label>Description<textarea name="description" defaultValue={lecture?.description} maxLength={4000} /></label>
      {scheduleLocked ? <p>Timing and host are retained for past and provider-managed meetings.</p> : <>
        <Load<HostChoice[]> endpoint={`${path}/hosts`}>{hosts => <label>Assigned teacher
          <select name="teacher" defaultValue={item?.teacherId ?? ''} required>
            <option value="" disabled>{hosts.length ? 'Select a teacher' : 'Assign an active teacher first'}</option>
            {hosts.map(host => <option key={host.id} value={host.id}>{host.name}</option>)}
          </select></label>}</Load>
        <label>Start time (local time)<input name="start" type="datetime-local" defaultValue={local} required /></label>
        <label>Duration in minutes<input name="duration" type="number" min={5} max={480}
          defaultValue={lecture?.durationMinutes ?? 60} required /></label>
        <label>Meeting link<input name="join" type="url" defaultValue={item?.manualJoinUrl ?? ''} maxLength={2048} required /></label>
        <p className="muted">Use a Zoom, Google Meet, or Microsoft Teams join link.</p>
      </>}
    </AuthForm>
  </section>;
}

function CourseLectureVideos({ course, scope }: { course: string; scope: Scope }) {
  const base = `/${scope}/courses/${course}`;
  const after = new URLSearchParams(location.search).get('after') ?? '0';
  const [selected, setSelected] = useState<Lesson>();
  return <>
    <PageHeading title="Live lecture videos">
      <a className="button-outline" href={base}>Back to course</a>
      <a className="button-outline" href={`${base}/live`}>Live schedule</a>
    </PageHeading>
    <section className="workspace-panel">
      <Load<Lesson[]> endpoint={`${base}/lecture-videos?after=${encodeURIComponent(after)}${scope === 'admin' ? '&manage=true' : ''}`}>{items => <>
        {items.length ? <ul className="lesson-card-list">{items.map(item => <li key={item.id}>
          {scope === 'admin' && item.status === 'PUBLISHED' && <button type="button"
            onClick={() => setSelected(item)}>Play {item.title}</button>}
          <a href={`${base}/lessons/${item.id}`}><strong>{item.title}</strong>
            {scope !== 'student' && <Pill>{item.status.toLowerCase()}</Pill>}</a>
        </li>)}</ul> : <p>No live lecture videos available.</p>}
        <Paging previous={after !== '0' ? `${base}/live?view=videos` : undefined}
          next={items.length === 50 ? `${base}/live?view=videos&after=${items.at(-1)!.id}` : undefined} />
      </>}</Load>
      {selected && <LessonPlayer key={selected.id} endpoint={`${base}/lecture-videos/${selected.id}`} lesson={selected} />}
    </section>
  </>;
}

type Recording = { id: number; title: string; status: string };

function LectureVideo({ course, lecture, teacher }: { course: string; lecture: Lecture; teacher: boolean }) {
  const base = `/${teacher ? 'teacher' : 'student'}/courses/${course}`;
  const endpoint = `${base}/live/${lecture.id}/recordings`;
  const [open, setOpen] = useState(false);
  const [draft, setDraft] = useState<number>();
  const [revision, setRevision] = useState(0);
  return <details className="lecture-video" onToggle={event => setOpen(event.currentTarget.open)}>
    <summary>{teacher ? 'Upload or manage lecture video' : 'Lecture video'}</summary>
    {open && <>
      {teacher && <AuthForm label="Upload lecture video" onSubmit={async fields => {
        const file = videoFile(fields);
        const id = draft ?? (await post<{ id: number }>(endpoint, { title: lecture.title })).id;
        setDraft(id);
        const lessonPath = `${base}/lessons/${id}`;
        await uploadCourseVideo(lessonPath, file);
        setDraft(undefined);
        setRevision(value => value + 1);
        return 'Video uploaded. Open it to publish after processing.';
      }}><VideoFileField required /></AuthForm>}
      <Load<Recording[]> key={revision} endpoint={endpoint} refreshMs={5000}>{items => items.length ? <ul className="lesson-card-list">
        {items.map(item => <li key={item.id}><a href={`${base}/lessons/${item.id}`}>
          <span aria-hidden="true">▶</span><div><strong>{item.title}</strong>
          {teacher && <Pill>{item.status.toLowerCase()}</Pill>}</div>
        </a></li>)}
      </ul> : <p>No lecture videos available.</p>}</Load>
      {draft && <a href={`${base}/lessons/${draft}`}>Open saved video draft</a>}
    </>}
  </details>;
}

export function LectureRecordings({ course, lecture, scope }: { course: string; lecture: string; scope: Scope }) {
  if (scope === 'admin') return <Load<Course> endpoint={`/admin/courses/${course}`}>
    {item => <ScopedRecordings course={course} lecture={lecture} scope={scope} readOnly={item.status === 'ARCHIVED'} />}
  </Load>;
  return <ScopedRecordings course={course} lecture={lecture} scope={scope} />;
}

function ScopedRecordings({ course, lecture, scope, readOnly = false }: {
  course: string; lecture: string; scope: Scope; readOnly?: boolean;
}) {
  const teacher = scope !== 'student';
  const base = `/${scope}/courses/${course}`;
  const endpoint = `${base}/live/${lecture}/recordings`;
  return <>
    <PageHeading title="Lecture recordings"><a href={`${base}/live`}>Back to lectures</a></PageHeading>
    <section className="workspace-panel edit-panel">
      {teacher && !readOnly && <AuthForm label="Prepare manual upload" onSubmit={async (fields) => {
        const result = await post<{ id: number }>(endpoint, { title: fields.get('title') });
        location.assign(`${base}/lessons/${result.id}`);
      }}><label>Recording title<input name="title" maxLength={160} required /></label></AuthForm>}
      <Load<Recording[]> endpoint={endpoint}>{(recordings) => !recordings.length ? <p>No recordings available.</p>
        : <ul>{recordings.map((item) => <li key={item.id}>
          <a href={`${base}/lessons/${item.id}`}>{item.title}</a>{' '}
          {teacher && <Pill>{item.status.toLowerCase()}</Pill>}
        </li>)}</ul>}</Load>
    </section>
  </>;
}

export function AttendancePage({ scope, course, lecture, importId }: {
  scope: Scope; course: string; lecture: string; importId?: string;
}) {
  if (scope === 'admin') return <Load<Course> endpoint={`/admin/courses/${course}`}>{item =>
    <LectureAttendance scope={scope} course={course} lecture={lecture} importId={importId}
      writable={item.status !== 'ARCHIVED'} />}</Load>;
  return <LectureAttendance scope={scope} course={course} lecture={lecture} importId={importId} writable={scope === 'teacher'} />;
}

function LectureAttendance({ scope, course, lecture, importId, writable }: {
  scope: Scope; course: string; lecture: string; importId?: string; writable: boolean;
}) {
  const base = `/${scope}/courses/${course}/live/${lecture}/attendance`;
  if (importId) return <Load<Preview> endpoint={`${base}/imports/${importId}`}>{(preview) =>
    <AttendanceReview base={base} starting={preview} writable={writable} />}</Load>;
  return <>
    <PageHeading title="Lecture attendance">
      <a className="button-outline" href={`/${scope}/courses/${course}/live?view=attendance`}>Back to lectures</a>
      {writable && <>
        <a className="workspace-button" href="#mark-attendance">Mark online</a>
        <a className="button-outline" href="#import-attendance">Import Excel</a>
      </>}
    </PageHeading>
    <Published endpoint={base} />
    {writable && <ManualAttendance base={base} />}
    {writable && <section id="import-attendance" className="workspace-panel edit-panel">
      <h2>Import attendance from Excel</h2>
      <p>Download the roster workbook and enter <strong>p</strong> for Present, <strong>a</strong> for Absent, or <strong>um</strong> for Unmarked.
        Every row starts as <strong>um</strong>. Upload the edited workbook and review the full status names before publishing.
        Publishing applies every included mark, including Unmarked. Rows not included keep their previous marks.</p>
      <p><a className="button-outline" href={`/api/v1${base}/template.xlsx`}>Download attendance workbook</a></p>
      <AuthForm label="Upload and review" onSubmit={async (fields) => {
        const review = await postForm<Preview>(`${base}/imports`, fields);
        location.assign(`${base}/imports/${review.id}`);
      }}>
        <label>XLSX file<input type="file" name="file" accept=".xlsx" required /></label>
      </AuthForm>
    </section>}
    {scope !== 'admin' && <Corrections endpoint={`${base}/corrections`} teacher={scope === 'teacher'} />}
  </>;
}

function ManualAttendance({ base }: { base: string }) {
  const params = new URLSearchParams(location.search);
  const query = params.get('q')?.slice(0, 160) ?? '';
  const after = params.get('after') ?? '0';
  const endpoint = `${base}/manual`;
  return <section id="mark-attendance" className="workspace-panel manual-attendance">
    <h2>Mark attendance online</h2>
    <p className="muted">Select changes, then review before publishing. Unchanged rows are not submitted.</p>
    <form className="catalog-filter" action={base} role="search">
      <label>Search attendance roster<input type="search" name="q" maxLength={160} defaultValue={query} /></label>
      <button type="submit">Search</button>
    </form>
    <Load<Mark[]> endpoint={`${endpoint}?${new URLSearchParams({ q: query, after })}`}>{marks => <>
      {!marks.length ? <p>No students match this search.</p> : <AuthForm label="Review selected marks" onSubmit={async fields => {
        const rows = marks.flatMap(mark => {
          const status = fields.get(String(mark.studentId));
          return status && status !== mark.status ? [{ studentId: mark.studentId, status }] : [];
        });
        if (!rows.length) throw new ApiError(400, 'Select at least one change to review.');
        const review = await post<Preview>(endpoint, { marks: rows });
        location.assign(`${base}/imports/${review.id}`);
      }}>
        <div className="table-scroll attendance-roster" tabIndex={0} role="region" aria-label="Students to mark"><table className="workspace-table">
          <thead><tr><th scope="col">Student</th><th scope="col">Email</th><th scope="col">Mark</th></tr></thead>
          <tbody>{marks.map(mark => <tr key={mark.studentId}><td>{mark.name}</td><td>{mark.email ?? '—'}</td><td>
            <select aria-label={`Mark for ${mark.name}${mark.email ? ` (${mark.email})` : ''}`} name={String(mark.studentId)} defaultValue={mark.status}>
              <option value="PRESENT">Present</option><option value="ABSENT">Absent</option><option value="UNMARKED">Unmarked</option>
            </select>
          </td></tr>)}</tbody>
        </table></div>
      </AuthForm>}
      <Paging previous={after !== '0' ? `${base}?${new URLSearchParams({ q: query })}` : undefined}
        next={marks.length === 50 ? `${base}?${new URLSearchParams({ q: query, after: String(marks.at(-1)!.studentId) })}` : undefined} />
    </>}</Load>
  </section>;
}
function Corrections({ endpoint, teacher }: { endpoint: string; teacher: boolean }) {
  return <section className="workspace-panel edit-panel">
    <h2>Attendance corrections</h2>
    {!teacher && <AuthForm label="Request correction" onSubmit={async (fields) => {
      await post(endpoint,{ status: fields.get('status'),reason: fields.get('reason') });
      location.reload();
    }}>
      <label>Requested status<select name="status">
        <option value="PRESENT">Present</option><option value="ABSENT">Absent</option>
        <option value="UNMARKED">Unmarked</option>
      </select></label>
      <label>Reason<textarea name="reason" required maxLength={1000} /></label>
    </AuthForm>}
    <Load<Correction[]> endpoint={endpoint}>{(items) => !items.length ? <p>No correction requests.</p>
      : items.map((item) => <article key={item.id}>
        <h3>{teacher ? item.studentName : 'Your request'} · {item.previous.toLowerCase()} → {item.requested.toLowerCase()}</h3>
        <p>{item.reason}</p><Pill>{item.state.toLowerCase()}</Pill>
        {item.reviewerNote && <p>{item.reviewerNote}</p>}
        {teacher && item.state === 'PENDING' && <AuthForm label="Record decision" onSubmit={async (fields) => {
          await post(`${endpoint}/${item.id}/decision`,{ approved: fields.get('decision') === 'approve',note: fields.get('note') });
          location.reload();
        }}>
          <label>Decision<select name="decision"><option value="reject">Reject</option><option value="approve">Approve</option></select></label>
          <label>Reviewer note<textarea name="note" required maxLength={1000} /></label>
        </AuthForm>}
      </article>)}</Load>
  </section>;
}

function Published({ endpoint }: { endpoint: string }) {
  const [marks, setMarks] = useState<Mark[]>();
  const [error, setError] = useState('');
  useEffect(() => {
    let running = true;
    let timer: ReturnType<typeof setTimeout>;
    let inFlight = false;
    const events = new EventSource(`/api/v1${endpoint}/events`);
    async function refresh() {
      if (inFlight || !running) return;
      inFlight = true;
      clearTimeout(timer);
      try {
        const data = await get<Mark[]>(endpoint);
        if (!running) return;
        setMarks(data);
        setError('');
      } catch (failure) {
        if (!running) return;
        setMarks(undefined);
        setError(failure instanceof ApiError ? failure.message : 'Attendance could not be loaded.');
        if (failure instanceof ApiError && [401, 403, 404].includes(failure.status)) {
          events.close();
          return;
        }
      } finally {
        inFlight = false;
      }
      if (running) timer = setTimeout(() => void refresh(), 5000);
    }
    events.addEventListener('attendance-published', () => void refresh());
    events.onopen = () => void refresh();
    void refresh();
    return () => { running = false; clearTimeout(timer); events.close(); };
  }, [endpoint]);
  const showEmail = marks?.some(item => item.email);
  return <section className="workspace-panel table-scroll">
    <h2>Published attendance</h2>
    {error ? <p role="alert">{error}</p> : !marks ? <p role="status">Loading attendance…</p>
      : !marks.length ? <p>No attendance records to show.</p>
        : <><AttendanceChart marks={marks} />
        <div className="table-scroll attendance-roster" tabIndex={0} role="region" aria-label="Published student marks">
        <table className="workspace-table"><thead><tr><th scope="col">Student</th>
          {showEmail && <th scope="col">Email</th>}<th scope="col">Status</th></tr></thead>
          <tbody>{marks.map((mark) => <tr key={mark.studentId}><td>{mark.name}</td>
            {showEmail && <td>{mark.email ?? '—'}</td>}<td>{mark.status.toLowerCase()}</td></tr>)}</tbody>
        </table></div></>}
  </section>;
}

function AttendanceChart({ marks }: { marks: Mark[] }) {
  const total = marks.length;
  const present = marks.filter(mark => mark.status === 'PRESENT').length;
  const absent = marks.filter(mark => mark.status === 'ABSENT').length;
  const unmarked = marks.filter(mark => mark.status === 'UNMARKED').length;
  const presentEnd = present / total * 100;
  const absentEnd = (present + absent) / total * 100;
  return <figure className="attendance-chart" aria-label="Attendance breakdown">
    <div className="attendance-ring" style={{
      background: `conic-gradient(var(--present) 0 ${presentEnd}%, var(--absent) ${presentEnd}% ${absentEnd}%, var(--unmarked) ${absentEnd}% 100%)`,
    }}>
      <div className="attendance-ring-center"><strong>{total}</strong><span>{total === 1 ? 'student' : 'students'}</span></div>
    </div>
    <dl className="attendance-legend">{([
      ['Present', present], ['Absent', absent], ['Unmarked', unmarked],
    ] as const).map(([label, count]) => <div key={label} data-status={label.toLowerCase()}>
      <dt>{label}</dt>
      <dd><strong>{count}</strong><span>{Math.round(count / total * 100)}%</span></dd>
    </div>)}</dl>
  </figure>;
}

function AttendanceReview({ base, starting, writable }: { base: string; starting: Preview; writable: boolean }) {
  const [review, setReview] = useState(starting);
  const endpoint = `${base}/imports/${review.id}`;
  const unresolved = review.rows.some((r) => r.resolution === 'UNRESOLVED');
  return <>
    <PageHeading title={review.state === 'PUBLISHED' ? 'Attendance published' : 'Review attendance changes'}>
      <a className="button-outline" href={base}>Back to attendance</a>
    </PageHeading>
    <section className="workspace-panel table-scroll">
      <table className="workspace-table"><thead><tr><th>Row</th><th>Student email</th><th>Previous</th>
        <th>Proposed</th><th>Resolution</th><th>Action</th></tr></thead>
        <tbody>{review.rows.map((row) => <tr key={row.row}>
          <td>{row.row}</td><td>{row.identifier.includes('@') ? row.identifier : '—'}</td><td>{row.previous ?? 'Unmarked'}</td>
          <td>{row.proposed ?? '—'}</td><td>{row.resolution === 'UNRESOLVED' ? row.issue : row.resolution}</td>
          <td>{writable && review.state === 'REVIEW' && row.resolution !== 'EXCLUDED' && <AuthForm label="Exclude"
            onSubmit={async () => {
              setReview(await put<Preview>(`${endpoint}/rows/${row.row}/exclude`, { version: review.version }));
            }} />}</td>
        </tr>)}</tbody>
      </table>
      {writable && review.state === 'REVIEW' && (unresolved ? <p role="status">Exclude flagged rows or return to attendance and correct them.</p>
        : <AuthForm label="Publish attendance" onSubmit={async () => {
          setReview(await post<Preview>(`${endpoint}/publish`, { version: review.version }));
        }} />)}
    </section>
  </>;
}
