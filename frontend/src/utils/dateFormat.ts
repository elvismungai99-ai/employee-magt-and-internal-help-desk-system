const DATE_FORMATTER = new Intl.DateTimeFormat('en-GB', {
  day: '2-digit',
  month: 'short',
  year: 'numeric',
});

const DATE_TIME_FORMATTER = new Intl.DateTimeFormat('en-GB', {
  day: '2-digit',
  month: 'short',
  year: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
  hour12: false,
});

const SHORT_DATE_TIME_FORMATTER = new Intl.DateTimeFormat('en-GB', {
  day: '2-digit',
  month: 'short',
  hour: '2-digit',
  minute: '2-digit',
  hour12: false,
});

function parseDateValue(value?: string | Date | null): Date | null {
  if (!value) return null;
  if (value instanceof Date) {
    return Number.isNaN(value.getTime()) ? null : value;
  }
  const isoDateOnly = /^\d{4}-\d{2}-\d{2}$/.test(value.trim());
  const parsed = isoDateOnly ? new Date(`${value.trim()}T00:00:00`) : new Date(value);
  return Number.isNaN(parsed.getTime()) ? null : parsed;
}

export function formatDate(value?: string | Date | null, fallback = '—'): string {
  const d = parseDateValue(value);
  if (!d) return fallback;
  return DATE_FORMATTER.format(d);
}

export function formatDateRange(start?: string | null, end?: string | null): string {
  if (!start) return '—';
  const startText = formatDate(start);
  if (!end || start === end) return startText;
  return `${startText} → ${formatDate(end)}`;
}

export function formatDateTime(value?: string | Date | null, fallback = '—'): string {
  const d = parseDateValue(value);
  if (!d) return fallback;
  return DATE_TIME_FORMATTER.format(d);
}

export function formatShortDateTime(value?: string | Date | null, fallback = '—'): string {
  const d = parseDateValue(value);
  if (!d) return fallback;
  return SHORT_DATE_TIME_FORMATTER.format(d);
}

export function formatDays(days?: number | string | null): string {
  const num = Number(days ?? 0);
  if (!Number.isFinite(num)) return '0 days';
  const rounded = Math.round(num * 100) / 100;
  return `${rounded} ${rounded === 1 ? 'day' : 'days'}`;
}
