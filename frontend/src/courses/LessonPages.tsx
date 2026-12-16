import { useEffect, useRef, useState } from 'react';
import { AuthForm } from '../identity/AuthForm';
import { ApiError, get, post, put, remove } from '../identity/api';
import { Cover, CourseCards, Load, PageHeading, Pill, Paging } from './course-ui';
import type { Course } from './course-ui';

export type Lesson = { id: number; courseId: number; title: string; description: string; version: number;
  kind: 'LESSON' | 'RECORDING';
  status: 'DRAFT' | 'UPLOADING' | 'QUEUED' | 'PROCESSING' | 'READY' | 'PUBLISHED' | 'FAILED';
  failure: string | null; seconds: number; completed: boolean };

type Playback = { url: string; posterUrl: string | null };
const privateVideoControls = {
  controlsList: 'nodownload',
  playsInline: true,
  onContextMenu: (event: React.MouseEvent<HTMLVideoElement>) => event.preventDefault(),
};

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

type LessonScope = 'admin' | 'teacher' | 'student';

export function LessonList({ course, scope, readOnly = false }: { course: number; scope: LessonScope; readOnly?: boolean }) {
  const teacher = scope !== 'student';
  const base = `/${scope}/courses/${course}`;
  const after = new URLSearchParams(location.search).get('lessonAfter') ?? '0';
  return <>
    <header className="panel-heading"><h2>Course lessons</h2>
      {teacher && !readOnly && <a className="button-outline" href={`${base}/lessons/new`}>Add lesson</a>}
    </header>
    <Load<Lesson[]> endpoint={`${base}/lessons?after=${encodeURIComponent(after)}`}>{(items) => <>
      {items.length ? <ul className="lesson-card-list">{items.map((lesson, index) => <li key={lesson.id}>
        <a href={`${base}/lessons/${lesson.id}`}><span className="lesson-choice-number" aria-hidden="true">{after === '0' ? index + 1 : '▶'}</span>
          <div><strong>{lesson.title}</strong><Pill tone={lesson.completed ? 'positive' : ''}>
            {teacher ? titleByState[lesson.status] : lesson.completed ? 'Completed' : 'Published'}
          </Pill></div>
        </a>
      </li>)}</ul> : <p>No lessons are available yet.</p>}
      <Paging previous={after === '0' ? undefined : base}
        next={items.length === 50 ? `${base}?lessonAfter=${items.at(-1)!.id}` : undefined} />
    </>}</Load>
  </>;
}

export function StudentCourseViewer({ course }: { course: Course }) {
  const path = `/student/courses/${course.id}`;
  const after = new URLSearchParams(location.search).get('lessonAfter') ?? '0';
  return <Load<Lesson[]> endpoint={`${path}/lessons?after=${encodeURIComponent(after)}`}>
    {(lessons) => <CoursePlaylist course={course} path={path} after={after} initialLessons={lessons} />}
  </Load>;
}

