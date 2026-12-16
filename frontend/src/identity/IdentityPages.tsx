import { useEffect, useState } from 'react';
import type { ReactNode } from 'react';
import logo from '../assets/ai-buddy-logo-transparent.png';
import illustration from '../assets/course-ml-reference.png';
import { AuthForm, confirmedPassword, EmailField, NameField, PasswordFields } from './AuthForm';
import { ApiError, homeFor, post } from './api';
import type { Profile } from './api';
import { ThemeToggle } from '../ThemeToggle';
import { GoogleLogin } from './GoogleLogin';

function finishLogin(profile: Profile) {
  if (profile.displacedDevice) sessionStorage.setItem('ai-buddy-displaced-device', profile.displacedDevice);
  else sessionStorage.removeItem('ai-buddy-displaced-device');
  const next = new URLSearchParams(location.search).get('next');
  const home = homeFor(profile.role);
  const destination = next?.startsWith('/') ? URL.parse(next, location.origin) : null;
  const scoped = destination && destination.origin === location.origin && (
    destination.pathname.startsWith(`${home}/`) || destination.pathname === home ||
    ['/maintenance', '/notifications', '/account/profile', '/account/security'].includes(destination.pathname)
  );
  location.assign(scoped ? destination.href : home);
}

const verificationEmailKey = 'ai-buddy-verification-email';
const linkPaths = ['/verify-email', '/activate-teacher', '/activate-admin', '/reset-password'];
function tokenFromLocation(path: string) {
  if (!linkPaths.includes(path)) return null;
  const token = new URLSearchParams(location.hash.slice(1)).get('token');
  return token && /^[A-Za-z0-9_-]{43}$/.test(token) ? token : null;
}

type LayoutProps = {
  title: string;
  intro?: string;
  children: ReactNode;
  centered?: boolean;
  catalog?: boolean;
};

