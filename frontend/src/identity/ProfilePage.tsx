import { useRef, useState } from 'react';
import { Load, PageHeading } from '../courses/course-ui';
import { initials } from '../courses/WorkspaceShell';
import { AuthForm } from './AuthForm';
import { postForm, profilePhotoUrl } from './api';
import type { Profile } from './api';

type ContactProfile = {
  name: string;
  email: string;
  phone: string | null;
  contactEmail: string | null;
  hasPhoto: boolean;
};

export function ProfilePage({ profile, onSaved }: {
  profile: Profile;
  onSaved: (name: string, hasPhoto: boolean) => void;
}) {
  return <>
    <PageHeading title="My profile"><a className="button-outline" href="/account/security">Account security</a></PageHeading>
    <Load<ContactProfile> endpoint="/auth/profile" loading="Loading your profile…">
      {details => <ProfileEditor profile={profile} details={details} onSaved={onSaved} />}
    </Load>
  </>;
}

function ProfileEditor({ profile, details, onSaved }: {
  profile: Profile;
  details: ContactProfile;
  onSaved: (name: string, hasPhoto: boolean) => void;
}) {
  const [saved, setSaved] = useState(details);
  const [removePhoto, setRemovePhoto] = useState(false);
  const file = useRef<HTMLInputElement>(null);
  return <section className="workspace-panel profile-panel" aria-label="Profile details">
    <div className="profile-photo-panel">
      {saved.hasPhoto ? <img className="avatar profile-portrait" src={profilePhotoUrl(profile)} alt="Your profile photo" />
        : <span className="avatar profile-portrait" aria-hidden="true">{initials(saved.name)}</span>}
      <strong>{saved.name}</strong>
      <span className="muted profile-role">{profile.role.toLowerCase()}</span>
    </div>
    <AuthForm label="Save profile" onSubmit={async fields => {
      const updated = await postForm<ContactProfile>('/auth/profile', fields);
      setSaved(updated);
      onSaved(updated.name, updated.hasPhoto);
      setRemovePhoto(false);
      if (file.current) file.current.value = '';
      return 'Profile saved.';
    }}>
      <label>Full name<input name="name" autoComplete="name" maxLength={120} defaultValue={saved.name} required /></label>
      <label>Phone number<input name="phone" type="tel" autoComplete="tel" maxLength={32} defaultValue={saved.phone ?? ''} /></label>
      <label>Contact email<input name="contactEmail" type="email" autoComplete="email" maxLength={254}
        defaultValue={saved.contactEmail ?? ''} /></label>
      <label>Verified sign-in email<input type="email" value={saved.email} aria-describedby="profile-email-help" readOnly /></label>
      <p id="profile-email-help" className="muted profile-field-help">Contact email is separate from sign-in and password recovery.</p>
      <label>Profile photo<input ref={file} type="file" name="photo" accept="image/png,image/jpeg"
        aria-describedby="profile-photo-help" disabled={removePhoto} /></label>
      <p id="profile-photo-help" className="muted profile-field-help">JPEG or PNG, up to 2 MB and 4096 pixels per side.
        Students and teachers may see each other’s photo in shared courses. Administrators can see enrolled students’ photos.</p>
      {saved.hasPhoto && <label className="checkbox profile-remove-photo">
        <input name="removePhoto" type="checkbox" value="true" checked={removePhoto}
          onChange={event => setRemovePhoto(event.target.checked)} /> Remove current photo
      </label>}
    </AuthForm>
  </section>;
}
