import { useEffect, useRef, useState } from 'react';
import { AuthForm } from '../identity/AuthForm';
import { post } from '../identity/api';
import { CourseCards, Load, PageHeading, Paging } from './course-ui';
import type { Course } from './course-ui';
import { noticeUpdate, refreshNotificationBell } from './NotificationBell';
import inboxArtwork from '../assets/notification-inbox.png';

type Scope = 'student' | 'teacher';
type Thread = { id: number; title: string; body: string; author: string; createdAt: string };
type Reply = { id: number; body: string; author: string; createdAt: string };
type Message = { id: number; senderId: number; sender: string; body: string; createdAt: string };
type Person = { id: number; name: string };
type Notice = { id: number; label: string; courseTitle: string; detail: string | null;
  sender: string | null; preview: string | null; target: string; createdAt: string; read: boolean };
type Answer = { id: number; answer: string; provider: 'AI' | 'LOCAL';
  citations: { lessonId: number; title: string; path: string }[] };

const query = new URLSearchParams(location.search);
function cursor(name: string) {
  const value = query.get(name);
  return value && /^\d+$/.test(value) ? value : '0';
}

export function CommunityCourses({ scope, page }: { scope: Scope; page: 'messages' | 'discussions' | 'assistant' }) {
  const after = cursor('before');
  const heading = page === 'assistant' ? 'AI study assistant' : page === 'messages' ? 'Messages' : 'Course discussions';
  return <>
    <PageHeading title={heading} description={page === 'assistant'
      ? 'Ask a general question or choose a course for study help.' : 'Choose a course.'} />
    {page === 'assistant' && <AssistantForm />}
    <section className="workspace-panel">
      {page === 'assistant' && <h2>Course Q&amp;A and teacher help</h2>}
      <Load<Course[]> endpoint={`/${scope}/courses?before=${after}`}>{(courses) => <>
        <CourseCards courses={courses} link={(c) => `/${scope}/courses/${c.id}/${page}`} role={scope === 'teacher' ? 'TEACHER' : 'STUDENT'} />
        <Paging previous={after !== '0' ? `/${scope}/${page}` : undefined}
          next={courses.length === 24 ? `/${scope}/${page}?before=${courses.at(-1)!.id}` : undefined} />
      </>}</Load>
    </section>
  </>;
}

