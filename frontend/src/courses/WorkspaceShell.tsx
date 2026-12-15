import { useState } from 'react';
import type { ReactNode } from 'react';
import { homeFor, post, profilePhotoUrl } from '../identity/api';
import type { Profile, Role } from '../identity/api';
import logo from '../assets/ai-buddy-logo-transparent.png';
import { NotificationBell } from './NotificationBell';
import { MaintenanceNotice } from './MaintenancePages';
import { ThemeToggle } from '../ThemeToggle';

type NavItem = [label: string, icon: string, href: string];
const items: Record<Role, NavItem[]> = {
  STUDENT: [
    ['Overview', '⌂', '/student'], ['My courses', '◇', '/student/courses'], ['Live lectures', '◉', '/student/live'],
    ['Attendance', '▦', '/student/attendance'], ['Certificates', '◇', '/student/certificates'], ['Messages', '✉', '/student/messages'],
    ['Discussions', '☷', '/student/discussions'], ['Find a teacher', '♙', '/student/teachers'],
  ],
  TEACHER: [
    ['Overview', '⌂', '/teacher'], ['My courses', '◇', '/teacher/courses'], ['Video lessons', '▣', '/teacher/videos'],
    ['Live lectures', '◉', '/teacher/live'], ['Attendance', '▦', '/teacher/attendance'],
    ['Certificates', '◇', '/teacher/certificates'],
    ['Messages', '✉', '/teacher/messages'], ['Discussions', '☷', '/teacher/discussions'], ['Find a student', '♙', '/teacher/students'],
  ],
  ADMIN: [
    ['Overview', '⌂', '/admin'], ['Teachers', '♙', '/admin/teachers'], ['Students', '◇', '/admin/students'],
    ['Courses', '▤', '/admin/courses'], ['Enrollments', '✓', '/admin/enrollments'], ['Attendance', '▦', '/admin/attendance'], ['Reports', '▥', '/admin/reports'],
    ['Certificates', '◇', '/admin/certificates'],
    ['Maintenance', '◷', '/admin/maintenance'], ['Administrators', '♙', '/admin/administrators'],
  ],
};

export function initials(name: string): string {
  return name.trim().split(/\s+/).slice(0, 2).map((word) => word[0]).join('').toUpperCase();
}

export function WorkspaceShell({ profile, path, children }: {
  profile: Profile; path: string; children: ReactNode;
}) {
  const home = homeFor(profile.role);
  const searchPath = profile.role === 'STUDENT' ? '/student/explore' : `${home}/courses`;
  const personDirectory = profile.role === 'STUDENT' ? '/student/teachers' : '/teacher/students';
  return <div className="workspace">
    <a className="skip-link" href="#workspace-main">Skip to content</a>
    <aside className="workspace-sidebar">
      <a href={home} className="workspace-brand"><img src={logo} alt="AI Buddy" /></a>
      <p className="workspace-name">{profile.role.toLowerCase()} workspace</p>
      <nav aria-label={`${profile.role.toLowerCase()} workspace`}>
        {items[profile.role].map(([label, icon, href]) => {
          const active = href === path || (href !== home && path.startsWith(href + '/'))
            || (href === personDirectory && path.startsWith(home + '/people/'));
          return <a className="workspace-nav-item" href={href} aria-current={active ? 'page' : undefined} key={label}>
            <span aria-hidden="true">{icon}</span>{label}
          </a>;
        })}
      </nav>
    </aside>
    <div className="workspace-body">
      <header className="workspace-topbar">
        <form action={searchPath} role="search">
          <label className="workspace-search">
            <span aria-hidden="true" />
            <input name="q" type="search" aria-label="Search courses" placeholder="Search courses" maxLength={160}
              defaultValue={new URLSearchParams(location.search).get('q') ?? ''} />
          </label>
        </form>
        <ThemeToggle />
        <NotificationBell current={path === '/notifications'} />
        <details className="workspace-menu">
          <summary aria-label="Account menu">
            <ProfileAvatar profile={profile} />
            <span className="workspace-account-name">{profile.name}</span>
          </summary>
          <AccountMenu path={path} />
        </details>
      </header>
      <main id="workspace-main" className={path === home ? 'workspace-main' : 'workspace-main workspace-inner-page'}
        tabIndex={-1}><MaintenanceNotice dashboard={path === home} />{children}</main>
      {profile.role === 'STUDENT' && <a className="assistant-launcher" href="/student/assistant"
        aria-current={path === '/student/assistant' ? 'page' : undefined}>
        <span aria-hidden="true">✦</span> Ask AI Buddy
      </a>}
    </div>
  </div>;
}

function ProfileAvatar({ profile }: { profile: Profile }) {
  return profile.hasPhoto ? <img className="avatar account-avatar" src={profilePhotoUrl(profile)} alt="" />
    : <span className="avatar" aria-hidden="true">{initials(profile.name)}</span>;
}

function AccountMenu({ path }: { path: string }) {
  const [notice, setNotice] = useState('');
  const [pending, setPending] = useState(false);
  async function signOut() {
    if (pending) return;
    setPending(true);
    try {
      await post('/auth/logout');
      location.assign('/login');
    } catch {
      setNotice('Could not sign out. Try again.');
      setPending(false);
    }
  }
  return <div className="workspace-menu-items">
    <a href="/account/profile" aria-current={path === '/account/profile' ? 'page' : undefined}>My profile</a>
    <a href="/account/security" aria-current={path === '/account/security' ? 'page' : undefined}>Account security</a>
    <button type="button" disabled={pending} onClick={() => void signOut()}>Sign out</button>
    {notice && <p role="alert">{notice}</p>}
  </div>;
}
