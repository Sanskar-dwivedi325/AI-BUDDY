import { afterEach, describe, expect, it, vi } from 'vitest';
import { checkReadiness } from './readiness';

afterEach(() => vi.unstubAllGlobals());

describe('local service readiness', () => {
  it('accepts a healthy API response', async () => {
    const fetchMock = vi.fn().mockResolvedValue(Response.json({ status: 'UP' }));
    vi.stubGlobal('fetch', fetchMock);
    await expect(checkReadiness()).resolves.toBe(true);
    expect(fetchMock).toHaveBeenCalledWith(
      '/actuator/health/readiness',
      expect.objectContaining({ cache: 'no-store' }),
    );
  });

  it('reports an unavailable API', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(
      Response.json({ status: 'DOWN' }, { status: 503 }),
    ));
    await expect(checkReadiness()).resolves.toBe(false);
  });

  it('does not mistake the HTML fallback for an API response', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('<!doctype html>')));
    await expect(checkReadiness()).resolves.toBe(false);
  });

  it('handles a network failure', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Connection failed')));
    await expect(checkReadiness()).resolves.toBe(false);
  });
});