export function CourseForum({ scope, course, thread }: { scope: Scope; course: string; thread?: string }) {
  const path = `/${scope}/courses/${course}/discussions`;
  const before = cursor('before');
  if (thread) return <Load<{ thread: Thread; replies: Reply[] }> endpoint={`${path}/${thread}?before=${before}`}>{({ thread: item, replies }) => <>
    <PageHeading title={item.title}><a href={path}>Back to discussions</a></PageHeading>
    <section className="workspace-panel">
      <p className="muted">{item.author} · {new Date(item.createdAt).toLocaleString()}</p>
      <p className="course-description">{item.body}</p>
      <AuthForm label="Post reply" onSubmit={async (fields) => {
        await post(`${path}/${thread}/replies`, { body: fields.get('reply') });
        location.assign(`${path}/${thread}`);
      }}><label>Reply<textarea name="reply" maxLength={4000} required /></label></AuthForm>
      <details><summary>Report discussion</summary>
        <AuthForm label="Send report" onSubmit={async (fields) => {
          await post(`${path}/${thread}/report`, { reason: fields.get('reason') });
          return 'Report received.';
        }}><label>Reason<textarea name="reason" maxLength={1000} required /></label></AuthForm>
      </details>
      {scope === 'teacher' && <details><summary>Hide discussion from course</summary>
        <AuthForm label="Confirm hide" onSubmit={async (fields) => {
          await post(`${path}/${thread}/hide`, { reason: fields.get('reason') });
          location.assign(path);
        }}><label>Moderation reason<textarea name="reason" maxLength={1000} required /></label></AuthForm>
      </details>}
    </section>
    <section className="workspace-panel"><h2>Replies</h2>{replies.length ? <ul>{replies.map((reply) =>
      <li key={reply.id}><strong>{reply.author}</strong><p className="course-description">{reply.body}</p></li>)}</ul>
      : <p>No replies on this page.</p>}
    <Paging previous={before !== '0' ? `${path}/${thread}` : undefined}
      next={replies.length === 50 ? `${path}/${thread}?before=${replies.at(-1)!.id}` : undefined} /></section>
  </>}</Load>;
  return <>
    <PageHeading title="Course discussions" description="Posts and replies are visible to enrolled students and assigned teachers."><a href={`/${scope}/courses/${course}`}>Back to course</a></PageHeading>
    <section className="workspace-panel edit-panel"><h2>Start a discussion</h2>
      <AuthForm label="Post discussion" onSubmit={async (fields) => {
        const created = await post<{ id: number }>(path, { title: fields.get('title'), body: fields.get('body') });
        location.assign(`${path}/${created.id}`);
      }}>
        <label>Title<input name="title" maxLength={160} required /></label>
        <label>Message<textarea name="body" maxLength={4000} required /></label>
      </AuthForm>
    </section>
    <Load<Thread[]> endpoint={`${path}?before=${before}`}>{(threads) => <section className="workspace-panel">
      {!threads.length ? <p>No discussions on this page.</p> : <ul>{threads.map((item) =>
        <li key={item.id}><a href={`${path}/${item.id}`}>{item.title}</a> · {item.author}</li>)}</ul>}
      <Paging previous={before !== '0' ? path : undefined}
        next={threads.length === 30 ? `${path}?before=${threads.at(-1)!.id}` : undefined} />
    </section>}</Load>
  </>;
}

export function CourseMessages({ scope, course }: { scope: Scope; course: string }) {
  const base = `/${scope}/courses/${course}`;
  const path = `${base}/messages`;
  const peer = cursor('with');
  const [before, setBefore] = useState(() => cursor('before'));
  const after = cursor('after');
  const [draft, setDraft] = useState('');
  const latest = before === '0';
  return <>
    <PageHeading title="Course messages" description="Private conversations are visible only to the two participants."><a href={base}>Back to course</a></PageHeading>
    <div className="message-workspace">
    <section className="workspace-panel message-contacts"><h2>{scope === 'student' ? 'Assigned teachers' : 'Enrolled students'}</h2>
      <Load<Person[]> endpoint={`${base}/message-contacts?after=${after}`}>{(people) => <>
        {!people.length ? <p>No eligible contacts on this page.</p> : <ul className="contact-list">{people.map((person) => <li key={person.id}>
          <a href={`${path}?with=${person.id}`} aria-current={String(person.id) === peer ? 'page' : undefined}>{person.name}</a>
        </li>)}</ul>}
        <Paging previous={after !== '0' ? path : undefined}
          next={people.length === 50 ? `${path}?after=${people.at(-1)!.id}` : undefined} />
      </>}</Load>
    </section>
    {peer === '0' ? <section className="workspace-panel empty-panel">
      <h2>Choose a contact</h2><p>Select a name to open a private course conversation.</p>
    </section> : <Load<Message[]> endpoint={`${path}/${peer}?before=${before}`}
      refreshEvent={latest ? noticeUpdate : undefined} refreshMs={latest ? 5_000 : undefined}
      keepDataOnRefreshError>{(messages) =>
      <section className="workspace-panel message-conversation">
        <h2>Private conversation</h2>
        {query.get('from') !== 'notification' && before === '0' && messages.length > 0
          && <ConversationReceipt endpoint={`${path}/${peer}/read`} through={messages[0].id} />}
        <ConversationMessages messages={messages} peer={peer} latest={latest} />
        <Paging previous={before !== '0' ? `${path}?with=${peer}` : undefined}
          next={messages.length === 50 ? `${path}?with=${peer}&before=${messages.at(-1)!.id}` : undefined} />
        <AuthForm label="Send message" onSubmit={async (fields) => {
          await post(`${path}/${peer}`, { body: fields.get('message') });
          setDraft('');
          if (latest) window.dispatchEvent(new Event(noticeUpdate));
          else {
            history.replaceState(null, '', `${path}?with=${peer}`);
            setBefore('0');
          }
        }}><label>Message<textarea name="message" value={draft} onChange={event => setDraft(event.target.value)}
          maxLength={4000} required /></label></AuthForm>
      </section>}
    </Load>}
    </div>
  </>;
}

