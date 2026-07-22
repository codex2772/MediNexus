import { useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { ApiError } from '../../api/errors';
import { Modal } from '../../components/Modal';
import { Button } from '../../components/Button';
import { Banner } from '../../components/Banner';
import { PatientPicker } from '../patients/PatientPicker';
import type { PatientSummary } from '../patients/usePatients';
import { formatApptWhen } from '../../lib/clinic';
import { schedulingKeys, useBookAppointment, type Slot } from './useScheduling';
import styles from './BookSlotDialog.module.css';

/**
 * Book an OPEN slot for a patient. The important state here is the **409 conflict** (ADR-0014's
 * optimistic-lock loser — two staff booking the same slot): it must be recoverable, not a dead end. On
 * 409 we tell the user the slot was just taken, refresh the day behind the dialog so it shows as no longer
 * open, and send them back to pick another — the UI half of the backend's proven no-double-booking.
 */
export function BookSlotDialog({
  slot,
  providerName,
  onClose,
  onBooked,
}: {
  slot: Slot;
  providerName: string;
  onClose: () => void;
  onBooked: (patientName: string) => void;
}) {
  const qc = useQueryClient();
  const book = useBookAppointment();
  const [patient, setPatient] = useState<PatientSummary | null>(null);
  const [conflict, setConflict] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  async function confirm() {
    if (!patient?.id || !slot.id || !slot.facilityId) return;
    setErrorMsg(null);
    try {
      await book.mutateAsync({
        slotId: slot.id,
        patientId: patient.id,
        facilityId: slot.facilityId,
        bookedVia: 'STAFF_ON_BEHALF',
      });
      onBooked(patient.fullName ?? 'Patient');
    } catch (err) {
      if (err instanceof ApiError && err.isConflict) {
        // Someone booked this slot first. Refresh the day so it's no longer offered, and let them retry.
        setConflict(true);
        qc.invalidateQueries({ queryKey: schedulingKeys.all });
      } else if (err instanceof ApiError && err.isForbidden) {
        setErrorMsg('You’re not allowed to book in this facility.');
      } else {
        setErrorMsg(err instanceof Error ? err.message : 'Couldn’t book this slot. Please try again.');
      }
    }
  }

  return (
    <Modal
      title={conflict ? 'Slot no longer available' : 'Book appointment'}
      onClose={onClose}
      footer={
        conflict ? (
          <Button onClick={onClose}>Pick another slot</Button>
        ) : (
          <>
            <Button variant="ghost" onClick={onClose}>
              Cancel
            </Button>
            <Button onClick={confirm} loading={book.isPending} disabled={!patient}>
              {patient ? `Book for ${patient.fullName}` : 'Select a patient'}
            </Button>
          </>
        )
      }
    >
      <div className={styles.slotSummary}>
        <span className="eyebrow">Slot</span>
        <p className={styles.slotLine}>
          <span className={styles.provider}>{providerName}</span>
          <span className={`mono ${styles.when}`}>{slot.startAt ? formatApptWhen(slot.startAt) : ''}</span>
        </p>
      </div>

      {conflict ? (
        <Banner tone="warning" title="This slot was just taken">
          Another staff member booked it a moment ago. The schedule has been refreshed — please choose a
          different open slot.
        </Banner>
      ) : (
        <>
          {errorMsg && <Banner tone="error">{errorMsg}</Banner>}
          <p className={styles.prompt}>Who is this appointment for?</p>
          <PatientPicker selectedId={patient?.id} onSelect={setPatient} />
        </>
      )}
    </Modal>
  );
}
