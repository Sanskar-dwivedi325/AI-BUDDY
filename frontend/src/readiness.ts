export async function checkReadiness(): Promise<boolean> {
  try {
    const response = await fetch('/actuator/health/readiness', {
      cache: 'no-store',
      headers: { Accept: 'application/json' },
      signal: AbortSignal.timeout(5_000),
    });
    if (!response.ok) return false;

    const body: unknown = await response.json();
    return typeof body === 'object' && body !== null
      && 'status' in body && body.status === 'UP';
  } catch {
    return false;
  }
}