function ConversationMessages({ messages, peer, latest }: { messages: Message[]; peer: string; latest: boolean }) {
  const list = useRef<HTMLUListElement>(null);
  const follow = useRef(true);
  const newest = messages[0]?.id;
  useEffect(() => {
    const element = list.current;
    if (latest && element && follow.current) element.scrollTop = element.scrollHeight;
  }, [latest, newest]);
  if (!messages.length) return <p>No messages on this page.</p>;
  return <ul ref={list} className="message-list" role="log" aria-label="Conversation messages" onScroll={event => {
    const { scrollHeight, scrollTop, clientHeight } = event.currentTarget;
    follow.current = scrollHeight - scrollTop - clientHeight < 48;
  }}>{messages.slice().reverse().map(msg => <li key={msg.id} data-outgoing={String(msg.senderId) !== peer}>
    <strong>{msg.sender}</strong> · <time dateTime={msg.createdAt}>{new Date(msg.createdAt).toLocaleString()}</time>
    <p className="course-description">{msg.body}</p>
  </li>)}</ul>;
}

function ConversationReceipt({ endpoint, through }: { endpoint: string; through: number }) {
  useEffect(() => {
    void post(endpoint, { through }).then(refreshNotificationBell).catch(() => {
      // A failed receipt leaves the notification unread; opening the conversation retries it.
    });
  }, [endpoint, through]);
  return null;
}

export function Notifications() {
  const before = cursor('before');
  return <>
    <PageHeading title="Notifications" description="Recent course updates, messages and maintenance notices.">
      <img className="inbox-art" src={inboxArtwork} width={640} height={320} alt="" />
    </PageHeading>
    <Load<Notice[]> endpoint={`/notifications?before=${before}`} refreshMs={30_000} refreshEvent={noticeUpdate}>
      {(items) => <section className="workspace-panel">
      {!items.length ? <div className="empty-panel">
        <h2>{before === '0' ? 'No notifications yet' : 'No older notifications'}</h2>
        {before === '0' && <p>New course messages and updates will appear here.</p>}
      </div> : <ul className="notice-list">{items.map((item) => <NotificationRow key={`${item.id}:${item.read}`} item={item} />)}</ul>}
      <Paging previous={before !== '0' ? '/notifications' : undefined}
        next={items.length === 30 ? `/notifications?before=${items.at(-1)!.id}` : undefined} />
    </section>}</Load>
  </>;
}

