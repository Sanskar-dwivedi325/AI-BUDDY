import { afterEach, describe, expect, it, vi } from 'vitest';
import { confirmedPassword } from './AuthForm';
import { get, homeFor, post } from './api';

afterEach(() => vi.unstubAllGlobals());

describe('identity API client', () => {
  it('retrieves a fresh CSRF token and includes it in the same-origin mutation', async () => {
    const fetch = vi.fn()
      .mockResolvedValueOnce(Response.json({ headerName: 'X-CSRF-TOKEN', token: 'test-token' }))
      .mockResolvedValueOnce(new Response(null, { status: 204 }));
    vi.stubGlobal('fetch', fetch);
    await expect(post('/auth/verify-email', { token: 'email-token' })).resolves.toBeUndefined();
    expect(fetch).toHaveBeenNthCalledWith(1, '/api/v1/auth/csrf', { credentials: 'same-origin' });
    expect(fetch).toHaveBeenNthCalledWith(2, '/api/v1/auth/verify-email', {
      credentials: 'same-origin',
      method: 'POST',
      headers: { 'X-CSRF-TOKEN': 'test-token', 'Content-Type': 'application/json' },
      body: '{"token":"email-token"}',
    });
  });

  it('preserves an authorization failure without treating it as a role success', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(null, { status: 403 })));
    await expect(get('/admin/session')).rejects.toMatchObject({ status: 403 });
  });

  it('routes only by the identity returned from the server', () => {
    expect(homeFor('STUDENT')).toBe('/student');
    expect(homeFor('TEACHER')).toBe('/teacher');
    expect(homeFor('ADMIN')).toBe('/admin');
  });
});

describe('password confirmation', () => {
  function fields(password: string, confirm: string) {
    const form = new FormData();
    form.set('password', password);
    form.set('confirm', confirm);
    return form;
  }

  it('rejects a mismatch and avoids bcrypt’s byte boundary', () => {
    expect(() => confirmedPassword(fields('test passphrase', 'different passphrase'))).toThrow('do not match');
    const largePassword = '🔑'.repeat(19);
    expect(() => confirmedPassword(fields(largePassword, largePassword))).toThrow('72 UTF-8 bytes');
    expect(confirmedPassword(fields('test passphrase', 'test passphrase'))).toBe('test passphrase');
  });
});
