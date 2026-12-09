import { useRef, useState } from 'react';
import { AuthForm } from '../identity/AuthForm';
import { ApiError, get, post, put, remove } from '../identity/api';
import { CourseCards, Load, PageHeading, Pill, Paging } from './course-ui';
import type { Course } from './course-ui';

type Lesson = { id: number; courseId: number; title: string; description: string; version: number;
  kind: 'LESSON' | 'RECORDING';
  status: 'DRAFT' | 'UPLOADING' | 'QUEUED' | 'PROCESSING' | 'READY' | 'PUBLISHED' | 'FAILED';
  failure: string | null; seconds: number; completed: boolean };

const titleByState: Record<Lesson['status'], string> = {
  DRAFT: 'Draft', UPLOADING: 'Awaiting upload', QUEUED: 'Queued', PROCESSING: 'Processing',
  READY: 'Ready to publish', PUBLISHED: 'Published', FAILED: 'Processing failed',
};

export function TeacherVideos() {
  return <>
    <PageHeading title="Video lessons" description="Choose an assigned course to manage its lessons." />
    <Load<Course[]> endpoint="/teacher/courses">{(courses) => <CourseCards courses={courses} role="TEACHER" />}</Load>
  </>;
}

export function LessonList({ course, teacher }: { course: number; teacher: boolean }) {
  const base = `/${teacher ? 'teacher' : 'student'}/courses/${course}`;
  const after = new URLSearchParams(location.search).get('lessonAfter') ?? '0';
  return <>
    <header className="panel-heading"><h2>Course lessons</h2>
      {teacher && <a className="button-outline" href={`${base}/lessons/new`}>Add lesson</a>}
    </header>
    <Load<Lesson[]> endpoint={`${base}/lessons?after=${encodeURIComponent(after)}`}>{(items) => <>
      {items.length ? <ul>{items.map((lesson) => <li key={lesson.id}>
        <a href={`${base}/lessons/${lesson.id}`}>{lesson.title}</a>{' '}
        <Pill tone={lesson.completed ? 'positive' : ''}>
          {teacher ? titleByState[lesson.status] : lesson.completed ? 'Completed' : 'Published'}
        </Pill>
      </li>)}</ul> : <p>No lessons are available yet.</p>}
      <Paging previous={after === '0' ? undefined : base}
        next={items.length === 50 ? `${base}?lessonAfter=${items.at(-1)!.id}` : undefined} />
    </>}</Load>
  </>;
}

export function LessonRoute({ course, id, teacher }: { course: string; id: string; teacher: boolean }) {
  const coursePath = `/${teacher ? 'teacher' : 'student'}/courses/${course}`;
  const lessonPath = `${coursePath}/lessons`;
  if (id === 'new' && teacher) return <>
    <PageHeading title="Create video lesson" />
    <section className="workspace-panel edit-panel">
      <LessonFields onSave={async (input) => {
        const lesson = await post<Lesson>(lessonPath, input);
        location.assign(`${lessonPath}/${lesson.id}`);
      }} />
      <a href={coursePath}>Back to course</a>
    </section>
  </>;
  return <Load<Lesson> endpoint={`${lessonPath}/${id}`}>{(lesson) => <LessonDetail lesson={lesson}
    endpoint={`${lessonPath}/${id}`} coursePath={coursePath} teacher={teacher} />}</Load>;
}

function LessonFields({ lesson, onSave }: { lesson?: Lesson; onSave: (input: object) => Promise<void> }) {
  return <AuthForm label={lesson ? 'Save changes' : 'Save draft'} onSubmit={async (fields) => {
    await onSave({ title: fields.get('title'), description: fields.get('description') });
  }}>
    <label>Lesson title<input name="title" defaultValue={lesson?.title} maxLength={160} required /></label>
    <label>Description<textarea name="description" rows={4} defaultValue={lesson?.description} maxLength={4000} /></label>
  </AuthForm>;
}

