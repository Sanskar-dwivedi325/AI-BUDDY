import { formatIndiaTime } from '../india-time';
import { AuthForm } from '../identity/AuthForm';
import { normalizeProfileContact, ProfileContactFields } from '../identity/ProfileContactFields';
import { post, put, remove } from '../identity/api';
import { humanStatus, Load, Paging, Pill } from './course-ui';
import type { Person } from './course-ui';

type Profile = { name: string; email: string; phone: string | null; contactEmail: string | null };
type Audit = { id: number; actorName: string; event: string; occurredAt: string };
type Assignment = { id: number; name: string; status: string; assigned: boolean };

export const accountStatus = new URLSearchParams(location.search).get('status') ?? '';

export function AccountStatusFilter() {
  return <label>Account status<select name="status" defaultValue={accountStatus}>
    <option value="">All accounts</option><option value="ACTIVE">Active</option>
    <option value="DISABLED">Disabled</option><option value="PENDING">Pending</option>
  </select></label>;
}

export function ManageAccount({ person, directory }: { person: Person; directory: string }) {
  const endpoint = `/admin/users/${person.id}`;
  const disabled = person.status === 'DISABLED';
  return <>
    <section className="workspace-panel edit-panel">
      <h2>Account details <Pill>{humanStatus(person.status)}</Pill></h2>
      <Load<Profile> endpoint={`${endpoint}/profile`}>{profile =>
        <AuthForm label="Save profile" onSubmit={async fields => {
          normalizeProfileContact(fields, profile.phone);
          await put(`${endpoint}/profile`, {
            name: fields.get('name'), phone: fields.get('phone'), phoneCountry: fields.get('phoneCountry'),
            contactEmail: fields.get('contactEmail'),
          });
          location.reload();
        }}>
          <label>Full name<input name="name" required maxLength={120} defaultValue={profile.name} /></label>
          <label>Sign-in email<input value={profile.email} readOnly /></label>
          <ProfileContactFields phone={profile.phone} email={profile.contactEmail} />
        </AuthForm>
      }</Load>
    </section>
    <section className="workspace-panel edit-panel">
      <h2>Account access</h2>
      <div className="workspace-actions">
        <AuthForm label={disabled ? 'Enable account' : 'Disable account'} onSubmit={async () => {
          if (!confirm(disabled ? `Enable access for ${person.name}?`
            : `Disable ${person.name} and sign them out? Their records will be kept.`)) return;
          await post(`${endpoint}/${disabled ? 'enable' : 'disable'}`);
          location.reload();
        }} />
        <AuthForm label="Delete account permanently" onSubmit={async () => {
          if (!confirm(`Permanently delete ${person.name}’s account? This cannot be undone. Historical course records are retained.`)) return;
          await remove(endpoint);
          location.assign(directory);
        }} />
      </div>
      <h3>Account audit history</h3>
      <Load<Audit[]> endpoint={`${endpoint}/audit`}>{rows => rows.length ? <ul>
        {rows.map(row => <li key={row.id}>{humanStatus(row.event)} · {row.actorName ?? 'System'} ·{' '}
          <time dateTime={row.occurredAt}>{formatIndiaTime(row.occurredAt)}</time></li>)}
      </ul> : <p>No account changes recorded.</p>}</Load>
    </section>
  </>;
}

export function TeacherAssignments({ id, count }: { id: number; count: number }) {
  const path = `/admin/teachers/${id}`;
  const after = new URLSearchParams(location.search).get('after') ?? '0';
  return <section className="workspace-panel" id="course-assignments">
    <h2>Course assignments</h2>
    <p className="muted">{count} assigned {count === 1 ? 'course' : 'courses'}</p>
    <Load<Assignment[]> endpoint={`${path}/courses?after=${encodeURIComponent(after)}`}>{rows => <>
      {rows.length ? <div className="table-scroll"><table className="workspace-table">
        <thead><tr><th>Course</th><th>Assignment</th><th>Action</th></tr></thead>
        <tbody>{rows.map(row => <tr key={row.id}>
          <td><a href={`/admin/courses/${row.id}`}>{row.name}</a></td>
          <td>{row.assigned ? 'Assigned' : 'Not assigned'}</td>
          <td>{row.status === 'ARCHIVED' ? 'Archived' : <AuthForm
            label={row.assigned ? 'Revoke assignment' : 'Assign teacher'} onSubmit={async () => {
              if (row.assigned && !confirm(`Revoke this teacher’s access to ${row.name}?`)) return;
              await put(`/admin/courses/${row.id}/teachers/${id}`, { active: !row.assigned });
              location.reload();
            }} />}</td>
        </tr>)}</tbody>
      </table></div> : <p>No courses on this page.</p>}
      <Paging previous={after === '0' ? undefined : `${path}#course-assignments`}
        next={rows.length === 24 ? `${path}?after=${rows.at(-1)!.id}#course-assignments` : undefined} />
    </>}</Load>
  </section>;
}
