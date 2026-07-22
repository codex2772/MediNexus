import { useMemo, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useAuth } from '../../auth/AuthContext';
import { ApiError } from '../../api/errors';
import { PageHeader } from '../../components/PageHeader';
import { Button } from '../../components/Button';
import { Banner } from '../../components/Banner';
import { Spinner } from '../../components/Spinner';
import { EmptyState } from '../../components/EmptyState';
import { DataTable, type Column } from '../../components/DataTable';
import { StatusChip } from '../../components/StatusChip';
import { useDebouncedValue } from '../../lib/useDebouncedValue';
import { ageFrom, formatDate, titleCase } from '../../lib/format';
import { usePatientList, type PatientSummary } from './usePatients';
import styles from './PatientsListPage.module.css';

const PHONE_RE = /^\+?\d{6,}$/;

export function PatientsListPage() {
  const navigate = useNavigate();
  const { canRegisterPatient } = useAuth();

  const [query, setQuery] = useState('');
  const trimmed = query.trim();
  const isPhoneSearch = PHONE_RE.test(trimmed);

  // Exact phone is a real server-side lookup (blind index); a name only filters the loaded page, because
  // names are encrypted at rest and can't be SQL-searched (flagged backend follow-up, ADR-0027 Step 9).
  const phoneParam = useDebouncedValue(isPhoneSearch ? trimmed : '', 300);
  const { data, isLoading, isError, error, refetch, isFetching } = usePatientList(phoneParam);

  const rows = useMemo(() => {
    const all = data ?? [];
    if (!trimmed || isPhoneSearch) return all;
    const needle = trimmed.toLowerCase();
    return all.filter((p) => (p.fullName ?? '').toLowerCase().includes(needle));
  }, [data, trimmed, isPhoneSearch]);

  const columns: Column<PatientSummary>[] = [
    { key: 'mrn', header: 'MRN', mono: true, width: '9.5rem', render: (p) => p.mrn },
    { key: 'name', header: 'Patient', render: (p) => <span className={styles.name}>{p.fullName}</span> },
    { key: 'phone', header: 'Phone', mono: true, render: (p) => p.phone ?? '—' },
    { key: 'gender', header: 'Gender', render: (p) => titleCase(p.gender) },
    {
      key: 'age',
      header: 'Age',
      mono: true,
      align: 'right',
      width: '5rem',
      render: (p) => ageFrom(p.dateOfBirth),
    },
    { key: 'dob', header: 'Date of birth', mono: true, render: (p) => formatDate(p.dateOfBirth) },
    { key: 'status', header: 'Status', render: (p) => <StatusChip status={p.status ?? 'unknown'} /> },
  ];

  return (
    <div>
      <PageHeader
        eyebrow="Front office"
        title="Patients"
        count={data ? rows.length : undefined}
        actions={
          canRegisterPatient ? (
            <Button onClick={() => navigate('/patients/new')}>+ Register patient</Button>
          ) : null
        }
      />

      <div className={styles.toolbar}>
        <div className={styles.searchWrap}>
          <span className={styles.searchIcon} aria-hidden="true">⌕</span>
          <input
            className={`control ${styles.search}`}
            type="search"
            placeholder="Search by name, or exact phone…"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            aria-label="Search patients"
          />
        </div>
        {isFetching && !isLoading && <span className={styles.syncing}>Updating…</span>}
      </div>

      <div className={styles.panel}>
        {isLoading ? (
          <Spinner label="Loading patients" />
        ) : isError ? (
          <div className={styles.stateWrap}>
            {error instanceof ApiError && error.isForbidden ? (
              <Banner tone="warning" title="You don't have access to the patient list">
                Your role can't view patients. Ask an administrator if you need access.
              </Banner>
            ) : (
              <Banner tone="error" title="Couldn't load patients">
                {error instanceof Error ? error.message : 'Please try again.'}
                <div className={styles.retry}>
                  <Button variant="secondary" onClick={() => refetch()}>
                    Retry
                  </Button>
                </div>
              </Banner>
            )}
          </div>
        ) : rows.length === 0 ? (
          <EmptyState
            title={trimmed ? 'No patients match that search' : 'No patients yet'}
            action={
              !trimmed && canRegisterPatient ? (
                <Button onClick={() => navigate('/patients/new')}>+ Register the first patient</Button>
              ) : undefined
            }
          >
            {trimmed
              ? 'Try a different name, or search the full phone number.'
              : 'Register a patient to start building this clinic’s records.'}
          </EmptyState>
        ) : (
          <DataTable
            columns={columns}
            rows={rows}
            getRowId={(p) => p.id ?? ''}
            rowLabel={(p) => `Open ${p.fullName}`}
            onRowClick={(p) => navigate(`/patients/${p.id}`)}
          />
        )}
      </div>
    </div>
  );
}
