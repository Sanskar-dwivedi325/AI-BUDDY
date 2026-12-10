import { useState } from 'react';
import type { ReactNode } from 'react';
import { homeFor, post } from '../identity/api';
import type { Profile, Role } from '../identity/api';
import logo from '../assets/ai-buddy-logo-reference.png';
import { NotificationBell } from './NotificationBell';

type NavItem = [label: string, icon: string, href?: string];
const items: Record<Role, NavItem[]> = {
  STUDENT: [
    ['Overview', '⌂', '/student'], ['My courses', '◇', '/student/courses'], ['Live lectures', '◉', '/student/live'],
    ['Recordings', '▣'], ['Attendance', '▦', '/student/attendance'], ['Messages', '✉', '/student/messages'],
    ['Discussions', '☷', '/student/discussions'], ['AI study assistant', '?', '/student/assistant'],
  ],
  TEACHER: [
    ['Overview', '⌂', '/teacher'], ['My courses', '◇', '/teacher/courses'], ['Video lessons', '▣', '/teacher/videos'],
    ['Live lectures', '◉', '/teacher/live'], ['Recordings', '▣'], ['Attendance', '▦', '/teacher/attendance'],
    ['Messages', '✉', '/teacher/messages'], ['Discussions', '☷', '/teacher/discussions'],
  ],
  ADMIN: [
    ['Overview', '⌂', '/admin'], ['Teachers', '♙', '/admin/teachers'], ['Students', '◇', '/admin/students'],
    ['Courses', '▤', '/admin/courses'], ['Enrollments', '✓', '/admin/enrollments'], ['Attendance', '▦', '/admin/attendance'], ['Reports', '▥'],
    ['Community reports', '☷', '/admin/community/reports'],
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
  return <div className="workspace">
    <a className="skip-link" href="#workspace-main">Skip to content</a>
    <aside className="workspace-sidebar">
      <a href={home} className="workspace-brand"><img src={logo} alt="AI Buddy" /></a>
      <p className="workspace-name">{profile.role.toLowerCase()} workspace</p>
      <nav aria-label={`${profile.role.toLowerCase()} workspace`}>
        {items[profile.role].map(([label, icon, href]) => {
          const active = href === path || (href !== home && href !== undefined && path.startsWith(href + '/'));
          return href
            ? <a className="workspace-nav-item" href={href} aria-current={active ? 'page' : undefined} key={label}>
                <span aria-hidden="true">{icon}</span>{label}
              </a>
            : <span className="workspace-nav-item unavailable" key={label} aria-disabled="true"
                title="Available in a later phase"><span aria-hidden="true">{icon}</span>{label}</span>;
        })}
      </nav>
      <div className="workspace-sidebar-end">
        <a className="workspace-nav-item" href="/account/security"
          aria-current={path === '/account/security' ? 'page' : undefined}><span aria-hidden="true">⚙</span>Settings</a>
        <div className="workspace-user"><span className="avatar">{initials(profile.name)}</span><strong>{profile.name}</strong></div>
      </div>
    </aside>
    <div className="workspace-body">
      <header className="workspace-topbar">
        <form action={searchPath} role="search">
          <label className="workspace-search">
            <span aria-hidden="true">⌕</span>
            <input name="q" type="search" aria-label="Search courses" placeholder="Search courses" maxLength={160}
              defaultValue={new URLSearchParams(location.search).get('q') ?? ''} />
          </label>
        </form>
        <NotificationBell current={path === '/notifications'} />
        <details className="workspace-menu">
          <summary aria-label="Account menu" className="avatar">{initials(profile.name)}</summary>
          <AccountMenu />
        </details>
      </header>
      <main id="workspace-main" className={path === home ? 'workspace-main' : 'workspace-main workspace-inner-page'}
        tabIndex={-1}>{children}</main>
    </div>
  </div>;
}

function AccountMenu() {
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
    <a href="/account/security">Account security</a>
    <button type="button" disabled={pending} onClick={() => void signOut()}>Sign out</button>
    {notice && <p role="alert">{notice}</p>}
  </div>;
}
