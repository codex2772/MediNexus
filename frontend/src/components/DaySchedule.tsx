import type { ReactNode } from 'react';
import styles from './DaySchedule.module.css';

export type SlotTone = 'open' | 'booked' | 'past';

export interface ScheduleSlot {
  id: string;
  startAt: string; // ISO instant
  endAt: string; // ISO instant
  tone: SlotTone;
}

interface Props<T extends ScheduleSlot> {
  slots: T[];
  /** Clinic timezone the times are read in (India tool → Asia/Kolkata). */
  timeZone: string;
  /** Middle content per slot — e.g. "Open", or a booked patient's name. */
  renderLabel: (slot: T) => ReactNode;
  /** Trailing action per slot — e.g. a Book button (omitted when none). */
  renderAction?: (slot: T) => ReactNode;
}

function fmtTime(iso: string, timeZone: string): string {
  return new Intl.DateTimeFormat('en-IN', {
    hour: '2-digit',
    minute: '2-digit',
    hour12: true,
    timeZone,
  }).format(new Date(iso));
}

/**
 * A single provider's day as a vertical time-line of slots — the scheduling slice's non-tabular layout,
 * added to the shared set (ADR-0027). A schedule reads worse as a DataTable: the salient axis is time and
 * the salient property is a slot's state, so each slot is a tone-keyed time block, not a table row. Kept
 * generic ({@link ScheduleSlot} + render props) so any calendar-like module (rooms, resources) reuses it.
 */
export function DaySchedule<T extends ScheduleSlot>({ slots, timeZone, renderLabel, renderAction }: Props<T>) {
  return (
    <ol className={styles.list}>
      {slots.map((slot) => (
        <li key={slot.id} className={`${styles.row} ${styles[slot.tone]}`}>
          <div className={`${styles.time} mono`}>
            <span className={styles.start}>{fmtTime(slot.startAt, timeZone)}</span>
            <span className={styles.end}>{fmtTime(slot.endAt, timeZone)}</span>
          </div>
          <div className={styles.block}>
            <span className={styles.dot} aria-hidden="true" />
            <div className={styles.label}>{renderLabel(slot)}</div>
            {renderAction && <div className={styles.action}>{renderAction(slot)}</div>}
          </div>
        </li>
      ))}
    </ol>
  );
}
