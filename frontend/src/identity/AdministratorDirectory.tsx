import { humanStatus, Load, PageHeading, Paging, Pill } from '../courses/course-ui';
import { AuthForm, confirmedPassword, EmailField, NameField, PasswordFields } from './AuthForm';
import { post } from './api';
import type { Profile } from './api';

type Directory = { ownerId: number | null; canRemove: boolean; administrators: Profile[] };
const path = '/admin/administrators';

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
        <NameField /><EmailField /><PasswordFields firstLabel="Temporary password" />
      </AuthForm>
    </section>
    <section className="workspace-panel dashboard-insights">
      <h2>Administrator accounts</h2>
      <Load<Directory> endpoint={`${path}?afterId=${encodeURIComponent(after)}`}>{({ ownerId, canRemove, administrators }) => <>
        {!administrators.length ? <p>No administrators on this page.</p> : <ul className="teacher-list">
          {administrators.map(admin => <li key={admin.id}>
            <div className="notice-heading">
              <strong>{admin.name}</strong><Pill tone={admin.id === ownerId ? 'positive' : ''}>
                {admin.id === ownerId ? 'Protected owner' : humanStatus(admin.status)}
              </Pill>
            </div>
            <p>{admin.email}</p>
            {admin.status === 'PENDING' && <details>
              <summary>Resend invitation</summary>
              <AuthForm label="Send new invitation" onSubmit={async fields => {
                await post(`${path}/${admin.id}/resend-invitation`, { temporaryPassword: confirmedPassword(fields) });
                location.reload();
              }}><PasswordFields firstLabel="New temporary password" /></AuthForm>
            </details>}
            {canRemove && admin.id !== ownerId && admin.status !== 'DISABLED' && <AuthForm label="Remove admin access" onSubmit={async () => {
              if (!confirm(`Remove administrator access for ${admin.name}?`)) return;
              await post(`${path}/${admin.id}/remove`);
              location.reload();
            }} />}
          </li>)}
        </ul>}
        <Paging previous={after !== '0' ? path : undefined}
          next={administrators.length === 25 ? `${path}?afterId=${administrators.at(-1)!.id}` : undefined} />
      </>}</Load>
    </section>
  </>;
}