function CoursePlaylist({ course, path, after, initialLessons }: {
  course: Course; path: string; after: string; initialLessons: Lesson[];
}) {
  const [lessons, setLessons] = useState(initialLessons);
  const [activeId, setActiveId] = useState<number>();
  const [playback, setPlayback] = useState<Playback>();
  const [loading, setLoading] = useState(false);
  const [message, setMessage] = useState('');
  const video = useRef<HTMLVideoElement>(null);
  const playlistHeading = useRef<HTMLHeadingElement>(null);
  const request = useRef(0);
  const active = lessons.find((lesson) => lesson.id === activeId);

  useEffect(() => {
    if (location.hash === '#lesson-playlist-heading') playlistHeading.current?.focus();
  }, []);

  async function save(lesson: Lesson, completed: boolean, seconds: number) {
    try {
      const result = await put<Lesson>(`${path}/lessons/${lesson.id}/progress`,
        { completed, seconds: Math.floor(seconds) });
      setLessons((items) => items.map((item) => item.id === lesson.id
        ? { ...item, seconds: result.seconds, completed: item.completed || result.completed } : item));
    } catch {
      setMessage('Could not save lesson progress.');
    }
  }

  async function play(element: HTMLVideoElement, version: number) {
    try {
      await element.play();
    } catch (error) {
      if (request.current === version && error instanceof DOMException && error.name === 'NotAllowedError') {
        setMessage('Press Play in the video player to start.');
      }
    }
  }

  function isCurrentSource(element: HTMLVideoElement) {
    return playback && element.currentSrc === new URL(playback.url, location.href).href;
  }

  async function select(lesson: Lesson) {
    const player = video.current;
    if (window.matchMedia('(max-width: 840px)').matches) player?.scrollIntoView({ block: 'nearest' });
    if (active?.id === lesson.id && playback && player) {
      void play(player, request.current);
      return;
    }
    if (active && player && !player.paused && isCurrentSource(player)) {
      void save(active, false, player.currentTime);
    }
    const version = ++request.current;
    setActiveId(lesson.id);
    setPlayback(undefined);
    setLoading(true);
    setMessage('');
    try {
      const grant = await get<Playback>(`${path}/lessons/${lesson.id}/playback`);
      if (request.current === version) setPlayback(grant);
    } catch {
      if (request.current === version) setMessage('Could not open this lesson. Try again.');
    } finally {
      if (request.current === version) setLoading(false);
    }
  }

  return <div className="lesson-viewer">
    <div className="lesson-viewer-main">
      <section className="workspace-panel lesson-theater" aria-label="Lesson player">
        <div className="lesson-stage">
          <video ref={video} {...privateVideoControls} controls={!!playback} preload={playback ? 'auto' : 'none'}
            aria-label={active?.title ?? 'Course lesson player'} src={playback?.url} poster={playback?.posterUrl ?? undefined}
            onLoadedMetadata={(event) => {
              const element = event.currentTarget;
              if (!active || !isCurrentSource(element)) return;
              if (active.seconds > 0 && active.seconds < element.duration) element.currentTime = active.seconds;
              void play(element, request.current);
            }}
            onPlay={() => setMessage('')}
            onPause={(event) => {
              if (active && !event.currentTarget.ended && isCurrentSource(event.currentTarget)) {
                void save(active, false, event.currentTarget.currentTime);
              }
            }}
            onEnded={(event) => {
              if (active && isCurrentSource(event.currentTarget)) void save(active, true, event.currentTarget.currentTime);
            }}
            onError={(event) => {
              if (!playback || event.currentTarget.src !== new URL(playback.url, location.href).href) return;
              setPlayback(undefined);
              setMessage('Playback did not load. Request a new link to try again.');
            }} />
          {!playback && <div className="lesson-stage-placeholder">
            <Cover course={course} />
            <div>
              <p role="status">{loading ? 'Opening lesson…' : message || (lessons.length
                ? 'Choose a lesson to start watching' : 'No published lessons yet')}</p>
              {!loading && message && active && <button type="button" onClick={() => void select(active)}>Try again</button>}
            </div>
          </div>}
        </div>
        {active && <div className="lesson-current">
          <div><h2>{active.title}</h2>{active.description && <p className="course-description">{active.description}</p>}</div>
          {active.completed ? <Pill tone="positive">Completed</Pill> : <button type="button"
            onClick={() => void save(active, true, video.current && isCurrentSource(video.current)
              ? video.current.currentTime : active.seconds)}>Mark complete</button>}
          {playback && message && <p role="status">{message}</p>}
        </div>}
      </section>
      <section className="workspace-panel lesson-overview">
        <h2>Course overview</h2>
        <p className="course-description">{course.description}</p>
        <Pill tone="positive">Enrolled</Pill>
      </section>
    </div>
    <section className="workspace-panel lesson-playlist" aria-labelledby="lesson-playlist-heading">
      <h2 id="lesson-playlist-heading" ref={playlistHeading} tabIndex={-1}>Course lessons</h2>
      {lessons.length > 0 && <ol>{lessons.map((lesson, index) => <li key={lesson.id}>
        <button type="button" className="lesson-choice" aria-current={activeId === lesson.id ? 'true' : undefined}
          onClick={() => void select(lesson)}>
          <span className="lesson-choice-number" aria-hidden="true">{after === '0' ? index + 1 : '▶'}</span>
          <span>{lesson.title}<small>{activeId === lesson.id ? 'Selected' : lesson.completed ? 'Completed' : 'Video lesson'}</small></span>
        </button>
      </li>)}</ol>}
      <Paging previous={after === '0' ? undefined : path}
        next={lessons.length === 50 ? `${path}?lessonAfter=${lessons.at(-1)!.id}` : undefined} />
    </section>
  </div>;
}

export function LessonRoute({ course, id, scope }: { course: string; id: string; scope: LessonScope }) {
  if (scope === 'admin') return <Load<Course> endpoint={`/admin/courses/${course}`}>
    {item => <ScopedLessonRoute course={course} id={id} scope={scope} readOnly={item.status === 'ARCHIVED'} />}
  </Load>;
  return <ScopedLessonRoute course={course} id={id} scope={scope} />;
}

