import { humanStatus, Load, PageHeading, Paging, Pill } from '../courses/course-ui';
import { AuthForm, confirmedPassword, EmailField, NameField, PasswordFields } from './AuthForm';
import { post, put, remove } from './api';
import type { Profile } from './api';
import { normalizeProfileContact, ProfileContactFields } from './ProfileContactFields';

type Directory = { ownerId: number | null; canRemove: boolean; administrators: Profile[] };
const path = '/admin/administrators';
type Contact = { phone: string | null; contactEmail: string | null };

export function AdministratorDirectory() {
  const after = new URLSearchParams(location.search).get('afterId') ?? '0';
  return <>
    <PageHeading title="Administrators" description="Invite administrators and review who has access." />
    <section className="workspace-panel edit-panel">
      <h2>Invite administrator</h2>
      <p>The recipient receives a temporary password and an expiring link. They must choose a new password before signing in.</p>
      <AuthForm label="Email invitation" onSubmit={async fields => {
        await post(path, { name: fields.get('name'), email: fields.get('email'), temporaryPassword: confirmedPassword(fields) });
        location.assign(path);
      }}>
        <NameField /><EmailField newAddress /><PasswordFields firstLabel="Temporary password" />
      </AuthForm>
    </section>
    <section className="workspace-panel dashboard-insights">
      <h2>Administrator accounts</h2>
      <Load<Directory> endpoint={`${path}?afterId=${encodeURIComponent(after)}`}>{({ ownerId, canRemove, administrators }) => <>
        {!administrators.length ? <p>No administrators on this page.</p> : <ul className="teacher-list">
          {administrators.map(admin => <li key={admin.id}>
            <div className="notice-heading">
              <strong>{admin.name}</strong><Pill tone={admin.id === ownerId ? 'positive' : ''}>
                {admin.id === ownerId ? 'Super admin' : humanStatus(admin.status)}
              </Pill>
            </div>
            <p>{admin.email}</p>
            {canRemove && admin.id !== ownerId && <AdministratorActions admin={admin} />}
          </li>)}
        </ul>}
        <Paging previous={after !== '0' ? path : undefined}
          next={administrators.length === 25 ? `${path}?afterId=${administrators.at(-1)!.id}` : undefined} />
      </>}</Load>
    </section>
  </>;
}

function AdministratorActions({ admin }: { admin: Profile }) {
  const endpoint = `${path}/${admin.id}`;
  const disabled = admin.status === 'DISABLED';
  return <div className="administrator-actions">
    <details>
      <summary>Edit administrator profile</summary>
      <Load<Contact> endpoint={`${endpoint}/profile`}>{profile => <AuthForm label="Save profile" onSubmit={async fields => {
        normalizeProfileContact(fields, profile.phone);
        await put(`${endpoint}/profile`, {
          name: fields.get('name'), phone: fields.get('phone'), phoneCountry: fields.get('phoneCountry'),
          contactEmail: fields.get('contactEmail'),
        });
        location.reload();
      }}>
        <label>Full name<input name="name" defaultValue={admin.name} required maxLength={120} /></label>
        <ProfileContactFields phone={profile.phone} email={profile.contactEmail} />
      </AuthForm>}</Load>
    </details>
    {admin.status === 'PENDING' && <details>
      <summary>Resend invitation</summary>
      <AuthForm label="Send new invitation" onSubmit={async fields => {
        await post(`${endpoint}/resend-invitation`, { temporaryPassword: confirmedPassword(fields) });
        location.reload();
      }}><PasswordFields firstLabel="New temporary password" /></AuthForm>
    </details>}
    {admin.status === 'ACTIVE' && <details>
      <summary>Transfer super admin role</summary>
      <p>You’ll stay signed in as a regular administrator. Only {admin.name} will be able to manage administrator accounts after the transfer.</p>
      <AuthForm label="Confirm transfer" onSubmit={async fields => {
        if (!confirm(`Make ${admin.name} the super admin?`)) return;
        await post(`${endpoint}/transfer-ownership`, { currentPassword: fields.get('currentPassword') });
        location.reload();
      }}>
        <label>Your current password<input name="currentPassword" type="password" autoComplete="current-password"
          required maxLength={72} /></label>
      </AuthForm>
    </details>}
    <div className="workspace-actions">
      <AuthForm label={disabled ? 'Restore access' : 'Disable administrator'} onSubmit={async () => {
        if (!confirm(disabled ? `Restore access for ${admin.name}? If they never activated, resend their invitation after restoring.`
          : `Disable ${admin.name} and sign them out?`)) return;
        await post(`${endpoint}/${disabled ? 'enable' : 'remove'}`);
        location.reload();
      }} />
      <AuthForm label="Delete administrator" onSubmit={async () => {
        if (!confirm(`Permanently delete ${admin.name}’s account? This cannot be undone. Historical LMS records are retained.`)) return;
        await remove(endpoint);
        location.reload();
      }} />
    </div>
  </div>;
}
