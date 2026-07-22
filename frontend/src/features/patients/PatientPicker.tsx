import { useMemo, useState } from 'react';
import { ApiError } from '../../api/errors';
import { Banner } from '../../components/Banner';
import { Spinner } from '../../components/Spinner';
import { useDebouncedValue } from '../../lib/useDebouncedValue';
import { ageFrom, titleCase } from '../../lib/format';
import { usePatientList, type PatientSummary } from './usePatients';
import styles from './PatientPicker.module.css';

const PHONE_RE = /^\+?\d{6,}$/;

/**
 * Reusable patient search + select — the patients feature's data layer (usePatientList) from the last
 * slice, packaged for reuse by other features (first consumer: booking, ADR-0027). Same search semantics
 * as the patient list: exact phone hits the server (blind index), a name filters the returned page.
 */
export function PatientPicker({
  selectedId,
  onSelect,
}: {
  selectedId?: string;
  onSelect: (patient: PatientSummary) => void;
}) {
  const [query, setQuery] = useState('');
  const trimmed = query.trim();
  const isPhone = PHONE_RE.test(trimmed);
  const phoneParam = useDebouncedValue(isPhone ? trimmed : '', 300);
  const { data, isLoading, isError, error } = usePatientList(phoneParam);

  const rows = useMemo(() => {
    const all = data ?? [];
    if (!trimmed || isPhone) return all;
    const needle = trimmed.toLowerCase();
    return all.filter((p) => (p.fullName ?? '').toLowerCase().includes(needle));
  }, [data, trimmed, isPhone]);

  return (
    <div className={styles.picker}>
      <input
        className="control"
        type="search"
        placeholder="Search patient by name, or exact phone…"
        value={query}
        onChange={(e) => setQuery(e.target.value)}
        aria-label="Search patient"
        autoFocus
      />

      <div className={styles.results}>
        {isLoading ? (
          <Spinner label="Searching" />
        ) : isError ? (
          error instanceof ApiError && error.isForbidden ? (
            <Banner tone="warning" title="You can’t search patients" />
          ) : (
            <Banner tone="error">{error instanceof Error ? error.message : 'Search failed.'}</Banner>
          )
        ) : rows.length === 0 ? (
          <p className={styles.empty}>{trimmed ? 'No patients match.' : 'No patients yet.'}</p>
        ) : (
          <ul className={styles.list}>
            {rows.slice(0, 8).map((p) => (
              <li key={p.id}>
                <button
                  type="button"
                  className={`${styles.row} ${selectedId === p.id ? styles.selected : ''}`}
                  onClick={() => onSelect(p)}
                >
                  <span className={styles.name}>{p.fullName}</span>
                  <span className={`${styles.meta} mono`}>{p.mrn}</span>
                  <span className={styles.sub}>
                    {p.phone ? <span className="mono">{p.phone}</span> : 'no phone'} · {titleCase(p.gender)} ·{' '}
                    {ageFrom(p.dateOfBirth)}
                  </span>
                </button>
              </li>
            ))}
          </ul>
        )}
      </div>
    </div>
  );
}
