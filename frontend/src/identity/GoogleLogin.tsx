import { useEffect, useRef, useState } from 'react';
import { ApiError, post } from './api';
import type { Profile } from './api';

type GoogleIdentity = {
  initialize(options: {
    client_id: string; nonce: string; auto_select: false;
    callback: (response: { credential: string }) => void;
  }): void;
  renderButton(element: HTMLElement, options: { theme: 'outline'; size: 'large'; width: number }): void;
};
type Challenge = { clientId: string; nonce: string };

let loader: Promise<GoogleIdentity> | undefined;
function loadGoogle() {
  if (!loader) {
    loader = new Promise<GoogleIdentity>((resolve, reject) => {
      const script = document.createElement('script');
      script.src = 'https://accounts.google.com/gsi/client';
      script.async = true;
      script.referrerPolicy = 'strict-origin-when-cross-origin';
      script.onload = () => {
        const google = (window as Window & { google?: { accounts: { id: GoogleIdentity } } }).google;
        if (google?.accounts.id) resolve(google.accounts.id);
        else reject(new Error());
      };
      script.onerror = () => reject(new Error());
      document.head.append(script);
    }).catch((failure: unknown) => {
      loader = undefined;
      throw failure;
    });
  }
  return loader;
}

export function GoogleLogin({ onSuccess }: { onSuccess: (profile: Profile) => void }) {
  const target = useRef<HTMLDivElement>(null);
  const [attempt, setAttempt] = useState(0);
  const [state, setState] = useState<'loading' | 'disabled' | 'ready' | 'busy' | 'error'>('loading');
  const [error, setError] = useState('');
  useEffect(() => {
    let active = true;
    let submitted = false;
    const area = target.current;
    let refresh: number | undefined;
    function failed(failure: unknown) {
      if (!active) return;
      window.clearTimeout(refresh);
      setError(failure instanceof ApiError && failure.status < 500 ? failure.message
        : 'Google sign-in is unavailable. You can still use your password.');
      setState('error');
    }
    async function prepare() {
      const { clientId, nonce } = await post<Challenge>('/auth/google/challenge');
      if (!active || !area) return;
      if (!clientId) { setState('disabled'); return; }
      const google = await loadGoogle();
      if (!active) return;
      google.initialize({
        client_id: clientId, nonce, auto_select: false,
        callback: ({ credential }) => {
          if (!active || submitted) return;
          submitted = true;
          window.clearTimeout(refresh);
          setState('busy');
          void post<Profile>('/auth/google', { credential }).then(onSuccess).catch(failed);
        },
      });
      google.renderButton(area, { theme: 'outline', size: 'large', width: Math.min(400, area.clientWidth) });
      setState('ready');
      refresh = window.setTimeout(() => setAttempt(value => value + 1), 9 * 60_000);
    }
    // Defer the request until the login view is mounted, including React's development remount.
    const start = window.setTimeout(() => { void prepare().catch(failed); }, 0);
    return () => {
      active = false;
      window.clearTimeout(start);
      window.clearTimeout(refresh);
      area?.replaceChildren();
    };
  }, [attempt, onSuccess]);

  return <div className="google-login" hidden={state === 'disabled'}>
    {state !== 'loading' && <div className="login-divider">or</div>}
    <div ref={target} hidden={state === 'busy' || state === 'error'} />
    {state === 'busy' && <p role="status">Signing in with Google…</p>}
    {state === 'error' && <div role="alert"><p>{error}</p>
      <button type="button" className="button-outline" onClick={() => {
        setState('loading');
        setAttempt(value => value + 1);
      }}>Retry Google sign-in</button>
    </div>}
  </div>;
}
