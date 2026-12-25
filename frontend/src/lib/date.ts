type DateInput = string | Date | number;

function toDate(input: DateInput): Date {
  if (input instanceof Date) return input;

  if (typeof input === 'number') {
    return new Date(input < 1e12 ? input * 1000 : input);
  }

  // Numeric string (epoch seconds or milliseconds)
  if (/^\d+(\.\d+)?$/.test(input)) {
    const num = Number.parseFloat(input);
    return new Date(num < 1e12 ? num * 1000 : num);
  }

  // ISO string — append 'Z' if no timezone info
  if (!input.endsWith('Z') && !input.includes('+')) {
    return new Date(`${input}Z`);
  }

  return new Date(input);
}

/** Short date: "Jan 15, 2024" */
export function formatDate(input: DateInput): string {
  const date = toDate(input);
  if (Number.isNaN(date.getTime())) return String(input);
  return date.toLocaleDateString(undefined, {
    year: 'numeric',
    month: 'short',
    day: 'numeric',
  });
}

/** Date + time: "Jan 15, 2024, 02:30 PM" */
export function formatDateTime(input: DateInput): string {
  const date = toDate(input);
  if (Number.isNaN(date.getTime())) return String(input);
  return date.toLocaleString(undefined, {
    year: 'numeric',
    month: 'short',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

/** Month + year from "YYYY-MM" string: "January 2024" */
export function formatYearMonth(yearMonth: string): string {
  const [year, month] = yearMonth.split('-');
  const date = new Date(parseInt(year), parseInt(month) - 1);
  return date.toLocaleDateString(undefined, {
    year: 'numeric',
    month: 'long',
  });
}

/** Compact relative time: "just now", "5m ago", "3d ago", falls back to formatDate */
export function formatRelativeTime(input: DateInput): string {
  const date = toDate(input);
  if (Number.isNaN(date.getTime())) return String(input);

  const now = Date.now();
  const diffMs = now - date.getTime();
  if (diffMs < 0) return 'Just now';
  const diffSec = Math.floor(diffMs / 1000);
  if (diffSec < 60) return 'Just now';
  const diffMin = Math.floor(diffSec / 60);
  if (diffMin < 60) return `${diffMin}m ago`;
  const diffHr = Math.floor(diffMin / 60);
  if (diffHr < 24) return `${diffHr}h ago`;
  const diffDays = Math.floor(diffHr / 24);
  if (diffDays < 7) return `${diffDays}d ago`;
  return formatDate(input);
}

/** Future countdown: "in 2d 5h", "in 30 minutes", "Expired" */
export function formatCountdown(input: DateInput): string {
  const date = toDate(input);
  if (Number.isNaN(date.getTime())) return String(input);

  const diffMs = date.getTime() - Date.now();
  if (diffMs <= 0) return 'Expired';

  const diffMins = Math.floor(diffMs / 60000);
  const diffHours = Math.floor(diffMs / 3600000);
  const diffDays = Math.floor(diffMs / 86400000);

  if (diffDays >= 1) {
    const remainingHours = Math.floor((diffMs % 86400000) / 3600000);
    return `in ${diffDays}d ${remainingHours}h`;
  }
  if (diffHours >= 1) {
    const remainingMins = Math.floor((diffMs % 3600000) / 60000);
    return `in ${diffHours}h ${remainingMins}m`;
  }
  return `in ${diffMins} minute${diffMins === 1 ? '' : 's'}`;
}

/** Expiry display: "Expired", "Today", "Tomorrow", "5 days" */
export function formatExpiration(input: DateInput): string {
  const date = toDate(input);
  const now = new Date();
  const diffMs = date.getTime() - now.getTime();
  const diffDays = Math.ceil(diffMs / (1000 * 60 * 60 * 24));

  if (diffDays < 0) return 'Expired';
  if (diffDays === 0) return 'Today';
  if (diffDays === 1) return 'Tomorrow';
  return `${diffDays} days`;
}
