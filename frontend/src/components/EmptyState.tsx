import type { ReactNode } from 'react';
import styles from './EmptyState.module.css';

/** An empty screen is an invitation to act, not a dead end (frontend-design). */
export function EmptyState({ title, children, action }: { title: string; children?: ReactNode; action?: ReactNode }) {
  return (
    <div className={styles.wrap}>
      <div className={styles.glyph} aria-hidden="true">
        <svg width="28" height="28" viewBox="0 0 24 24" fill="none">
          <path
            d="M4 13h4l2-5 3 9 2-4h5"
            stroke="var(--ink-faint)"
            strokeWidth="1.6"
            strokeLinecap="round"
            strokeLinejoin="round"
          />
        </svg>
      </div>
      <p className={styles.title}>{title}</p>
      {children && <p className={styles.text}>{children}</p>}
      {action && <div className={styles.action}>{action}</div>}
    </div>
  );
}
