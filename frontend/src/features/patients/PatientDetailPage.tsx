import { Link, useLocation, useParams } from 'react-router-dom';
import { ApiError } from '../../api/errors';
import { PageHeader } from '../../components/PageHeader';
import { Banner } from '../../components/Banner';
import { Spinner } from '../../components/Spinner';
import { StatusChip } from '../../components/StatusChip';
import { EmptyState } from '../../components/EmptyState';
import { ageFrom, formatDate, formatDateTime, initials, titleCase } from '../../lib/format';
import { PatientAppointments } from '../scheduling/PatientAppointments';
import { usePatient } from './usePatients';
import styles from './PatientDetailPage.module.css';

interface DetailState {
  justRegistered?: boolean;
}

// Appointments is now LIVE (wired to the scheduling slice, ADR-0027); the rest stay honest placeholders
// so the layout the next modules slot into is visible now.
const FUTURE_SECTIONS = [
  { label: 'Encounters', note: 'Clinical visits — Encounter module' },
  { label: 'Invoices & payments', note: 'Billing module' },
];

export function PatientDetailPage() {
  const { id } = useParams<{ id: string }>();
  const location = useLocation();
  const justRegistered = (location.state as DetailState | null)?.justRegistered ?? false;
  const { data: patient, isLoading, isError, error } = usePatient(id);

  return (
    <div>
      <PageHeader eyebrow={<Link to="/patients" className={styles.crumb}>← Patients</Link>} title="Patient record" />

      {isLoading ? (
        <Spinner label="Loading record" />
      ) : isError ? (
        error instanceof ApiError && error.isNotFound ? (
          <EmptyState title="Patient not found" action={<Link to="/patients">Back to patients</Link>}>
            This record doesn’t exist, or isn’t part of your clinic.
          </EmptyState>
        ) : error instanceof ApiError && error.isForbidden ? (
          <Banner tone="warning" title="You don’t have access to this record" />
        ) : (
          <Banner tone="error" title="Couldn’t load this record">
            {error instanceof Error ? error.message : 'Please try again.'}
          </Banner>
        )
      ) : patient ? (
        <>
          {justRegistered && (
            <div className={styles.successRow}>
              <Banner tone="success" title="Patient registered">
                <span className="mono">{patient.mrn}</span> was created and added to the clinic’s records.
              </Banner>
            </div>
          )}

          {/* --- Signature: the patient banner, read like a chart header --- */}
          <section
            className={styles.banner}
            data-status={(patient.status ?? 'unknown').toLowerCase()}
          >
            <div className={styles.avatar} aria-hidden="true">
              {initials(patient.fullName ?? '?')}
            </div>
            <div className={styles.identity}>
              <div className={styles.nameRow}>
                <h2 className={styles.name}>{patient.fullName}</h2>
                <StatusChip status={patient.status ?? 'unknown'} />
              </div>
              <div className={styles.mrnRow}>
                <span className="eyebrow">MRN</span>
                <span className={`mono ${styles.mrn}`}>{patient.mrn}</span>
              </div>
            </div>

            <dl className={styles.vitals}>
              <Vital label="Phone" mono value={patient.phone ?? '—'} />
              <Vital label="Gender" value={titleCase(patient.gender)} />
              <Vital label="Age" mono value={ageFrom(patient.dateOfBirth)} />
              <Vital label="Date of birth" mono value={formatDate(patient.dateOfBirth)} />
            </dl>
          </section>

          <div className={styles.meta}>
            <MetaItem label="Registered" value={formatDateTime(patient.createdAt)} />
            <MetaItem label="Facility" value={patient.facilityId ? patient.facilityId.slice(0, 8) : '—'} mono />
            <MetaItem label="Patient ID" value={patient.id ? patient.id.slice(0, 8) : '—'} mono />
          </div>

          {/* --- Care activity: Appointments is live; the rest grow in as their modules land --- */}
          <section className={styles.care}>
            <p className="eyebrow" style={{ marginBottom: '0.75rem' }}>Care activity</p>
            {patient.id && (
              <div className={styles.appts}>
                <PatientAppointments patientId={patient.id} />
              </div>
            )}
            <div className={styles.futureGrid}>
              {FUTURE_SECTIONS.map((s) => (
                <div key={s.label} className={styles.futureCard}>
                  <div className={styles.futureHead}>
                    <span className={styles.futureLabel}>{s.label}</span>
                    <span className={styles.futureTag}>Soon</span>
                  </div>
                  <p className={styles.futureNote}>{s.note}</p>
                </div>
              ))}
            </div>
          </section>
        </>
      ) : null}
    </div>
  );
}

function Vital({ label, value, mono }: { label: string; value: string; mono?: boolean }) {
  return (
    <div className={styles.vital}>
      <dt className={styles.vitalLabel}>{label}</dt>
      <dd className={`${styles.vitalValue} ${mono ? 'mono' : ''}`}>{value}</dd>
    </div>
  );
}

function MetaItem({ label, value, mono }: { label: string; value: string; mono?: boolean }) {
  return (
    <div className={styles.metaItem}>
      <span className={styles.metaLabel}>{label}</span>
      <span className={`${styles.metaValue} ${mono ? 'mono' : ''}`}>{value}</span>
    </div>
  );
}