function NotificationRow({ item }: { item: Notice }) {
  const [read, setRead] = useState(item.read);
  const [openError, setOpenError] = useState('');
  const destination = new URL(item.target, location.origin);
  if (destination.pathname.endsWith('/messages')) destination.searchParams.set('from', 'notification');
  async function markRead(value = true) {
    await post(`/notifications/${item.id}/${value ? 'read' : 'unread'}`);
    setRead(value);
    refreshNotificationBell();
  }

  async function open() {
    setOpenError('');
    try {
      if (!read) await markRead();
      location.assign(destination.href);
    } catch {
      setOpenError('Could not mark this notification as read. Try again.');
    }
  }

  return <li className="linked-panel" data-unread={!read}>
        <div className="notice-heading">
          <a className="stretched-course-link" href={destination.href} onClick={(event) => {
            if (event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
            event.preventDefault();
            void open();
          }}>{item.label}</a>
          <span className="notice-status">
            {!read && <span className="notice-unread-dot" aria-hidden="true" />}
            <span>{read ? 'Read' : 'Unread'}</span>
          </span>
        </div>
        <p>{item.courseTitle}{item.sender && <> · From {item.sender}</>}</p>
        {item.detail && <p className="course-description">{item.detail}</p>}
        {item.preview && <p className="course-description">{item.preview}</p>}
        <p className="muted notice-time"><time dateTime={item.createdAt}>{new Date(item.createdAt).toLocaleString(undefined,
          { dateStyle: 'medium', timeStyle: 'short' })}</time></p>
        <AuthForm label={read ? 'Mark as unread' : 'Mark as read'} onSubmit={() => markRead(!read)} />
        {openError && <p role="alert" className="form-error">{openError}</p>}
      </li>;
}

export function CourseAssistant({ course }: { course: string }) {
  return <>
    <PageHeading title="AI study assistant"><a href={`/student/courses/${course}`}>Back to course</a></PageHeading>
    <AssistantForm course={course} />
  </>;
}

function AssistantForm({ course }: { course?: string }) {
  const [mode, setMode] = useState<'HELP' | 'COURSE'>(course ? 'COURSE' : 'HELP');
  const [answer, setAnswer] = useState<Answer>();
  const [sent, setSent] = useState<number>();
  function handoff(courses?: Course[]) {
    if (!course && !courses?.length) return <p>Enroll in a course before sending a question to its teachers.</p>;
    return <AuthForm label="Send to assigned teachers" onSubmit={async (fields) => {
      const result = await post<{ notifiedTeachers: number }>(`/student/assistant/questions/${answer!.id}/escalate`, {
        courseId: Number(course ?? fields.get('course')), note: fields.get('note'),
      });
      setSent(result.notifiedTeachers);
    }}>
      {!course && <label>Course<select name="course" required defaultValue="">
        <option value="" disabled>Choose an enrolled course</option>
        {courses?.map((item) => <option key={item.id} value={item.id}>{item.title}</option>)}
      </select></label>}
      <label>Optional note<textarea name="note" maxLength={1000} /></label>
      <label className="checkbox"><input name="confirm" type="checkbox" required />
        Share my question, the assistant reply and this note with the course’s assigned teachers.</label>
    </AuthForm>;
  }
  return <section className="workspace-panel edit-panel">
    <h2>{mode === 'HELP' ? 'Help · General questions' : 'Course Q&A'}</h2>
    <AuthForm label="Ask assistant" onSubmit={async (fields) => {
      setAnswer(undefined);
      setSent(undefined);
      const result = await post<Answer>('/student/assistant/questions', {
        mode, courseId: course ? Number(course) : null, question: fields.get('question'),
      });
      setAnswer(result);
    }}>
      {course && <label>Mode<select value={mode} onChange={(event) => setMode(event.target.value === 'HELP' ? 'HELP' : 'COURSE')}>
        <option value="COURSE">Course Q&A</option><option value="HELP">Help · General questions</option>
      </select></label>}
      <label>Question<textarea name="question" rows={4} maxLength={1500} required /></label>
    </AuthForm>
    {answer && <div aria-live="polite">
      <h3>{answer.provider === 'AI' ? 'AI reply' : 'Local assistant reply'}</h3>
      <p className="course-description">{answer.answer}</p>
      {!!answer.citations.length && <><strong>Published sources</strong><ul>{answer.citations.map((citation) =>
        <li key={citation.lessonId}><a href={citation.path}>{citation.title}</a></li>)}</ul></>}
      {sent ? <p role="status">Sent to {sent} assigned {sent === 1 ? 'teacher' : 'teachers'}. You can continue in Messages.</p> :
        <details><summary>Not satisfied? Ask a teacher</summary>
          {course ? handoff() : <Load<Course[]> endpoint="/student/courses">{(courses) => handoff(courses)}</Load>}
        </details>}
    </div>}
  </section>;
}
