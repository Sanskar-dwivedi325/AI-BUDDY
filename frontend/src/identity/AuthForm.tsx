import { useId, useState } from 'react';
import type { FormEvent, ReactNode } from 'react';
import { ApiError } from './api';

type Props = {
  children?: ReactNode;
  label: string;
  submitDisabled?: boolean;
  secondaryAction?: { label: string; value: string };
  onSubmit: (fields: FormData) => Promise<string | void>;
};

export function AuthForm({ children, label, submitDisabled, secondaryAction, onSubmit }: Props) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [success, setSuccess] = useState('');

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy || submitDisabled) return;
    const fields = new FormData(event.currentTarget, (event.nativeEvent as SubmitEvent).submitter);
    setBusy(true);
    setError('');
    setSuccess('');
    try {
      const message = await onSubmit(fields);
      if (message) setSuccess(message);
    } catch (failure) {
      setError(failure instanceof ApiError || failure instanceof InputError
        ? failure.message : 'The service is unavailable. Try again.');
    } finally {
      setBusy(false);
    }
  }

  return (
    <form onSubmit={(event) => void submit(event)} aria-busy={busy}>
      <fieldset disabled={busy}>
        {children}
        {secondaryAction ? <div className="workspace-actions">
          <button type="submit" disabled={submitDisabled}>{busy ? 'Please wait…' : label}</button>
          <button type="submit" disabled={submitDisabled} className="button-outline" name="formAction" value={secondaryAction.value}>
            {secondaryAction.label}
          </button>
        </div> : <button type="submit" disabled={submitDisabled}>{busy ? 'Please wait…' : label}</button>}
      </fieldset>
      {error && <p role="alert" className="form-error">{error}</p>}
      <p role="status" className="form-status">{success}</p>
    </form>
  );
}

export class InputError extends Error {}

export function confirmedPassword(fields: FormData): string {
  const password = String(fields.get('password') ?? '');
  if (password !== fields.get('confirm')) throw new InputError('The passwords do not match.');
  if (Array.from(password).length < 12 || new TextEncoder().encode(password).length > 72) {
    throw new InputError('Use at least 12 characters and no more than 72 UTF-8 bytes.');
  }
  return password;
}

export function NameField() {
  return <label>Full name<input name="name" autoComplete="name" maxLength={120} required /></label>;
}

export const dottedEmailPattern = '[^@\\s]+@[^@\\s.]+(?:\\.[^@\\s.]+)+';
export const dottedEmailHint = 'Enter an email with a dotted domain, such as name@example.com.';

export function EmailField({ initial = '', newAddress = false }: { initial?: string; newAddress?: boolean }) {
  return <label>Email address<input name="email" type="email" autoComplete="email" defaultValue={initial}
    pattern={newAddress ? dottedEmailPattern : undefined} title={newAddress ? dottedEmailHint : undefined}
    maxLength={254} required /></label>;
}

export function PasswordFields({ firstLabel = 'Password' }: { firstLabel?: string }) {
  const hint = useId();
  return (
    <>
      <label>{firstLabel}<input name="password" type="password" autoComplete="new-password" minLength={12}
        maxLength={72} placeholder="At least 12 characters" aria-describedby={hint} required /></label>
      <small id={hint} className="password-hint">At least 12 characters.</small>
      <label>Confirm password<input name="confirm" type="password" autoComplete="new-password"
        maxLength={72} placeholder="Re-enter password" required /></label>
    </>
  );
}
