import { useId, type ReactNode } from 'react';
import styles from './Field.module.css';

interface FieldProps {
  label: string;
  error?: string;
  hint?: string;
  required?: boolean;
  /** Render prop so any control (input/select) gets the wired id + aria-invalid. */
  children: (props: { id: string; 'aria-invalid': boolean; 'aria-describedby'?: string }) => ReactNode;
}

/**
 * Label + control + inline error, wired for accessibility. Field errors render right under the input
 * (ADR-0027 Step 5) so a validation problem shows on the field it belongs to, not in a distant banner.
 */
export function Field({ label, error, hint, required, children }: FieldProps) {
  const id = useId();
  const msgId = `${id}-msg`;
  const describedBy = error || hint ? msgId : undefined;

  return (
    <div className={styles.field}>
      <label htmlFor={id} className={styles.label}>
        {label}
        {required && <span className={styles.req} aria-hidden="true">*</span>}
      </label>
      {children({ id, 'aria-invalid': Boolean(error), 'aria-describedby': describedBy })}
      {error ? (
        <p id={msgId} className={styles.error} role="alert">
          {error}
        </p>
      ) : hint ? (
        <p id={msgId} className={styles.hint}>
          {hint}
        </p>
      ) : null}
    </div>
  );
}
