import { useEffect, useState } from 'react';
import { AuthForm } from '../identity/AuthForm';
import { ApiError, get, post, postForm, put, putForm, remove } from '../identity/api';
import { Load, PageHeading, Pill } from './course-ui';
import type { Course } from './course-ui';
import { CourseProgressCharts } from './ProgressCharts';

type Quiz = { id: number; title: string; durationMinutes: number; maxAttempts: number; opensAt: string;
  closesAt: string; published: boolean; version: number };
type Question = { prompt: string; options: string[]; correct: number; points: number };
type QuizEditorData = { quiz: Quiz; questions: Question[] };
type Attempt = { id: number; deadline: string; submitted: boolean; score: number | null; total: number;
  questions: { prompt: string; options: string[] }[]; answers: Record<number, number> };
type Assignment = { id: number; title: string; instructions: string; dueAt: string; maxMarks: number;
  allowResubmission: boolean; published: boolean; kind: 'ASSIGNMENT' | 'QUIZ'; formUrl: string | null; hasAttachment: boolean };
type Submission = { id: number; studentId: number; studentName: string | null; studentEmail: string | null;
  number: number; submittedAt: string;
  marks: number | null; feedback: string | null; released: boolean; hasFile: boolean };
type Scope = 'student' | 'teacher' | 'admin';

function date(fields: FormData, key: string): string {
  const value = new Date(String(fields.get(key)));
  if (!Number.isFinite(value.getTime())) throw new ApiError(400, 'Choose valid dates and times.');
  return value.toISOString();
}

