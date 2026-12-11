import { useEffect, useState } from 'react';

const storageKey = 'ai-buddy-theme';
type Theme = 'light' | 'dark';

function savedTheme(): Theme | undefined {
  try {
    const value = localStorage.getItem(storageKey);
    if (value === 'light' || value === 'dark') return value;
  } catch {
    // Browsers can block storage; the current page still supports the toggle.
  }
}

export function ThemeToggle() {
  const [theme, setTheme] = useState<Theme>(() => document.documentElement.dataset.theme === 'dark' ? 'dark' : 'light');
  useEffect(() => {
    const media = matchMedia('(prefers-color-scheme: dark)');
    function update() {
      const next = savedTheme() ?? (media.matches ? 'dark' : 'light');
      document.documentElement.dataset.theme = next;
      setTheme(next);
    }
    media.addEventListener('change', update);
    window.addEventListener('storage', update);
    return () => {
      media.removeEventListener('change', update);
      window.removeEventListener('storage', update);
    };
  }, []);

  const label = theme === 'dark' ? 'Switch to light mode' : 'Switch to dark mode';
  return <button type="button" className="theme-toggle" aria-label={label} title={label} onClick={() => {
    const next = theme === 'dark' ? 'light' : 'dark';
    try { localStorage.setItem(storageKey, next); } catch { /* Keep the current-page choice. */ }
    document.documentElement.dataset.theme = next;
    setTheme(next);
  }}>
    <span aria-hidden="true">{theme === 'dark' ? '☀' : '☾'}</span>
  </button>;
}
