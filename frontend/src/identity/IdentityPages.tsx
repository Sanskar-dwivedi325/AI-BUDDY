import { useEffect, useState } from 'react';
import type { ReactNode } from 'react';
import logo from '../../../docs/reference/reference-assets/ai-buddy-logo-reference.png';
import illustration from '../../../docs/reference/reference-assets/course-ml-reference.png';
import { AuthForm, confirmedPassword, EmailField, NameField, PasswordFields } from './AuthForm';
import { homeFor, post } from './api';
import type { Profile } from './api';

const verificationEmailKey = 'ai-buddy-verification-email';
const linkPaths = ['/verify-email', '/activate-teacher', '/reset-password'];
function tokenFromLocation(path: string) {
  if (!linkPaths.includes(path)) return null;
  const token = new URLSearchParams(location.hash.slice(1)).get('token');
  return token && /^[A-Za-z0-9_-]{43}$/.test(token) ? token : null;
}

type LayoutProps = {
  title: string;
  intro: string;
  children: ReactNode;
  centered?: boolean;
};

export function IdentityLayout({ title, intro, children, centered = false }: LayoutProps) {
  return (
    <>
      <header className="identity-header">
        <a href="/login"><img src={logo} alt="AI Buddy" /></a>
        <nav className="workspace-actions" aria-label="Account">
          <a href="/courses">Courses</a><a className="button-outline" href="/login">Sign in</a>
        </nav>
      </header>
      <main className={centered ? 'identity-page centered' : 'identity-page'}>
        {!centered && <aside className="identity-aside" aria-label="AI Buddy">
          <img className="aside-logo" src={logo} alt="" />
          <p className="aside-title">Learn at your pace.</p>
          <p className="aside-copy">Your courses, live lectures and learning progress. All in one place.</p>
          <img className="aside-illustration" src={illustration} alt="" />
        </aside>}
        <section className="identity-card" aria-labelledby="identity-title">
          <h1 id="identity-title">{title}</h1>
          <p className="intro">{intro}</p>
          {children}
        </section>
      </main>
    </>
  );
}

export function IdentityPage({ path }: { path: string }) {
  const [token, setToken] = useState(() => tokenFromLocation(path));
  useEffect(() => {
    function acceptLink() {
      const linkToken = tokenFromLocation(path);
      if (!linkToken) return;
      setToken(linkToken);
      history.replaceState(null, '', location.pathname);
    }
    acceptLink();
    window.addEventListener('hashchange', acceptLink);
    return () => window.removeEventListener('hashchange', acceptLink);
  }, [path]);

  switch (path) {
    case '/login':
      return <IdentityLayout title="Welcome back" intro="Sign in to your AI Buddy workspace.">
        <AuthForm label="Sign in" onSubmit={async (f) => {
          const profile = await post<Profile>('/auth/login', { email: f.get('email'), password: f.get('password') });
          location.assign(homeFor(profile.role));
        }}>
          <EmailField />
          <label>Password<input type="password" name="password" autoComplete="current-password" maxLength={72}
            placeholder="Enter password"
            required /></label>
          <p className="form-links"><a href="/forgot-password">Forgot password?</a>
            <a href="/register">New student? Create an account</a></p>
        </AuthForm>
      </IdentityLayout>;
    case '/register':
      return <IdentityLayout title="Create your student account" intro="Start learning with AI Buddy.">
        <AuthForm label="Create account" onSubmit={async (f) => {
          const email = String(f.get('email'));
          await post('/auth/register', {
            name: f.get('name'), email, password: confirmedPassword(f), acceptedTerms: f.has('terms'),
          });
          sessionStorage.setItem(verificationEmailKey, email);
          location.assign('/verify-email');
        }}>
          <NameField />
          <EmailField />
          <PasswordFields />
          <label className="checkbox"><input type="checkbox" name="terms" required />
            <span>I agree to the <a href="/terms">terms</a> and <a href="/privacy">privacy notice</a>.</span></label>
          <p className="form-links"><a href="/login">Already registered? Sign in</a></p>
        </AuthForm>
      </IdentityLayout>;
    case '/verify-email':
      return verifyPage(token);
    case '/forgot-password':
      return <IdentityLayout title="Reset your password" intro="We’ll email a secure link if the account exists.">
        <AuthForm label="Send reset link" onSubmit={async (f) => {
          await post('/auth/forgot-password', { email: f.get('email') });
          return 'If there is an active account for that email address, a reset link has been requested.';
        }}>
          <EmailField />
          <p className="form-links"><a href="/login">Back to sign in</a></p>
        </AuthForm>
      </IdentityLayout>;
    case '/reset-password':
      return passwordLinkPage(false, token);
    case '/activate-teacher':
      return passwordLinkPage(true, token);
    case '/terms':
    case '/privacy':
      return <IdentityLayout title={path === '/terms' ? 'Terms of use' : 'Privacy notice'}
        intro="This development site is for fictional test accounts only. Do not enter personal information."
        centered>
        <p>The institution’s approved policies must be in place before real student registration opens.</p>
        <a href="/register">Back to registration</a>
      </IdentityLayout>;
    default:
      return <IdentityLayout title="Page not available" intro="This page is not part of the current release." centered>
        <a href="/login">Back to sign in</a>
      </IdentityLayout>;
  }
}

function verifyPage(token: string | null) {
  return <IdentityLayout title={token ? 'Verify your email' : 'Check your inbox'}
    intro={token ? 'Confirm the email address for your student account.'
      : 'Open the one-time link sent to your email address.'} centered>
    {token
      ? <AuthForm label="Verify email" onSubmit={async () => {
        await post('/auth/verify-email', { token });
        sessionStorage.removeItem(verificationEmailKey);
        location.assign('/login');
      }} />
      : <AuthForm label="Resend verification" onSubmit={async (f) => {
        await post('/auth/resend-verification', { email: f.get('email') });
        return 'If verification is pending, a new link has been requested.';
      }}>
        <EmailField initial={sessionStorage.getItem(verificationEmailKey) ?? ''} />
      </AuthForm>}
    {token && <a href="/verify-email">Request a new link</a>}
  </IdentityLayout>;
}

function passwordLinkPage(teacher: boolean, token: string | null) {
  const intro = !token ? 'Open the one-time link from your email to continue.' : teacher
    ? 'Accept your administrator’s invitation to AI Buddy.' : 'Set a new password for your AI Buddy account.';
  return <IdentityLayout title={teacher ? 'Activate teacher account' : 'Choose a new password'} intro={intro}>
    {token && <AuthForm label={teacher ? 'Activate account' : 'Update password'} onSubmit={async (f) => {
      await post(teacher ? '/auth/activate-teacher' : '/auth/reset-password', {
        token, password: confirmedPassword(f),
      });
      location.assign('/login');
    }}>
      <PasswordFields firstLabel={teacher ? 'Create password' : 'New password'} />
    </AuthForm>}
    <p className="form-links"><a href={teacher ? '/login' : '/forgot-password'}>
      {teacher ? 'Back to sign in' : 'Request a new reset link'}
    </a></p>
  </IdentityLayout>;
}
