import { useEffect, useRef, useState } from 'react';
import type { ReactNode } from 'react';

export function useCarouselRotation(items: { id: number }[], rotateMs?: number, ready?: (id: number) => boolean) {
  const [selection, setSelection] = useState<{ id: number; fallback?: number }>();
  const [paused, setPaused] = useState(() => matchMedia('(prefers-reduced-motion: reduce)').matches);
  const [hovered, setHovered] = useState(false);
  const [focused, setFocused] = useState(false);
  const waiting = selection !== undefined && items.some(item => item.id === selection.id) && ready?.(selection.id) === false;
  const selectedId = waiting ? selection.fallback : selection?.id;
  const index = Math.max(0, items.findIndex(item => item.id === selectedId));
  const rotating = Boolean(rotateMs) && items.length > 1 && !paused && !hovered && !focused;
  const nextId = items.length > 1 ? items[(index + 1) % items.length].id : undefined;
  const nextReady = nextId !== undefined && (!ready || (ready(items[index].id) && ready(nextId)));
  useEffect(() => {
    if (!rotating || !nextReady || waiting || nextId === undefined) return;
    const timer = window.setInterval(() => {
      if (!document.hidden) setSelection({ id: nextId });
    }, rotateMs);
    return () => window.clearInterval(timer);
  }, [nextId, nextReady, rotateMs, rotating, waiting]);

  function move(direction: number) {
    const nextIndex = (index + direction + items.length) % items.length;
    setSelection({ id: items[nextIndex].id, fallback: items[index].id });
  }
  return { index, move, rotating, paused, togglePause: () => setPaused(value => !value), setHovered, setFocused };
}

type Rotation = ReturnType<typeof useCarouselRotation>;

export function DashboardSlides<T extends { id: number }>({ items, label, children, rotation }: {
  items: T[]; label: string; children: (item: T) => ReactNode; rotation?: Rotation;
}) {
  const standalone = useCarouselRotation(items);
  const { index, move, rotating, paused, togglePause, setHovered, setFocused } = rotation ?? standalone;
  const start = useRef<{ x: number; y: number } | null>(null);
  const selected = items[index];
  if (!selected) return null;

  return <div className="dashboard-slides" role="region" aria-label={label}
    onMouseEnter={() => setHovered(true)} onMouseLeave={() => setHovered(false)}
    onFocusCapture={() => setFocused(true)}
    onBlurCapture={event => { if (!event.currentTarget.contains(event.relatedTarget)) setFocused(false); }}>
    <div className="dashboard-slide" onTouchStart={event => {
      const touch = event.touches[0];
      start.current = { x: touch.clientX, y: touch.clientY };
    }} onTouchCancel={() => { start.current = null; }} onTouchEnd={event => {
      const origin = start.current;
      start.current = null;
      if (!origin || items.length < 2) return;
      const touch = event.changedTouches[0];
      const distance = touch.clientX - origin.x;
      if (Math.abs(distance) > 45 && Math.abs(distance) > Math.abs(touch.clientY - origin.y)) move(distance < 0 ? 1 : -1);
    }}>
      {children(selected)}
    </div>
    {items.length > 1 && <div className="dashboard-slide-controls">
      <button type="button" aria-label={`Previous ${label}`} onClick={() => move(-1)}>‹</button>
      <span aria-live={rotating ? 'off' : 'polite'}>{index + 1} / {items.length}</span>
      <button type="button" aria-label={`Next ${label}`} onClick={() => move(1)}>›</button>
      {rotation && <button type="button" aria-label={`${paused ? 'Resume' : 'Pause'} ${label} rotation`}
        onClick={togglePause}>{paused ? '▶' : 'Ⅱ'}</button>}
    </div>}
  </div>;
}