function ScopedLessonRoute({ course, id, scope, readOnly = false }: {
  course: string; id: string; scope: LessonScope; readOnly?: boolean;
}) {
  const teacher = scope !== 'student';
  const coursePath = `/${scope}/courses/${course}`;
  const lessonPath = `${coursePath}/lessons`;
  if (id === 'new' && readOnly) return <PageHeading title="Restore the course before adding content" />;
  if (id === 'new' && teacher) return <>
    <PageHeading title="Create video lesson" />
    <section className="workspace-panel edit-panel">
      <CreateLesson endpoint={lessonPath} />
      <a href={coursePath}>Back to course</a>
    </section>
  </>;
  return <Load<Lesson> endpoint={`${lessonPath}/${id}`}>{(lesson) => <LessonDetail lesson={lesson}
    endpoint={`${lessonPath}/${id}`} coursePath={coursePath} scope={scope} readOnly={readOnly} />}</Load>;
}

function CreateLesson({ endpoint }: { endpoint: string }) {
  const [draft, setDraft] = useState<Lesson>();
  return <>
    <AuthForm label="Save draft" onSubmit={async fields => {
      const file = videoFile(fields, false);
      const input = { title: fields.get('title'), description: fields.get('description') };
      const lesson = draft ? await put<Lesson>(`${endpoint}/${draft.id}`, { ...input, version: draft.version })
        : await post<Lesson>(endpoint, input);
      setDraft(lesson);
      if (file) await uploadCourseVideo(`${endpoint}/${lesson.id}`, file);
      location.assign(`${endpoint}/${lesson.id}`);
    }}>
      <label>Lesson title<input name="title" maxLength={160} required /></label>
      <label>Description<textarea name="description" rows={4} maxLength={4000} /></label>
      <VideoFileField />
      <p className="muted">Choose a video to upload while saving, or leave it blank to save a draft.</p>
    </AuthForm>
    {draft && <p><a href={`${endpoint}/${draft.id}`}>Open saved draft</a></p>}
  </>;
}

function LessonFields({ lesson, onSave }: { lesson: Lesson; onSave: (input: object) => Promise<void> }) {
  return <AuthForm label="Save changes" onSubmit={async (fields) => {
    await onSave({ title: fields.get('title'), description: fields.get('description') });
  }}>
    <label>Lesson title<input name="title" defaultValue={lesson.title} maxLength={160} required /></label>
    <label>Description<textarea name="description" rows={4} defaultValue={lesson.description} maxLength={4000} /></label>
  </AuthForm>;
}

function LessonDetail({ lesson: initialLesson, endpoint, coursePath, scope, readOnly }: {
  lesson: Lesson; endpoint: string; coursePath: string; scope: LessonScope; readOnly: boolean;
}) {
  const teacher = scope !== 'student';
  const name = initialLesson.kind === 'RECORDING' ? 'recording' : 'lesson';
  const [lesson, setLesson] = useState(initialLesson);
  const processing = ['QUEUED', 'PROCESSING'].includes(lesson.status);
  return <>
    <PageHeading title={lesson.title} description={lesson.description}>
      <a className="button-outline" href={coursePath}>Back to course</a>
    </PageHeading>
    {!teacher ? <LessonPlayer endpoint={endpoint} lesson={lesson} student /> :
      <div className="dashboard-grid teacher-lesson-grid">
        <section className="workspace-panel edit-panel">
          <header className="panel-heading">
            <h2>Lesson video</h2>
            <span role="status"><Pill tone={lesson.status === 'PUBLISHED' ? 'positive' : ''}>
              {titleByState[lesson.status]}
            </Pill></span>
          </header>
          {processing && <><p>The lesson remains hidden until processing finishes and you publish it.</p>
            <button type="button" onClick={() => location.reload()}>Refresh status</button></>}
          {lesson.status === 'FAILED' && <p role="alert">The video could not be processed. Upload a supported file to retry.</p>}
          {!readOnly && !processing && !['READY', 'PUBLISHED'].includes(lesson.status)
            && <VideoUpload endpoint={endpoint} />}
          {!readOnly && lesson.status === 'READY' && <AuthForm label="Publish lesson" onSubmit={async () => {
            setLesson(await post<Lesson>(`${endpoint}/publish`));
          }} />}
          {lesson.status === 'PUBLISHED' && <LessonPlayer endpoint={endpoint} lesson={lesson} autoPlay />}
        </section>
        {!readOnly && <section className="workspace-panel edit-panel">
          <h2>Edit {name}</h2>
          <LessonFields lesson={lesson} onSave={async (input) => {
            await put(endpoint, { ...input, version: lesson.version });
            location.reload();
          }} />
          {(name === 'lesson' || scope === 'admin') && <details className="lesson-delete">
            <summary>Delete {name}</summary>
            <p>This removes the {name} from the course and hides it from students. History is retained.</p>
            <AuthForm label={`Confirm delete ${name}`} onSubmit={async () => {
              if (scope === 'admin' && !confirm(`Delete this ${name}? Students will no longer be able to open it.`)) return;
              await remove(endpoint);
              location.assign(name === 'recording' ? coursePath + '/live?view=videos' : coursePath);
            }} />
          </details>}
        </section>}
      </div>}
  </>;
}

