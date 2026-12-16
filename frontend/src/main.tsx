import { StrictMode, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { checkReadiness } from './readiness';
import { IdentityPage } from './identity/IdentityPages';
import { Workspace } from './identity/Workspace';
import { PublicCourses } from './courses/CoursePages';
import { PublicCertificate } from './courses/AcademicPages';
import { PublicMaintenanceNotice } from './courses/MaintenancePages';
import { SiteFooter } from './SiteFooter';
import '@fontsource-variable/inter';
import './style.css';
import './courses/workspace.css';
import './courses/crimson-studio.css';

type Status = 'idle' | 'checking' | 'ready' | 'unavailable';

const messages: Record<Status, string> = {
  idle: '',
  checking: 'Checking the local service…',
  ready: 'The local service is ready.',
  unavailable: 'The local service is unavailable. Check that the API and database are running.',
};

function Foundation() {
  const [status, setStatus] = useState<Status>('idle');

  async function refresh() {
    setStatus('checking');
    setStatus(await checkReadiness() ? 'ready' : 'unavailable');
  }

  return (
    <main className="foundation">
      <h1>AI Buddy</h1>
      <p>Local development setup</p>
      <button type="button" disabled={status === 'checking'} onClick={() => void refresh()}>
        Check service status
      </button>
      <p role="status">{messages[status]}</p>
    </main>
  );
}

const root = document.getElementById('root');
if (!root) throw new Error('Missing application root');

const path = location.pathname.replace(/\/$/, '') || '/';
const publicCourses = path === '/' || /^\/courses(?:\/\d+)?$/.test(path);
const workspaceRoute = /^\/(student|teacher|admin)(?:\/|$)/.test(path)
  || path === '/account/security' || path === '/account/profile' || path === '/notifications' || path === '/maintenance';
createRoot(root).render(<StrictMode>
  {!workspaceRoute && path !== '/health' && <PublicMaintenanceNotice />}
  {path === '/health' ? <Foundation /> : publicCourses ? <PublicCourses path={path} />
    : path === '/certificates/verify' ? <PublicCertificate />
    : workspaceRoute ? <Workspace path={path} /> : <IdentityPage path={path} />}
  <SiteFooter path={path} />
</StrictMode>);
