import { useEffect, useState } from 'react';
import { get } from '../identity/api';

const notificationChange = 'ai-buddy-notifications-changed';

export function refreshNotificationBell() {
  window.dispatchEvent(new Event(notificationChange));
}

export function NotificationBell({ current }: { current: boolean }) {
  const [unread, setUnread] = useState(false);
  useEffect(() => {
    let request = 0;
    let mounted = true;
    async function refresh() {
      if (document.hidden) return;
      const snapshot = ++request;
      try {
        const status = await get<{ unread: boolean }>('/notifications/unread');
        if (mounted && snapshot === request) setUnread(status.unread);
      } catch {
        // Keep the last known state during a temporary network outage.
      }
    }
    void refresh();
    const timer = window.setInterval(() => void refresh(), 30_000);
    window.addEventListener(notificationChange, refresh);
    document.addEventListener('visibilitychange', refresh);
    return () => {
      mounted = false;
      window.clearInterval(timer);
      window.removeEventListener(notificationChange, refresh);
      document.removeEventListener('visibilitychange', refresh);
    };
  }, []);

  return <a href="/notifications" className="notification-bell" title="Notifications"
    aria-label={unread ? 'Notifications, unread updates' : 'Notifications'}
    aria-current={current ? 'page' : undefined}>
    <span className="bell-icon" aria-hidden="true" />
    {unread && <span className="bell-dot" aria-hidden="true" />}
  </a>;
}
