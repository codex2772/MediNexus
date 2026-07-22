import styles from './StatusChip.module.css';

/** Maps a domain status string to a clinical tone. Unknown values fall back to neutral. */
function toneFor(status: string): string {
  const s = status.toLowerCase();
  if (['active', 'paid', 'completed', 'reported', 'issued'].includes(s)) return styles.green;
  if (['pending', 'draft', 'ordered', 'partially_paid', 'booked'].includes(s)) return styles.amber;
  if (['inactive', 'cancelled', 'lost', 'critical'].includes(s)) return styles.red;
  return styles.neutral;
}

export function StatusChip({ status }: { status: string }) {
  return (
    <span className={`${styles.chip} ${toneFor(status)}`}>
      <span className={styles.dot} aria-hidden="true" />
      {status.replace(/_/g, ' ')}
    </span>
  );
}
