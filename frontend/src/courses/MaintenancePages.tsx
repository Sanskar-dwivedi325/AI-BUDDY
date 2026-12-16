import { formatIndiaTime, indiaDateTimeInput, indiaTimeZone, parseIndiaDateTime } from '../india-time';
import { useEffect, useState } from 'react';
import { AuthForm, InputError } from '../identity/AuthForm';
import { get, post, put } from '../identity/api';
import { humanStatus, Load, PageHeading, Pill } from './course-ui';
import { noticeUpdate } from './NotificationBell';

type Draft = { title: string; description: string; startsAt: string; endsAt: string; timezone: string;
  announceAt: string | null; reminderAt: string | null };
type Announcement = Draft & { id: string; publishedAt: string | null; remindedAt: string | null;
  status: 'SCHEDULED' | 'UPCOMING' | 'IN_PROGRESS' | 'COMPLETED' | 'CANCELLED'; version: number };
type Audit = { action: string; actor: string | null; occurredAt: string };
const endpoint = '/admin/maintenance';
function instant(fields: FormData, name: string): string | null {
  const input = fields.get(name);
  if (!input) return null;
  const value = parseIndiaDateTime(input);
  if (!value) throw new InputError('Choose a valid date and time in IST.');
  return value;
}

function Schedule({ item }: { item: Draft }) {
  return <dl className="maintenance-times">
    <div><dt>Starts</dt><dd>{formatIndiaTime(item.startsAt)}</dd></div>
    <div><dt>Ends</dt><dd>{formatIndiaTime(item.endsAt)}</dd></div>
  </dl>;
}

function AnnouncementCard({ item }: { item: Announcement }) {
  return <>
    <h2>{item.title} <Pill>{humanStatus(item.status)}</Pill></h2>
    <p className="maintenance-description">{item.description}</p>
    <Schedule item={item} />
  </>;
}

export function MaintenanceNotice({ dashboard }: { dashboard: boolean }) {
  const [entries, setEntries] = useState<Announcement[]>([]);
  useEffect(() => {
    let active = true;
    async function refresh() {
      try {
        const items = await get<Announcement[]>('/maintenance');
        if (active) setEntries(items);
      } catch {
        // Keep the last known schedule through a temporary disconnection.
      }
    }
    void refresh();
    const poll = window.setInterval(refresh, 30_000);
    window.addEventListener(noticeUpdate, refresh);
    window.addEventListener('focus', refresh);
    return () => {
      active = false;
      window.clearInterval(poll);
      window.removeEventListener(noticeUpdate, refresh);
      window.removeEventListener('focus', refresh);
    };
  }, []);
  const visible = entries.filter(item => item.status === 'IN_PROGRESS' || (dashboard && item.status === 'UPCOMING'));
  if (!visible.length) return null;
  return <section className="workspace-panel maintenance-banner" aria-label="Scheduled maintenance">
    {visible.map(item => <article key={item.id}>
      <strong>{item.status === 'IN_PROGRESS' ? 'Maintenance in progress' : 'Upcoming maintenance'}: {item.title}</strong>
      <p>{formatIndiaTime(item.startsAt)} – {formatIndiaTime(item.endsAt)}</p>
      <a href={`/maintenance?id=${item.id}`}>View announcement</a>
    </article>)}
  </section>;
}

export function PublicMaintenanceNotice() {
  const [window, setWindow] = useState<{ endsAt: string }>();
  useEffect(() => {
    let active = true;
    async function refresh() {
      try {
        const [notice] = await get<{ endsAt: string }[]>('/maintenance/active');
        if (active) setWindow(notice);
      } catch {
        // A notice cannot be fetched while the website itself is unavailable.
      }
    }
    void refresh();
    const interval = globalThis.setInterval(refresh, 30_000);
    return () => { active = false; globalThis.clearInterval(interval); };
  }, []);
  if (!window) return null;
  return <aside className="workspace-panel maintenance-banner public-maintenance" aria-label="Maintenance in progress">
    <strong>Maintenance in progress.</strong> Expected to end {formatIndiaTime(window.endsAt)}.
  </aside>;
}

export function MaintenanceHistory() {
  const id = new URLSearchParams(location.search).get('id');
  return <>
    <PageHeading title="Maintenance announcements" />
    <Load<Announcement[]> endpoint={id ? `/maintenance?id=${encodeURIComponent(id)}` : '/maintenance'}
      refreshMs={30_000} refreshEvent={noticeUpdate}>
      {items => items.length ? items.map(item => <article className="workspace-panel" key={item.id}>
        <AnnouncementCard item={item} />
      </article>) : <p className="workspace-panel">No published maintenance announcements found.</p>}
    </Load>
    {id && <a href="/maintenance">All maintenance announcements</a>}
  </>;
}

