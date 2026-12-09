import { useEffect, useState } from 'react';
import { AuthForm } from '../identity/AuthForm';
import { ApiError, get, post, postForm, put } from '../identity/api';
import { Load, PageHeading, Pill } from './course-ui';

type Quiz = { id: number; title: string; durationMinutes: number; maxAttempts: number; opensAt: string;
  closesAt: string; published: boolean; version: number };
type Question = { prompt: string; options: string[]; correct: number };
type QuizEditorData = { quiz: Quiz; questions: Question[] };
type Attempt = { id: number; deadline: string; submitted: boolean; score: number | null; total: number;
  questions: { prompt: string; options: string[] }[]; answers: Record<number, number> };
type Assignment = { id: number; title: string; instructions: string; dueAt: string; maxMarks: number;
  allowResubmission: boolean; published: boolean };
type Submission = { id: number; studentId: number; number: number; submittedAt: string;
  marks: number | null; feedback: string | null; released: boolean };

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

export function Assessments({ course, teacher }: { course: string; teacher: boolean }) {
  const base = `/${teacher ? 'teacher' : 'student'}/courses/${course}`;
  return <>
    <PageHeading title="Course assessments"><a className="button-outline" href={base}>Back to course</a></PageHeading>
    {!teacher && <Load<{ lessons: number; completed: number }> endpoint={`${base}/progress`}>{(stats) =>
      <section className="workspace-panel"><h2>Lesson progress</h2>
        <p>{stats.completed} of {stats.lessons} published lessons completed.</p></section>}</Load>}
    <section className="workspace-panel">
      <header className="panel-heading"><h2>Quizzes</h2>
        {teacher && <a href={`${base}/quizzes/new`}>Create quiz</a>}</header>
      <Load<Quiz[]> endpoint={`${base}/quizzes`}>{(items) => !items.length ? <p>No quizzes yet.</p>
        : <ul>{items.map((item) => <li key={item.id}>
          <strong>{item.title}</strong> · {item.durationMinutes} min · closes {new Date(item.closesAt).toLocaleString()}
          {teacher ? <> · <Pill>{item.published ? 'Published' : 'Draft'}</Pill>{' '}
            <a href={`${base}/quizzes/${item.id}`}>{item.published ? 'View quiz' : 'Edit quiz'}</a></>
            : <AuthForm label="Start or resume quiz" onSubmit={async () => {
              const attempt = await post<Attempt>(`${base}/quizzes/${item.id}/attempts`);
              location.assign(`${base}/attempts/${attempt.id}`);
            }} />}
        </li>)}</ul>}</Load>
    </section>
    <section className="workspace-panel">
      <h2>Assignments</h2>
      {teacher && <details><summary>Create assignment</summary>
        <AuthForm label="Save assignment draft" onSubmit={async (f) => {
          await post(`${base}/assignments`, { title: f.get('title'), instructions: f.get('instructions'),
            dueAt: date(f, 'due'), maxMarks: Number(f.get('marks')), allowResubmission: f.has('resubmit') });
          location.reload();
        }}>
          <label>Title<input name="title" maxLength={160} required /></label>
          <label>Instructions<textarea name="instructions" maxLength={8000} required /></label>
          <label>Deadline (local time)<input type="datetime-local" name="due" required /></label>
          <label>Maximum marks<input name="marks" type="number" min={1} max={1000} defaultValue={100} required /></label>
          <label className="checkbox"><input name="resubmit" type="checkbox" />Allow resubmission before the deadline</label>
        </AuthForm>
      </details>}
      <Load<Assignment[]> endpoint={`${base}/assignments`}>{(items) => !items.length ? <p>No assignments yet.</p>
        : items.map((item) => <AssignmentCard key={item.id} item={item} endpoint={`${base}/assignments/${item.id}`}
          teacher={teacher} />)}</Load>
    </section>
  </>;
}

export function QuizEditor({ course, id }: { course: string; id: string }) {
  const path = `/teacher/courses/${course}`;
  if (id === 'new') return <QuizFields path={path} />;
  return <Load<QuizEditorData> endpoint={`${path}/quizzes/${id}`}>{(data) =>
    <QuizFields path={path} data={data} />}</Load>;
}

function QuizFields({ path, data }: { path: string; data?: QuizEditorData }) {
  const quiz = data?.quiz;
  const [questions, setQuestions] = useState<Question[]>(data?.questions ?? [{ prompt: '', options: ['', ''], correct: 0 }]);
  const base = `${path}/quizzes`;
  function update(index: number, updated: Question) {
    setQuestions((items) => items.map((item, number) => number === index ? updated : item));
  }
  return <>
    <PageHeading title={quiz?.published ? quiz.title : quiz ? 'Edit quiz' : 'Create quiz'}>
      <a href={`${path}/assessments`}>Back to assessments</a>
    </PageHeading>
    <section className="workspace-panel edit-panel">
      {quiz?.published ? <><p>Published quizzes are immutable.</p>
        <ol>{questions.map((question, index) => <li key={index}>{question.prompt}
          <p>Correct answer: {question.options[question.correct]}</p></li>)}</ol></> :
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
            setQuestions((items) => [...items, { prompt: '', options: ['', ''], correct: 0 }])}>Add question</button>}
        </AuthForm>}
      {quiz && !quiz.published && <AuthForm label="Publish saved draft" onSubmit={async () => {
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

function AssignmentCard({ item, endpoint, teacher }: { item: Assignment; endpoint: string; teacher: boolean }) {
  return <article className="workspace-panel">
    <h3>{item.title}</h3><p className="course-description">{item.instructions}</p>
    <p>Due {new Date(item.dueAt).toLocaleString()} · {item.maxMarks} marks</p>
    {!item.published && teacher ? <AuthForm label="Publish assignment" onSubmit={async () => {
      await post(`${endpoint}/publish`);
      location.reload();
    }} /> : <>
      {!teacher && <AuthForm label="Submit PDF" onSubmit={async (fields) => {
        await postForm(`${endpoint}/submissions`, fields);
        location.reload();
      }}><label>PDF file (up to 2 MiB)<input type="file" name="file" accept=".pdf" required /></label></AuthForm>}
      <details><summary>{teacher ? 'Review submissions' : 'My submissions and feedback'}</summary>
        <Load<Submission[]> endpoint={`${endpoint}/submissions`}>{(rows) => !rows.length ? <p>No submissions.</p>
          : rows.map((row) => <SubmissionRow key={row.id} row={row} endpoint={`${endpoint}/submissions/${row.id}`}
            teacher={teacher} maxMarks={item.maxMarks} />)}</Load>
      </details>
    </>}
  </article>;
}

function SubmissionRow({ row, endpoint, teacher, maxMarks }: {
  row: Submission; endpoint: string; teacher: boolean; maxMarks: number;
}) {
  const [link, setLink] = useState<string>();
  return <section className="workspace-panel edit-panel">
    <h4>{teacher ? `Student ${row.studentId} · ` : ''}Version {row.number}</h4>
    <p>{row.released ? `Released: ${row.marks} / ${maxMarks}` : 'Feedback not released'}</p>
    {row.released && row.feedback && <p>{row.feedback}</p>}
    <AuthForm label="Request download" onSubmit={async () => {
      setLink((await get<{ url: string }>(`${endpoint}/download`)).url);
    }} />
    {link && <p><a href={link} rel="noreferrer">Download private PDF</a></p>}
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
