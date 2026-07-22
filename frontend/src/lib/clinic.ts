/*
 * Clinic-timezone helpers. The schedule's "day" is the clinic's day, not the viewer's browser day, so
 * the availability window and labels are computed in the clinic timezone regardless of where staff sit.
 * v1 fixes this to IST (India tool, no DST) — a per-facility timezone is a follow-up when the product
 * spans zones. Kept in one place so that follow-up is a single change.
 */
export const CLINIC_TZ = 'Asia/Kolkata';
const CLINIC_OFFSET = '+05:30'; // IST — no daylight saving

/** ISO instant bounds [from, to) covering the clinic-local calendar day `dateStr` (yyyy-mm-dd). */
export function clinicDayWindow(dateStr: string): { from: string; to: string } {
  const from = new Date(`${dateStr}T00:00:00${CLINIC_OFFSET}`);
  const to = new Date(from.getTime() + 24 * 60 * 60 * 1000);
  return { from: from.toISOString(), to: to.toISOString() };
}

/** Today, in the clinic timezone, as yyyy-mm-dd. */
export function clinicToday(): string {
  return new Intl.DateTimeFormat('en-CA', { timeZone: CLINIC_TZ }).format(new Date());
}

/** Shift a yyyy-mm-dd calendar date by whole days. */
export function shiftDay(dateStr: string, days: number): string {
  const [y, m, d] = dateStr.split('-').map(Number);
  const dt = new Date(Date.UTC(y, m - 1, d));
  dt.setUTCDate(dt.getUTCDate() + days);
  return dt.toISOString().slice(0, 10);
}

/** "Wed 22 Jul 2026" for a yyyy-mm-dd day header. */
export function formatDayLabel(dateStr: string): string {
  const [y, m, d] = dateStr.split('-').map(Number);
  return new Intl.DateTimeFormat('en-IN', {
    weekday: 'short',
    day: '2-digit',
    month: 'short',
    year: 'numeric',
  }).format(new Date(Date.UTC(y, m - 1, d, 12)));
}

/** "22 Jul 2026, 09:30 am" for an appointment instant, in the clinic timezone. */
export function formatApptWhen(iso: string): string {
  return new Intl.DateTimeFormat('en-IN', {
    day: '2-digit',
    month: 'short',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    hour12: true,
    timeZone: CLINIC_TZ,
  }).format(new Date(iso));
}