function LessonDetail({ lesson, endpoint, coursePath, teacher }: {
  lesson: Lesson; endpoint: string; coursePath: string; teacher: boolean;
}) {
  const processing = ['QUEUED', 'PROCESSING'].includes(lesson.status);
  return <>
    <PageHeading title={lesson.title} description={lesson.description}>
      <a className="button-outline" href={coursePath}>Back to course</a>
    </PageHeading>
    {!teacher ? <LessonPlayer endpoint={endpoint} lesson={lesson} student={lesson.kind === 'LESSON'} /> :
      <div className="dashboard-grid">
        <section className="workspace-panel edit-panel">
          <h2>Edit lesson</h2>
          <LessonFields lesson={lesson} onSave={async (input) => {
            await put(endpoint, { ...input, version: lesson.version });
            location.reload();
          }} />
          {lesson.kind === 'LESSON' && <details className="lesson-delete">
            <summary>Delete lesson</summary>
            <p>This removes the lesson from the course and hides it from students. History is retained.</p>
            <AuthForm label="Confirm delete lesson" onSubmit={async () => {
              await remove(endpoint);
              location.assign(coursePath);
            }} />
          </details>}
        </section>
        <section className="workspace-panel edit-panel">
          <h2>Lesson video</h2>
          <p role="status"><Pill>{titleByState[lesson.status]}</Pill></p>
          {processing && <><p>The lesson remains hidden until processing finishes and you publish it.</p>
            <button type="button" onClick={() => location.reload()}>Refresh status</button></>}
          {lesson.status === 'FAILED' && <p role="alert">The video could not be processed. Upload a supported file to retry.</p>}
          {!processing && !['READY', 'PUBLISHED'].includes(lesson.status)
            && <VideoUpload endpoint={endpoint} />}
          {lesson.status === 'READY' && <AuthForm label="Publish lesson" onSubmit={async () => {
            await post(`${endpoint}/publish`);
            location.reload();
          }} />}
        </section>
        {['READY', 'PUBLISHED'].includes(lesson.status) && <LessonPlayer endpoint={endpoint} lesson={lesson} />}
      </div>}
  </>;
}

function VideoUpload({ endpoint }: { endpoint: string }) {
  return <AuthForm label="Upload video" onSubmit={async (fields) => {
    const file = fields.get('video');
    if (!(file instanceof File) || !file.size || file.size > 250 * 1024 * 1024) {
      throw new ApiError(400, 'Choose an MP4 or MOV file under 250 MiB.');
    }
    const type = file.type || (/\.mov$/i.test(file.name) ? 'video/quicktime' : 'video/mp4');
    const grant = await post<{ id: number; url: string; contentType: string }>(`${endpoint}/uploads`,
      { contentType: type, size: file.size });
    const uploaded = await fetch(grant.url, { method: 'PUT', headers: { 'Content-Type': grant.contentType }, body: file });
    if (!uploaded.ok) throw new ApiError(uploaded.status, 'Upload failed. Try again with a new upload.');
    await post(`${endpoint}/uploads/${grant.id}/complete`);
    location.reload();
  }}>
    <label>Video file<input type="file" name="video" accept="video/mp4,video/quicktime,.mp4,.mov" required /></label>
    <p>MP4 or MOV, up to 250 MiB.</p>
  </AuthForm>;
}

function LessonPlayer({ endpoint, lesson, student = false }: { endpoint: string; lesson: Lesson; student?: boolean }) {
  const video = useRef<HTMLVideoElement>(null);
  const [session, setSession] = useState<{ url: string; posterUrl: string | null }>();
  const [message, setMessage] = useState('');
  const [complete, setComplete] = useState(lesson.completed);
  async function load() {
    setMessage('Requesting playback…');
    try {
      setSession(await get<{ url: string; posterUrl: string | null }>(`${endpoint}/playback`));
      setMessage('');
    } catch {
      setMessage('Could not open video. Check your course access and try again.');
    }
  }
  async function save(mark: boolean, seconds: number) {
    try {
      const updated = await put<Lesson>(`${endpoint}/progress`, { seconds: Math.floor(seconds), completed: mark });
      if (updated.completed) setComplete(true);
      if (mark) setMessage('Lesson marked complete.');
    } catch {
      setMessage('Could not save progress. Try again.');
    }
  }
  return <section className="workspace-panel">
    <h2>Private video</h2>
    {!session ? <button type="button" onClick={() => void load()}>Load video</button> :
      <video ref={video} controls preload="metadata" src={session.url} poster={session.posterUrl ?? undefined} aria-label={lesson.title}
        style={{ width: '100%', maxHeight: '70vh' }}
        onLoadedMetadata={(event) => {
          if (student && lesson.seconds < event.currentTarget.duration) event.currentTarget.currentTime = lesson.seconds;
        }}
        onPause={(event) => { if (student) void save(false, event.currentTarget.currentTime); }}
        onEnded={(event) => { if (student) void save(true, event.currentTarget.currentTime); }}
        onError={() => { setSession(undefined); setMessage('Playback did not load. Request a new link and try again.'); }} />}
    {student && <p>{complete ? <Pill tone="positive">Completed</Pill> :
      <button type="button" onClick={() => void save(true, video.current?.currentTime ?? lesson.seconds)}>Mark complete</button>}</p>}
    <p role="status">{message}</p>
  </section>;
}
