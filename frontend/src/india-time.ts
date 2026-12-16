export const indiaTimeZone = 'Asia/Kolkata';

const date = new Intl.DateTimeFormat('en-IN', { timeZone: indiaTimeZone, dateStyle: 'medium' });
const dateTime = new Intl.DateTimeFormat('en-IN', {
  timeZone: indiaTimeZone, dateStyle: 'medium', timeStyle: 'short',
});
const offset = '+05:30';
const offsetMilliseconds = (5 * 60 + 30) * 60_000;

export function formatIndiaDate(value: string): string {
  return date.format(new Date(value));
}

export function formatIndiaTime(value: string): string {
  return `${dateTime.format(new Date(value))} IST`;
}

export function indiaDateTimeInput(value?: string | null): string | undefined {
  if (!value) return undefined;
  return new Date(Date.parse(value) + offsetMilliseconds).toISOString().slice(0, 16);
}

export function parseIndiaDateTime(value: FormDataEntryValue | null): string | undefined {
  if (typeof value !== 'string' || !/^\d{4}-\d\d-\d\dT\d\d:\d\d$/.test(value)) return undefined;
  const instant = new Date(value + offset);
  if (!Number.isFinite(instant.getTime())) return undefined;
  const iso = instant.toISOString();
  return indiaDateTimeInput(iso) === value ? iso : undefined;
}