function localInput(value?: string): string | undefined {
  if (!value) return undefined;
  const timestamp = new Date(value);
  return new Date(timestamp.getTime() - timestamp.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
}

export function Assessments({ course, scope }: { course: string; scope: Scope }) {
  const base = `/${scope}/courses/${course}`;
  return <>
    <PageHeading title="Course assessments"><a className="button-outline" href={base}>Back to course</a></PageHeading>
    {scope === 'student' && <CourseProgressCharts course={course} />}
    {scope === 'admin' ? <Load<Course> endpoint={base}>{record => <Load<Assignment[]> endpoint={`${base}/assignments`}>
      {items => <AssessmentSections base={base} scope={scope} items={items} readOnly={record.status === 'ARCHIVED'} />}
    </Load>}</Load> : <Load<Assignment[]> endpoint={`${base}/assignments`}>
      {items => <AssessmentSections base={base} scope={scope} items={items} />}
    </Load>}
  </>;
}

function AssessmentSections({ base, scope, items, readOnly = false }: {
  base: string; scope: Scope; items: Assignment[]; readOnly?: boolean;
}) {
  const canAuthor = scope !== 'student' && !readOnly;
  const assignments = items.filter(item => item.kind !== 'QUIZ');
  const manualQuizzes = items.filter(item => item.kind === 'QUIZ');
  useEffect(() => {
    if (location.hash === '#assignments' || location.hash === '#quizzes') {
      document.getElementById(location.hash.slice(1))?.scrollIntoView();
    }
  }, []);
  return <>
    <section id="quizzes" className="workspace-panel">
      <header className="panel-heading"><h2>Quizzes</h2>
        {canAuthor && <a href={`${base}/quizzes/new`}>Write quiz</a>}</header>
      {canAuthor && <ManualDraft base={base} kind="QUIZ" />}
      <Load<Quiz[]> endpoint={`${base}/quizzes`}>{(quizzes) => !quizzes.length ? (!manualQuizzes.length && <p>No quizzes yet.</p>)
        : <ul>{quizzes.map((item) => <li key={item.id}>
          <strong>{item.title}</strong> · {item.durationMinutes} min · closes {new Date(item.closesAt).toLocaleString()}
          {scope !== 'student' ? <> · <Pill>{item.published ? 'Published' : 'Draft'}</Pill>{' '}
            <a href={`${base}/quizzes/${item.id}`}>{item.published ? 'View quiz' : 'Edit quiz'}</a></>
            : scope === 'student' && <AuthForm label="Start or resume quiz" onSubmit={async () => {
              const attempt = await post<Attempt>(`${base}/quizzes/${item.id}/attempts`);
              location.assign(`${base}/attempts/${attempt.id}`);
            }} />}
        </li>)}</ul>}</Load>
      {manualQuizzes.map(item => <AssignmentCard key={item.id} item={item} endpoint={`${base}/assignments/${item.id}`} scope={scope} readOnly={readOnly} />)}
    </section>
    <section id="assignments" className="workspace-panel">
      <h2>Assignments</h2>
      {canAuthor && <ManualDraft base={base} kind="ASSIGNMENT" />}
      {!assignments.length ? <p>No assignments yet.</p> : assignments.map(item => <AssignmentCard key={item.id}
        item={item} endpoint={`${base}/assignments/${item.id}`} scope={scope} readOnly={readOnly} />)}
    </section>
  </>;
}

function ManualDraft({ base, kind, item }: { base: string; kind: Assignment['kind']; item?: Assignment }) {
  const [forms, setForms] = useState(!!item?.formUrl);
  const endpoint = item ? `${base}/assignments/${item.id}` : `${base}/assignments`;
  const label = kind.toLowerCase();
  return <details><summary>{item ? `Edit ${label}` : kind === 'QUIZ' ? 'Upload quiz or use Google Forms' : 'Create assignment'}</summary>
        <AuthForm label={item ? 'Save changes' : `Save ${label} draft`} onSubmit={async (fields) => {
          const input = { title: fields.get('title'), instructions: fields.get('instructions'), kind,
            dueAt: date(fields, 'due'), maxMarks: Number(fields.get('marks')), allowResubmission: fields.has('resubmit'),
            formUrl: forms ? fields.get('formUrl') : null };
          const file = fields.get('file');
          if (file instanceof File && file.name) {
            const draft = new FormData();
            draft.set('draft', new Blob([JSON.stringify(input)], { type: 'application/json' }));
            draft.set('file', file);
            if (item) await putForm(endpoint, draft);
            else await postForm(endpoint, draft);
          } else if (item) await put(endpoint, input);
          else await post(endpoint, input);
          location.hash = kind === 'QUIZ' ? 'quizzes' : 'assignments';
          location.reload();
        }}>
          <label>Title<input name="title" maxLength={160} defaultValue={item?.title} required /></label>
          <label>Instructions<textarea name="instructions" maxLength={8000} defaultValue={item?.instructions} required /></label>
          <label>Deadline (local time)<input type="datetime-local" name="due" defaultValue={localInput(item?.dueAt)} required /></label>
          <label>Maximum marks<input name="marks" type="number" min={1} max={1000} defaultValue={item?.maxMarks ?? 100} required /></label>
          <label>Submission method<select value={forms ? 'forms' : 'pdf'} onChange={event => setForms(event.target.value === 'forms')}>
            <option value="pdf">Upload a PDF response</option><option value="forms">Google Forms</option>
          </select></label>
          {forms && <label>Google Forms responder link<input name="formUrl" type="url" maxLength={2048} defaultValue={item?.formUrl ?? ''} required /></label>}
          <label>Question or instruction PDF (optional, up to 2 MiB)<input type="file" name="file" accept=".pdf" /></label>
          <label className="checkbox"><input name="resubmit" type="checkbox" defaultChecked={item?.allowResubmission} />Allow resubmission before the deadline</label>
        </AuthForm>
      </details>;
}

export function QuizEditor({ course, id, scope = 'teacher' }: { course: string; id: string; scope?: 'teacher' | 'admin' }) {
  const path = `/${scope}/courses/${course}`;
  if (scope === 'admin') return <Load<Course> endpoint={path}>
    {item => <QuizRoute path={path} id={id} admin readOnly={item.status === 'ARCHIVED'} />}
  </Load>;
  return <QuizRoute path={path} id={id} />;
}

function QuizRoute({ path, id, admin = false, readOnly = false }: {
  path: string; id: string; admin?: boolean; readOnly?: boolean;
}) {
  if (id === 'new') return readOnly ? <PageHeading title="Restore the course before adding quizzes" />
    : <QuizFields path={path} />;
  return <Load<QuizEditorData> endpoint={`${path}/quizzes/${id}`}>{data =>
    <QuizFields path={path} data={data} admin={admin} readOnly={readOnly} />}</Load>;
}

function QuizFields({ path, data, admin, readOnly }: {
  path: string; data?: QuizEditorData; admin?: boolean; readOnly?: boolean;
}) {
  const quiz = data?.quiz;
  const [questions, setQuestions] = useState<Question[]>(data?.questions ?? [{ prompt: '', options: ['', ''], correct: 0, points: 1 }]);
  const base = `${path}/quizzes`;
  function update(index: number, updated: Question) {
    setQuestions((items) => items.map((item, number) => number === index ? updated : item));
  }
  return <>
    <PageHeading title={quiz?.published ? quiz.title : quiz ? 'Edit quiz' : 'Create quiz'}>
      <a href={`${path}/assessments`}>Back to assessments</a>
    </PageHeading>
    <section className="workspace-panel edit-panel">
      {quiz && (quiz.published || readOnly) ? <>
        <p>{quiz.published ? 'Published quiz questions and scoring are retained.' : 'Restore the course to edit this draft.'}</p>
        <ol>{questions.map((question, index) => <li key={index}>{question.prompt}
          <p>Correct answer: {question.options[question.correct]} · {question.points} points</p></li>)}</ol></> :
        <AuthForm label="Save draft" onSubmit={async (fields) => {
          const input = { title: fields.get('title'), durationMinutes: Number(fields.get('duration')),
            maxAttempts: Number(fields.get('attempts')), opensAt: date(fields, 'opens'), closesAt: date(fields, 'closes'),
            questions };
          const saved = quiz ? await put<Quiz>(`${base}/${quiz.id}`, { version: quiz.version, quiz: input })
            : await post<Quiz>(base, input);
          location.assign(`${base}/${saved.id}`);
        }}>
          <label>Title<input name="title" defaultValue={quiz?.title} maxLength={160} required /></label>
          <label>Opens (local time)<input name="opens" type="datetime-local" defaultValue={localInput(quiz?.opensAt)} required /></label>
          <label>Closes (local time)<input name="closes" type="datetime-local" defaultValue={localInput(quiz?.closesAt)} required /></label>
          <label>Duration in minutes<input name="duration" type="number" min={1} max={180}
            defaultValue={quiz?.durationMinutes ?? 20} required /></label>
          <label>Allowed attempts<input name="attempts" type="number" min={1} max={5}
            defaultValue={quiz?.maxAttempts ?? 1} required /></label>
          {questions.map((question, index) => <section className="workspace-panel" key={index}>
            <h3>Question {index + 1}</h3>
            <label>Prompt<input value={question.prompt} maxLength={500} required
              onChange={(event) => update(index, { ...question, prompt: event.target.value })} /></label>
            <label>Points<input type="number" value={question.points} min={1} max={100} required
              onChange={(event) => update(index, { ...question, points: Number(event.target.value) })} /></label>
            {question.options.map((option, slot) => <label key={slot}>Option {slot + 1}<input value={option}
              maxLength={240} required onChange={(event) => update(index, { ...question,
                options: question.options.map((text, i) => i === slot ? event.target.value : text) })} /></label>)}
            {question.options.length < 8 && <button type="button" onClick={() => update(index, {
              ...question, options: [...question.options, ''],
            })}>Add option</button>}
            <label>Correct option<select value={question.correct}
              onChange={(event) => update(index, { ...question, correct: Number(event.target.value) })}>
              {question.options.map((_, option) => <option key={option} value={option}>{option + 1}</option>)}
            </select></label>
            {questions.length > 1 && <button type="button" onClick={() =>
              setQuestions((items) => items.filter((_, position) => position !== index))}>Remove question</button>}
          </section>)}
          {questions.length < 50 && <button type="button" onClick={() =>
            setQuestions((items) => [...items, { prompt: '', options: ['', ''], correct: 0, points: 1 }])}>Add question</button>}
        </AuthForm>}
      {admin && !readOnly && quiz?.published && <AuthForm label="Save quiz title" onSubmit={async fields => {
        await put(`${base}/${quiz.id}/title`, { title: fields.get('title') });
        location.reload();
      }}><label>Quiz title<input name="title" maxLength={160} required defaultValue={quiz.title} /></label></AuthForm>}
      {admin && !readOnly && quiz && <AuthForm label="Delete quiz" onSubmit={async () => {
        if (!confirm('Delete this quiz? Existing attempts are kept in the database.')) return;
        await remove(`${base}/${quiz.id}`);
        location.assign(`${path}/assessments#quizzes`);
      }} />}
      {quiz && !quiz.published && !readOnly && <AuthForm label="Publish saved draft" onSubmit={async () => {
        if (!confirm('Publish the saved version? Unsaved edits will not be included.')) return;
        await post(`${base}/${quiz.id}/publish`);
        location.reload();
      }} />}
    </section>
  </>;
}

export function StudentAttempt({ course, id }: { course: string; id: string }) {
  const endpoint = `/student/courses/${course}/attempts/${id}`;
  return <Load<Attempt> endpoint={endpoint}>{(item) => <AttemptForm initial={item} endpoint={endpoint} course={course} />}</Load>;
}

function AttemptForm({ initial, endpoint, course }: { initial: Attempt; endpoint: string; course: string }) {
  const [item, setItem] = useState(initial);
  const [now, setNow] = useState(Date.now);
  const [saving, setSaving] = useState(false);
  const [message, setMessage] = useState('');
  useEffect(() => {
    if (item.submitted) return;
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, [item.submitted]);
  const seconds = Math.max(0, Math.ceil((Date.parse(item.deadline) - now) / 1000));
  async function save(question: number, option: number) {
    if (saving || item.submitted || seconds === 0) return;
    setSaving(true);
    try {
      setItem(await put<Attempt>(`${endpoint}/answers`, { question, option }));
      setMessage('Answer saved.');
    } catch {
      setMessage('Answer was not saved. Try again.');
    } finally {
      setSaving(false);
    }
  }
  return <>
    <PageHeading title={item.submitted ? 'Quiz result' : 'Quiz attempt'}>
      <a href={`/student/courses/${course}/assessments`}>Back to assessments</a>
    </PageHeading>
    <section className="workspace-panel edit-panel">
      {item.submitted ? <p role="status">Score: {item.score} / {item.total}</p> : <>
        <p>{seconds ? `Time remaining: ${Math.floor(seconds / 60)}m ${seconds % 60}s`
          : 'Time is up. Get your result below.'}</p>
        {item.questions.map((question, index) => <fieldset key={index} disabled={saving || seconds === 0}>
          <legend>{index + 1}. {question.prompt}</legend>
          {question.options.map((option, slot) => <label className="checkbox" key={slot}>
            <input type="radio" name={`question-${index}`} checked={item.answers[index] === slot}
              onChange={() => void save(index, slot)} />{option}
          </label>)}
        </fieldset>)}
        <p role="status">{message}</p>
        <AuthForm label={seconds ? 'Submit quiz' : 'Get result'} onSubmit={async () => {
          if (saving) throw new ApiError(409, 'Wait for the current answer to save.');
          setItem(await post<Attempt>(`${endpoint}/submit`));
        }} />
      </>}
    </section>
  </>;
}

function AssignmentCard({ item, endpoint, scope, readOnly }: {
  item: Assignment; endpoint: string; scope: Scope; readOnly?: boolean;
}) {
  const teacher = scope === 'teacher';
  const admin = scope === 'admin' && !readOnly;
  return <article className="workspace-panel">
    <h3>{item.title}</h3><p className="course-description">{item.instructions}</p>
    <p>Due {new Date(item.dueAt).toLocaleString()} · {item.maxMarks} marks</p>
    {item.hasAttachment && <PdfDownload endpoint={`${endpoint}/attachment`} label="Download question or instruction PDF" />}
    {item.formUrl && <p><a className="button-outline" href={item.formUrl} target="_blank" rel="noreferrer">Open Google Form</a></p>}
    {admin && <>
      <ManualDraft base={endpoint.split('/assignments/')[0]} kind={item.kind} item={item} />
      <AuthForm label={`Delete ${item.kind.toLowerCase()}`} onSubmit={async () => {
        if (!confirm('Remove this assessment? Historical submissions are retained.')) return;
        await remove(endpoint);
        location.reload();
      }} />
    </>}
    {!item.published && (teacher || admin) ? <AuthForm label={item.kind === 'QUIZ' ? 'Publish quiz' : 'Publish assignment'} onSubmit={async () => {
      await post(`${endpoint}/publish`);
      location.reload();
    }} /> : scope !== 'admin' && <>
      {scope === 'student' && (item.formUrl ? <AuthForm label="Confirm Google Form submission" onSubmit={async () => {
        await post(`${endpoint}/confirm-form`);
        location.reload();
      }}><p>Submit your answers in Google Forms first. Your teacher will verify the response before grading.</p>
        <label className="checkbox"><input type="checkbox" required />I submitted my response in Google Forms</label>
      </AuthForm> : <AuthForm label="Submit PDF" onSubmit={async (fields) => {
        await postForm(`${endpoint}/submissions`, fields);
        location.reload();
      }}><label>PDF file (up to 2 MiB)<input type="file" name="file" accept=".pdf" required /></label></AuthForm>)}
      <details><summary>{teacher ? 'Review submissions' : 'My submissions and feedback'}</summary>
        <Load<Submission[]> endpoint={`${endpoint}/submissions`}>{(rows) => !rows.length ? <p>No submissions.</p>
          : rows.map((row) => <SubmissionRow key={row.id} row={row} endpoint={`${endpoint}/submissions/${row.id}`}
            teacher={teacher} maxMarks={item.maxMarks} />)}</Load>
      </details>
    </>}
  </article>;
}

function PdfDownload({ endpoint, label }: { endpoint: string; label: string }) {
  const [link, setLink] = useState<string>();
  return <>
    <AuthForm label={label} onSubmit={async () => {
      setLink((await get<{ url: string }>(endpoint)).url);
    }} />
    {link && <p><a href={link} rel="noreferrer">Save private PDF</a></p>}
  </>;
}

function SubmissionRow({ row, endpoint, teacher, maxMarks }: {
  row: Submission; endpoint: string; teacher: boolean; maxMarks: number;
}) {
  return <section className="workspace-panel edit-panel">
    <h4>{teacher ? `${row.studentName ?? `Student ${row.studentId}`} · ` : ''}Version {row.number}</h4>
    {teacher && row.studentEmail && <p>{row.studentEmail}</p>}
    <p>{row.released ? `Released: ${row.marks} / ${maxMarks}` : 'Feedback not released'}</p>
    {row.released && row.feedback && <p>{row.feedback}</p>}
    {row.hasFile ? <PdfDownload label="Request download" endpoint={`${endpoint}/download`} />
      : <p>Google Forms submission reported by the student.{teacher && ' Verify the response in Forms before grading.'}</p>}
    {teacher && !row.released && <>
      <AuthForm label="Save grade draft" onSubmit={async (fields) => {
        await put(`${endpoint}/grade`, { marks: Number(fields.get('marks')), feedback: fields.get('feedback') });
        location.reload();
      }}>
        <label>Marks<input name="marks" type="number" min={0} max={maxMarks} defaultValue={row.marks ?? undefined} required /></label>
        <label>Feedback<textarea name="feedback" defaultValue={row.feedback ?? ''} maxLength={4000} /></label>
      </AuthForm>
      {row.marks !== null && <AuthForm label="Release grade" onSubmit={async () => {
        if (!confirm('Release this grade to the student?')) return;
        await post(`${endpoint}/release`);
        location.reload();
      }} />}
    </>}
  </section>;
}
