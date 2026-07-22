import { useMemo } from 'react';
import { Link } from 'react-router-dom';
import { ApiError } from '../../api/errors';
import { StatusChip } from '../../components/StatusChip';
import { Spinner } from '../../components/Spinner';
import { formatApptWhen } from '../../lib/clinic';
import { useProviders, usePatientAppointments } from './useScheduling';
import styles from './PatientAppointments.module.css';

/**
 * A patient's appointments, rendered inside the patient detail "Care activity" area. This is the wiring
 * the foundation session designed for: last slice the detail page had placeholder cards; this replaces the
 * Appointments one with real scheduling data — the patients feature consuming the scheduling feature,
 * proving the detail page grows the way it was meant to (ADR-0027).
 */
export function PatientAppointments({ patientId }: { patientId: string }) {
  const apptQ = usePatientAppointments(patientId);
  const providersQ = useProviders();

  const providerName = useMemo(() => {
    const map = new Map((providersQ.data ?? []).map((p) => [p.providerUserId, p.name]));
    return (id: string | undefined) => (id ? map.get(id) ?? 'Provider' : 'Provider');
  }, [providersQ.data]);

  const appts = apptQ.data ?? [];

  return (
    <section className={styles.card}>
      <div className={styles.head}>
        <span className="eyebrow">Appointments</span>
        <Link to="/schedule" className={styles.manage}>
          Open schedule →
        </Link>
      </div>

      {apptQ.isLoading ? (
        <Spinner label="Loading appointments" />
      ) : apptQ.isError ? (
        apptQ.error instanceof ApiError && apptQ.error.isForbidden ? (
          <p className={styles.note}>You don’t have access to appointments.</p>
        ) : (
          <p className={styles.note}>Couldn’t load appointments.</p>
        )
      ) : appts.length === 0 ? (
        <p className={styles.note}>No appointments yet.</p>
      ) : (
        <ul className={styles.list}>
          {appts.map((a) => (
            <li key={a.id} className={styles.row}>
              <span className={`mono ${styles.when}`}>{a.startAt ? formatApptWhen(a.startAt) : '—'}</span>
              <span className={styles.provider}>{providerName(a.providerUserId ?? undefined)}</span>
              <StatusChip status={a.state ?? 'unknown'} />
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