function VideoUpload({ endpoint }: { endpoint: string }) {
  return <AuthForm label="Upload video" onSubmit={async (fields) => {
    await uploadCourseVideo(endpoint, videoFile(fields));
    location.reload();
  }}>
    <VideoFileField required />
  </AuthForm>;
}

export function VideoFileField({ required = false }: { required?: boolean }) {
  return <label>Video file (MP4 or MOV, up to 250 MiB)
    <input type="file" name="video" accept="video/mp4,video/quicktime,.mp4,.mov" required={required} />
  </label>;
}

export function videoFile(fields: FormData): File;
export function videoFile(fields: FormData, required: false): File | null;
export function videoFile(fields: FormData, required = true) {
  const file = fields.get('video');
  if (!required && (!(file instanceof File) || !file.name)) return null;
  if (!(file instanceof File) || !file.size || file.size > 250 * 1024 * 1024 || !/\.(mp4|mov)$/i.test(file.name)) {
    throw new ApiError(400, 'Choose an MP4 or MOV file up to 250 MiB.');
  }
  return file;
}

export async function uploadCourseVideo(endpoint: string, file: File) {
  const contentType = /\.mov$/i.test(file.name) ? 'video/quicktime' : 'video/mp4';
  const grant = await post<{ id: number; url: string; contentType: string }>(`${endpoint}/uploads`, { contentType, size: file.size });
  const uploaded = await fetch(grant.url, { method: 'PUT', headers: { 'Content-Type': grant.contentType }, body: file });
  if (!uploaded.ok) throw new ApiError(uploaded.status, 'Upload failed. Try again with a new upload.');
  await post(`${endpoint}/uploads/${grant.id}/complete`);
}

export function LessonPlayer({ endpoint, lesson, student = false, autoPlay = false }: {
  endpoint: string; lesson: Lesson; student?: boolean; autoPlay?: boolean;
}) {
  const video = useRef<HTMLVideoElement>(null);
  const [session, setSession] = useState<Playback>();
  const [request, setRequest] = useState(autoPlay ? 1 : 0);
  const [loading, setLoading] = useState(autoPlay);
  const [message, setMessage] = useState('');
  const [complete, setComplete] = useState(lesson.completed);
  useEffect(() => {
    if (!request) return;
    let current = true;
    void get<Playback>(`${endpoint}/playback`).then((grant) => {
      if (current) setSession(grant);
    }).catch(() => {
      if (current) setMessage('Could not open video. Check your course access and try again.');
    }).finally(() => {
      if (current) setLoading(false);
    });
    return () => { current = false; };
  }, [endpoint, request]);

  function load() {
    setMessage('');
    setLoading(true);
    setRequest((value) => value + 1);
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
  return <div className={autoPlay ? 'teacher-inline-player' : 'workspace-panel'}>
    {!autoPlay && <h2>Private video</h2>}
    {loading ? <p role="status">Opening video…</p> : !session ?
      <button type="button" onClick={load}>{request ? 'Try playback again' : 'Load video'}</button> :
      <video ref={video} {...privateVideoControls} controls preload={autoPlay ? 'auto' : 'metadata'} src={session.url}
        poster={session.posterUrl ?? undefined} aria-label={lesson.title}
        style={{ width: '100%', maxHeight: '70vh' }}
        onLoadedMetadata={(event) => {
          const element = event.currentTarget;
          if (student && lesson.seconds < element.duration) element.currentTime = lesson.seconds;
          if (autoPlay) void element.play().catch(async (error: unknown) => {
            if (!(error instanceof DOMException) || error.name !== 'NotAllowedError') return;
            element.muted = true;
            try {
              await element.play();
              setMessage('Playing muted. Use the player to turn on sound.');
            } catch {
              element.muted = false;
              setMessage('Press Play in the video player to start.');
            }
          });
        }}
        onPause={(event) => { if (student) void save(false, event.currentTarget.currentTime); }}
        onEnded={(event) => { if (student) void save(true, event.currentTarget.currentTime); }}
        onError={() => { setSession(undefined); setMessage('Playback did not load. Request a new link and try again.'); }} />}
    {student && <p>{complete ? <Pill tone="positive">Completed</Pill> :
      <button type="button" onClick={() => void save(true, video.current?.currentTime ?? lesson.seconds)}>Mark complete</button>}</p>}
    <p role="status">{message}</p>
  </div>;
}
