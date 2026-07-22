import type { ReactNode } from 'react';
import styles from './Banner.module.css';

type Tone = 'error' | 'success' | 'info' | 'warning';

/**
 * Page/section-level status message for outcomes that aren't tied to one field: a 403 authorization
 * notice, a 409 conflict, a save confirmation. Loud on purpose — a silent failure on a patient record
 * is worse than a visible one (ADR-0027 Step 5).
 */
export function Banner({ tone, title, children }: { tone: Tone; title?: string; children?: ReactNode }) {
  return (
    <div className={`${styles.banner} ${styles[tone]}`} role={tone === 'error' ? 'alert' : 'status'}>
      <span className={styles.dot} aria-hidden="true" />
      <div className={styles.body}>
        {title && <p className={styles.title}>{title}</p>}
        {children && <div className={styles.text}>{children}</div>}
      </div>
    </div>
  );
}