export function AdminMaintenance() {
  return <>
    <PageHeading title="Server Maintenance" description="Notify users about planned downtime. Publishing a notice does not change server operation." />
    <section className="workspace-panel edit-panel"><h2>New announcement</h2><MaintenanceEditor /></section>
    <Load<Announcement[]> endpoint={endpoint} refreshMs={30_000}>
      {items => items.length ? items.map(item => <article className="workspace-panel edit-panel" key={item.id}>
        <AnnouncementCard item={item} />
        {item.status === 'SCHEDULED' && item.announceAt && <p>Publish: {formatIndiaTime(item.announceAt)}</p>}
        {item.reminderAt && <p>{item.remindedAt ? 'Reminder sent' : 'Reminder scheduled'}: {formatIndiaTime(item.reminderAt)}</p>}
        {item.status !== 'COMPLETED' && item.status !== 'CANCELLED' && <>
          <details><summary>Edit announcement</summary><MaintenanceEditor key={item.version} item={item} /></details>
          <AuthForm label="Cancel announcement" onSubmit={async () => {
            if (!confirm(`Cancel “${item.title}” and stop its pending notifications?`)) return;
            await post(`${endpoint}/${item.id}/cancel`, { version: item.version });
            location.reload();
          }} />
        </>}
        <AuditTrail id={item.id} />
      </article>) : <p className="workspace-panel">No maintenance announcements yet.</p>}
    </Load>
  </>;
}

function AuditTrail({ id }: { id: string }) {
  const [open, setOpen] = useState(false);
  return <details onToggle={event => setOpen(event.currentTarget.open)}><summary>Audit history</summary>
    {open && <Load<Audit[]> endpoint={`${endpoint}/${id}/audit`}>{items => <ul>
      {items.map((entry, index) => <li key={index}>{humanStatus(entry.action)} · {entry.actor ?? 'System'} ·{' '}
        <time dateTime={entry.occurredAt}>{formatIndiaTime(entry.occurredAt)}</time></li>)}
    </ul>}</Load>}
  </details>;
}

function MaintenanceEditor({ item }: { item?: Announcement }) {
  const [preview, setPreview] = useState<Draft>();
  const [requestId] = useState(() => crypto.randomUUID());
  return <div className="maintenance-editor" onInput={() => { if (preview) setPreview(undefined); }}>
    <AuthForm label="Preview announcement" onSubmit={async fields => {
      const startsAt = instant(fields, 'start');
      const endsAt = instant(fields, 'end');
      if (!startsAt || !endsAt || endsAt <= startsAt) throw new InputError('The maintenance end must be after the start.');
      const announceAt = item?.publishedAt ? item.announceAt : instant(fields, 'announce');
      const reminderAt = item?.remindedAt ? item.reminderAt : instant(fields, 'remind');
      const title = String(fields.get('title')).trim();
      const description = String(fields.get('description')).trim();
      if (!title || !description) throw new InputError('Enter a title and description.');
      setPreview({ title, description, startsAt, endsAt, timezone: indiaTimeZone, announceAt, reminderAt });
    }}>
      <label>Title<input name="title" defaultValue={item?.title} maxLength={160} required /></label>
      <label>Description<textarea name="description" rows={4} defaultValue={item?.description} maxLength={6000} required /></label>
      <p className="muted">All times are in IST (UTC+05:30).</p>
      <div className="maintenance-form-times">
        <label>Maintenance start<input type="datetime-local" name="start" defaultValue={indiaDateTimeInput(item?.startsAt)} required /></label>
        <label>Maintenance end<input type="datetime-local" name="end" defaultValue={indiaDateTimeInput(item?.endsAt)} required /></label>
        {!item?.publishedAt && <label>Publish at (optional; leave blank to publish now)
          <input type="datetime-local" name="announce" defaultValue={indiaDateTimeInput(item?.announceAt)} /></label>}
        {!item?.remindedAt && <label>Send reminder at (optional)
          <input type="datetime-local" name="remind" defaultValue={indiaDateTimeInput(item?.reminderAt)} /></label>}
      </div>
    </AuthForm>
    {preview && <section className="workspace-panel maintenance-banner" aria-label="Announcement preview">
      <h3>{preview.title}</h3><p className="maintenance-description">{preview.description}</p><Schedule item={preview} />
      {!item?.publishedAt && <p>Publish: {preview.announceAt ? formatIndiaTime(preview.announceAt) : 'Immediately after confirmation'}</p>}
      {preview.reminderAt && !item?.remindedAt && <p>Reminder: {formatIndiaTime(preview.reminderAt)}</p>}
      <AuthForm label={item?.publishedAt ? 'Confirm update' : preview.announceAt ? 'Confirm scheduled publication' : 'Confirm and publish'}
        onSubmit={async () => {
          if (item) await put(`${endpoint}/${item.id}`, { version: item.version, announcement: preview });
          else await post(endpoint, { requestId, announcement: preview });
          location.reload();
        }} />
    </section>}
  </div>;
}
