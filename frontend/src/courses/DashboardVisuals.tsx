import { useEffect, useId, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import type { LucideIcon } from 'lucide-react';

type Metric = { icon: LucideIcon; label: string; value: ReactNode; href?: string };

export function OverviewBand({ title, description, metrics, tone = 'light', artwork }: {
  title: string; description: string; metrics: Metric[]; tone?: 'light' | 'accent'; artwork: string;
}) {
  return <section className="overview-band" data-tone={tone} aria-label={title}>
    <div className="overview-intro"><img src={artwork} alt="" /><div><h2>{title}</h2><p>{description}</p></div></div>
    <dl className="overview-metrics">{metrics.map(({ icon: Icon, label, value, href }) => <div key={label}>
      <span className="overview-icon" aria-hidden="true"><Icon size={22} /></span><div>
        <dt>{href ? <a href={href}>{label}</a> : label}</dt><dd>{value ?? '—'}</dd>
      </div>
    </div>)}</dl>
  </section>;
}

export function percent(count: number, total: number) {
  return total > 0 ? `${Math.round(100 * count / total)}%` : '—';
}

export type TrendPoint = { label: string; value: number };

export function TrendChart({ title, description, points, maximum, suffix = '', empty, actions }: {
  title: string; description?: string; points: TrendPoint[]; maximum?: number; suffix?: string; empty: string; actions?: ReactNode;
}) {
  const titleId = useId();
  const canvas = useRef<HTMLCanvasElement>(null);
  const [selected, setSelected] = useState<number>();
  const index = Math.min(selected ?? points.length - 1, points.length - 1);
  const current = points[index];
  const top = maximum ?? Math.max(1, ...points.map(point => point.value));
  useEffect(() => {
    const element = canvas.current;
    const ctx = element?.getContext('2d');
    if (!element || !ctx) return;
    function paint() {
      if (!element || !ctx) return;
      const { width, height } = element.getBoundingClientRect();
      if (!width || !height) return;
      const ratio = devicePixelRatio || 1;
      element.width = Math.round(width * ratio);
      element.height = Math.round(height * ratio);
      ctx.scale(ratio, ratio);
      const styles = getComputedStyle(element);
      const accent = styles.getPropertyValue('--chart-primary').trim();
      const bottom = height - 23;
      const left = 39;
      const right = width - 12;
      const y = (value: number) => bottom - (bottom - 13) * value / top;
      const x = (position: number) => left + (right - left) * position / Math.max(1, points.length - 1);
      ctx.font = '11px "Segoe UI", sans-serif';
      ctx.textBaseline = 'middle';
      for (const tick of new Set(Array.from({ length: 6 }, (_, i) => Math.round(top * i / 5)))) {
        const row = y(tick);
        ctx.strokeStyle = styles.getPropertyValue('--line').trim();
        ctx.setLineDash([3, 3]);
        ctx.beginPath();
        ctx.moveTo(left, row);
        ctx.lineTo(right, row);
        ctx.stroke();
        ctx.fillStyle = styles.getPropertyValue('--muted').trim();
        ctx.fillText(`${Number(tick.toFixed(1))}${suffix}`, 1, row, left - 5);
      }
      ctx.setLineDash([]);
      const gradient = ctx.createLinearGradient(0, 13, 0, bottom);
      gradient.addColorStop(0, accent + '48');
      gradient.addColorStop(1, accent + '08');
      ctx.beginPath();
      points.forEach((point, position) => {
        if (position === 0) ctx.moveTo(x(position), y(point.value));
        else ctx.lineTo(x(position), y(point.value));
      });
      ctx.strokeStyle = accent;
      ctx.lineWidth = 2;
      ctx.stroke();
      ctx.lineTo(x(points.length - 1), bottom);
      ctx.lineTo(left, bottom);
      ctx.closePath();
      ctx.fillStyle = gradient;
      ctx.fill();
      const stride = Math.max(1, Math.ceil(points.length / Math.max(1, Math.floor((width - left) / 48))));
      points.forEach((point, position) => {
        if (position !== index && position % stride !== 0 && position !== points.length - 1) return;
        ctx.fillStyle = position === index ? accent : styles.getPropertyValue('--surface').trim();
        ctx.beginPath();
        ctx.arc(x(position), y(point.value), position === index ? 3.8 : 2.8, 0, 2 * Math.PI);
        ctx.fill();
        ctx.stroke();
        if (position % stride === 0) {
          ctx.fillStyle = styles.getPropertyValue('--muted').trim();
          ctx.textAlign = 'center';
          ctx.fillText(point.label.replace(/\s\d{4}$/, ''), Math.min(width - 21, x(position)), height - 8, 44);
        }
      });
    }
    const resize = new ResizeObserver(paint);
    const theme = new MutationObserver(paint);
    resize.observe(element);
    theme.observe(document.documentElement, { attributes: true, attributeFilter: ['data-theme'] });
    paint();
    return () => { resize.disconnect(); theme.disconnect(); };
  }, [points, top, index, suffix]);

  return <figure className="workspace-panel trend-card" aria-labelledby={titleId}>
    <header className="panel-heading"><h2 id={titleId}>{title}</h2>{actions}</header>
    {description && <p className="trend-description muted">{description}</p>}
    {current ? <>
      <p className="trend-value" aria-live="polite"><strong>{current.value.toLocaleString()}{suffix}</strong> {current.label}</p>
      <canvas ref={canvas} aria-hidden="true" onPointerMove={event => {
        const bounds = event.currentTarget.getBoundingClientRect();
        const step = Math.round((event.clientX - bounds.left - 39) * (points.length - 1) / Math.max(1, bounds.width - 51));
        setSelected(Math.min(points.length - 1, Math.max(0, step)));
      }} />
      <div className="trend-range">
        <span>{points[0].label}</span>
        {points.length > 1 && <input type="range" min={0} max={points.length - 1} value={index}
          aria-label={`Explore ${title.toLowerCase()}`} aria-valuetext={`${current.label}: ${current.value}${suffix}`}
          onChange={event => setSelected(Number(event.target.value))} />}
        {points.length > 1 && <span>{points.at(-1)?.label}</span>}
      </div>
    </> : <p className="muted">{empty}</p>}
  </figure>;
}
