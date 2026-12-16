import { useEffect, useState } from 'react';
import { get } from '../identity/api';

// Overview pages read at most one existing page of scoped resources, in small batches.
export function useOverviewData<T>(endpoints: string[], refreshMs?: number) {
  const key = JSON.stringify(endpoints);
  const [result, setResult] = useState<{ key: string; data: Record<string, T | null> }>();
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    let active = true;
    const paths = JSON.parse(key) as string[];
    const data: Record<string, T | null> = {};
    async function load() {
      for (let index = 0; index < paths.length && active; index += 6) {
        await Promise.all(paths.slice(index, index + 6).map(async path => {
          try { data[path] = await get<T>(path); }
          catch { data[path] = null; }
        }));
      }
      if (active) setResult({ key, data });
    }
    void load();
    return () => { active = false; };
  }, [key, attempt]);
  useEffect(() => {
    if (!refreshMs) return;
    const refresh = () => { if (!document.hidden) setAttempt(value => value + 1); };
    const timer = window.setInterval(refresh, refreshMs);
    window.addEventListener('focus', refresh);
    return () => { window.clearInterval(timer); window.removeEventListener('focus', refresh); };
  }, [refreshMs]);
  return { data: result?.key === key ? result.data : undefined, retry: () => {
    setResult(undefined);
    setAttempt(value => value + 1);
  } };
}