export function IdentityLayout({ title, intro, children, centered = false, catalog = false }: LayoutProps) {
  return (
    <>
      <header className="identity-header">
        <a href="/"><img src={logo} alt="AI Buddy" /></a>
        <nav className="workspace-actions" aria-label="Account">
          <a href="/courses">Courses</a>{catalog && <a href="/certificates/verify">Verify certificate</a>}
          <a className="button-outline" href="/login">Sign in</a><ThemeToggle />
        </nav>
      </header>
      <main className={centered ? 'identity-page centered' : catalog ? 'identity-page catalog-landing' : 'identity-page'}>
        {!centered && <aside className="identity-aside" aria-label="AI Buddy">
          <img className="aside-logo" src={logo} alt="" />
          <p className="aside-title">Learn at your pace.</p>
          <p className="aside-copy">Your courses, live lectures and learning progress. All in one place.</p>
          <img className="aside-illustration" src={illustration} alt="" />
        </aside>}
        <section className="identity-card" aria-labelledby="identity-title">
          <h1 id="identity-title">{title}</h1>
          {intro && <p className="intro">{intro}</p>}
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
          finishLogin(profile);
        }}>
          {new URLSearchParams(location.search).get('session') === 'ended' &&
            <p role="status">Your session ended. Sign in again to continue.</p>}
          <EmailField />
          <label>Password<input type="password" name="password" autoComplete="current-password" maxLength={72}
            placeholder="Enter password"
            required /></label>
          <p className="form-links"><a href="/forgot-password">Forgot password?</a>
            <a href="/register">New student? Create an account</a>
            <a href="/courses">Browse courses</a></p>
        </AuthForm>
        <GoogleLogin onSuccess={finishLogin} />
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
          <EmailField newAddress />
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
    case '/activate-admin':
      return <IdentityLayout title="Activate administrator account"
        intro={token ? 'Enter the temporary password from your invitation, then choose a different password.'
          : 'Open the one-time link in your administrator invitation. If it has expired, ask an administrator to resend it.'}>
        {token && <AuthForm label="Activate administrator account" onSubmit={async fields => {
          try {
            await post('/auth/activate-admin', {
              token, temporaryPassword: fields.get('temporaryPassword'), password: confirmedPassword(fields),
            });
          } catch (error) {
            if (error instanceof ApiError && error.code === 'INVALID_LINK') {
              throw new ApiError(error.status, 'This invitation is no longer valid. If you already activated your account, sign in. Otherwise, ask an administrator to resend the invitation, then use the newest link and temporary password.');
            }
            throw error;
          }
          location.assign('/login');
        }}>
          <label>Temporary password<input type="password" autoComplete="current-password" name="temporaryPassword"
            maxLength={72} required /></label>
          <PasswordFields firstLabel="New password" />
        </AuthForm>}
        <p className="form-links"><a href="/login">Back to sign in</a></p>
      </IdentityLayout>;
    case '/terms':
      return <IdentityLayout title="Terms and Conditions" centered>
        <div className="site-info">
          <section>
            <h2>Institutional terms</h2>
            <p>The institution’s approved terms are not available on this site. Contact your institution’s AI Buddy
              administrator for the terms that apply to your account.</p>
            <a href="/contact">Contact and account help</a>
          </section>
          <section>
            <h2>Related information</h2>
            <a href="/privacy">Privacy Policy</a>{' '}<a href="/about">About AI Buddy</a>
          </section>
        </div>
      </IdentityLayout>;
    case '/privacy':
      return <IdentityLayout title="Privacy Policy" intro="How information is used in the AI Buddy preview." centered>
        <div className="site-info">
          <section>
            <h2>Accounts and course activity</h2>
            <p>AI Buddy stores account details and course activity such as enrollments, attendance, submissions,
              feedback, and messages so it can provide the learning workspace.</p>
          </section>
          <section>
            <h2>Who can see course records</h2>
            <p>Access depends on your account role and course membership. Private recordings and submissions
              are only available to authorized accounts.</p>
          </section>
          <section>
            <h2>Preview use</h2>
            <p>Use fictional data in this preview. The institution’s approved privacy policy and retention rules
              must be in place before real student registration opens.</p>
            <a href="/contact">Ask a privacy question</a>
          </section>
        </div>
      </IdentityLayout>;
    case '/about':
      return <IdentityLayout title="About Us" intro="AI Buddy is a web-based learning workspace." centered>
        <div className="site-info">
          <section>
            <h2>For students</h2>
            <p>Students can create an account and enroll in open courses for free. The course workspace brings together
              recorded lessons, live schedules, attendance, assignments, quizzes, and certificates.</p>
            <a href="/courses">Browse courses</a>
          </section>
          <section>
            <h2>For teachers and administrators</h2>
            <p>Administrators invite teachers and assign them to courses. Teachers share course content, manage live
              sessions, and give feedback to enrolled students.</p>
            <a href="/login">Sign in to your workspace</a>
          </section>
          <section>
            <h2>Course conversations</h2>
            <p>Discussions are shared with course participants. Messages are private between a student and an assigned teacher.</p>
            <a href="/contact">Find help</a>
          </section>
        </div>
      </IdentityLayout>;
    case '/contact':
      return <IdentityLayout title="Contact Us" intro="Find the right place to ask for help." centered>
        <div className="site-info">
          <section>
            <h2>Course questions</h2>
            <p>Open Messages in your course for a private question, or use Course Discussions for a question the whole
              course can learn from.</p>
            <a href="/login">Sign in to use Messages</a>
          </section>
          <section>
            <h2>Account, access, or privacy help</h2>
            <p>For enrollment access, account changes, or privacy requests, contact your institution’s AI Buddy
              administrator. Signed-in teachers can reach the administrator through Teacher support.</p>
            <a href="/forgot-password">Reset your password</a>{' '}
            <a href="/login">Sign in for support</a>
          </section>
        </div>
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
