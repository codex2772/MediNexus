import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { useAuth } from '../../auth/AuthContext';
import { ApiError } from '../../api/errors';
import { PageHeader } from '../../components/PageHeader';
import { Button } from '../../components/Button';
import { Banner } from '../../components/Banner';
import { Spinner } from '../../components/Spinner';
import { EmptyState } from '../../components/EmptyState';
import { DaySchedule, type ScheduleSlot } from '../../components/DaySchedule';
import { usePatient } from '../patients/usePatients';
import { clinicDayWindow, clinicToday, CLINIC_TZ, formatDayLabel, shiftDay } from '../../lib/clinic';
import { useProviders, useProviderSlots, type Slot } from './useScheduling';
import { BookSlotDialog } from './BookSlotDialog';
import styles from './AvailabilityPage.module.css';

type Item = Slot & ScheduleSlot;

export function AvailabilityPage() {
  const { hasAnyRole } = useAuth();
  const canBook = hasAnyRole('RECEPTIONIST', 'DOCTOR', 'ORGADMIN'); // mirrors backend canBookAppointment

  const providersQ = useProviders();
  const [providerId, setProviderId] = useState<string | undefined>();
  const [date, setDate] = useState<string>(clinicToday());
  const [bookingSlot, setBookingSlot] = useState<Slot | null>(null);
  const [booked, setBooked] = useState<string | null>(null);

  // Default to the first provider once loaded.
  useEffect(() => {
    if (!providerId && providersQ.data && providersQ.data.length > 0) {
      setProviderId(providersQ.data[0].providerUserId ?? undefined);
    }
  }, [providersQ.data, providerId]);

  const provider = providersQ.data?.find((p) => p.providerUserId === providerId);
  const providerName = provider?.name ?? 'Provider';

  const { from, to } = useMemo(() => clinicDayWindow(date), [date]);
  const slotsQ = useProviderSlots(providerId, from, to);

  const items: Item[] = useMemo(() => {
    const now = Date.now();
    return (slotsQ.data ?? [])
      .filter((s): s is Slot & { id: string; startAt: string; endAt: string } =>
        Boolean(s.id && s.startAt && s.endAt),
      )
      .map((s) => ({
        ...s,
        tone: s.state === 'BOOKED' ? 'booked' : new Date(s.endAt).getTime() < now ? 'past' : 'open',
      }));
  }, [slotsQ.data]);

  const openCount = items.filter((i) => i.tone === 'open').length;

  function openBooking(slot: Slot) {
    setBooked(null);
    setBookingSlot(slot);
  }

  return (
    <div>
      <PageHeader
        eyebrow="Front office"
        title="Appointments"
        actions={
          <div className={styles.dateNav}>
            <Button variant="secondary" size="sm" onClick={() => setDate(shiftDay(date, -1))} aria-label="Previous day">
              ‹
            </Button>
            <input
              className={`control ${styles.dateInput}`}
              type="date"
              value={date}
              onChange={(e) => setDate(e.target.value || clinicToday())}
              aria-label="Schedule date"
            />
            <Button variant="secondary" size="sm" onClick={() => setDate(shiftDay(date, 1))} aria-label="Next day">
              ›
            </Button>
            <Button variant="ghost" size="sm" onClick={() => setDate(clinicToday())}>
              Today
            </Button>
          </div>
        }
      />

      {/* Provider picker + day header */}
      <div className={styles.toolbar}>
        <div className={styles.providerWrap}>
          <label htmlFor="provider" className={styles.providerLabel}>
            Provider
          </label>
          <select
            id="provider"
            className={`control ${styles.providerSelect}`}
            value={providerId ?? ''}
            onChange={(e) => setProviderId(e.target.value)}
            disabled={!providersQ.data || providersQ.data.length === 0}
          >
            {providersQ.data?.map((p) => (
              <option key={p.providerUserId} value={p.providerUserId ?? ''}>
                {p.name}
                {p.specialty ? ` · ${p.specialty}` : ''}
              </option>
            ))}
          </select>
        </div>
        <div className={styles.dayHead}>
          <span className={styles.dayLabel}>{formatDayLabel(date)}</span>
          {slotsQ.data && (
            <span className={styles.dayCount}>
              {openCount} open · {items.length} total
            </span>
          )}
        </div>
      </div>

      {booked && (
        <div className={styles.bookedRow}>
          <Banner tone="success" title="Appointment booked">
            Booked for <strong>{booked}</strong> with {providerName}.
          </Banner>
        </div>
      )}

      <div className={styles.panel}>
        {providersQ.isLoading || (providerId && slotsQ.isLoading) ? (
          <Spinner label="Loading schedule" />
        ) : providersQ.data && providersQ.data.length === 0 ? (
          <EmptyState title="No providers yet">
            No doctors have a schedule set up for this clinic.
          </EmptyState>
        ) : slotsQ.isError ? (
          slotsQ.error instanceof ApiError && slotsQ.error.isForbidden ? (
            <Banner tone="warning" title="You don’t have access to the schedule" />
          ) : (
            <Banner tone="error" title="Couldn’t load the schedule">
              {slotsQ.error instanceof Error ? slotsQ.error.message : 'Please try again.'}
            </Banner>
          )
        ) : items.length === 0 ? (
          <EmptyState title={`No slots for ${providerName} on this day`}>
            Try another day, or open availability for this provider (slot setup is API-only in v1).
          </EmptyState>
        ) : (
          <DaySchedule
            slots={items}
            timeZone={CLINIC_TZ}
            renderLabel={(slot) => <SlotLabel slot={slot} />}
            renderAction={(slot) =>
              slot.tone === 'open' && canBook ? (
                <Button size="sm" variant="secondary" onClick={() => openBooking(slot)}>
                  Book
                </Button>
              ) : null
            }
          />
        )}
      </div>

      {bookingSlot && (
        <BookSlotDialog
          slot={bookingSlot}
          providerName={providerName}
          onClose={() => setBookingSlot(null)}
          onBooked={(name) => {
            setBookingSlot(null);
            setBooked(name);
          }}
        />
      )}
    </div>
  );
}

/** Middle content of a slot: "Open"/"Past" for unbooked, or the patient's name for a booked one. */
function SlotLabel({ slot }: { slot: Item }) {
  if (slot.tone === 'booked') {
    return (
      <span className={styles.bookedLabel}>
        <BookedPatientName patientId={slot.patientId ?? undefined} />
        <span className={styles.bookedTag}>Booked</span>
      </span>
    );
  }
  if (slot.tone === 'past') return <span className={styles.muted}>Unbooked · past</span>;
  return <span className={styles.openLabel}>Open</span>;
}

/** Resolves a booked slot's patient name — cross-feature reuse of the patients feature's usePatient. */
function BookedPatientName({ patientId }: { patientId?: string }) {
  const { data, isLoading } = usePatient(patientId);
  if (!patientId) return <span className={styles.muted}>Patient</span>;
  if (isLoading) return <span className={styles.muted}>…</span>;
  if (!data) return <span className={styles.muted}>Patient</span>;
  return (
    <Link to={`/patients/${data.id}`} className={styles.patientLink}>
      {data.fullName}
    </Link>
  );
}
