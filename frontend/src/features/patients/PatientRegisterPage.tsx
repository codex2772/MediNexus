import { useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useAuth } from '../../auth/AuthContext';
import { ApiError } from '../../api/errors';
import { PageHeader } from '../../components/PageHeader';
import { Button } from '../../components/Button';
import { Field } from '../../components/Field';
import { Banner } from '../../components/Banner';
import { useRegisterPatient } from './usePatients';
import styles from './PatientRegisterPage.module.css';

const PHONE_RE = /^\+?[0-9][0-9\s-]{7,16}$/;

interface FormState {
  fullName: string;
  phone: string;
  gender: string;
  dateOfBirth: string;
}

type FormErrors = Partial<Record<keyof FormState, string>>;

const EMPTY: FormState = { fullName: '', phone: '', gender: '', dateOfBirth: '' };

export function PatientRegisterPage() {
  const navigate = useNavigate();
  const { user, canRegisterPatient } = useAuth();
  const register = useRegisterPatient();

  const [form, setForm] = useState<FormState>(EMPTY);
  const [errors, setErrors] = useState<FormErrors>({});
  const [banner, setBanner] = useState<{ tone: 'error' | 'warning'; title: string; msg?: string } | null>(null);

  const facilityId = user?.primaryFacilityId ?? null;

  function set<K extends keyof FormState>(key: K, value: string) {
    setForm((f) => ({ ...f, [key]: value }));
    if (errors[key]) setErrors((e) => ({ ...e, [key]: undefined }));
  }

  function validate(): FormErrors {
    const next: FormErrors = {};
    if (!form.fullName.trim()) next.fullName = 'Enter the patient’s full name.';
    if (form.phone.trim() && !PHONE_RE.test(form.phone.trim())) {
      next.phone = 'Enter a valid phone number, or leave it blank.';
    }
    if (form.dateOfBirth) {
      const d = new Date(form.dateOfBirth + 'T00:00:00');
      if (Number.isNaN(d.getTime())) next.dateOfBirth = 'Enter a valid date.';
      else if (d.getTime() > Date.now()) next.dateOfBirth = 'Date of birth can’t be in the future.';
    }
    return next;
  }

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    setBanner(null);
    const found = validate();
    setErrors(found);
    if (Object.keys(found).length > 0) return;

    if (!facilityId) {
      setBanner({ tone: 'error', title: 'No facility assigned', msg: 'Your account has no facility to register a patient in.' });
      return;
    }

    try {
      const created = await register.mutateAsync({
        fullName: form.fullName.trim(),
        phone: form.phone.trim() || undefined,
        gender: form.gender || undefined,
        dateOfBirth: form.dateOfBirth || undefined,
        facilityId,
      });
      navigate(`/patients/${created?.id}`, { state: { justRegistered: true } });
    } catch (err) {
      handleServerError(err);
    }
  }

  function handleServerError(err: unknown) {
    if (err instanceof ApiError) {
      // Field-level 400s land back on their field; everything else is a page-level state.
      if (err.status === 400 && Object.keys(err.fieldErrors).length > 0) {
        setErrors((prev) => ({ ...prev, ...err.fieldErrors }));
        setBanner({ tone: 'error', title: 'Please fix the highlighted fields.' });
        return;
      }
      if (err.isForbidden) {
        setBanner({
          tone: 'warning',
          title: 'Not authorized for this facility',
          msg: 'You can only register patients in a facility you’re assigned to.',
        });
        return;
      }
      if (err.isConflict) {
        setBanner({ tone: 'warning', title: 'Conflict', msg: err.message });
        return;
      }
      setBanner({ tone: 'error', title: 'Couldn’t register patient', msg: err.message });
      return;
    }
    setBanner({ tone: 'error', title: 'Couldn’t register patient', msg: 'Please try again.' });
  }

  if (!canRegisterPatient) {
    return (
      <div className={styles.narrow}>
        <PageHeader eyebrow="Patients" title="Register patient" />
        <Banner tone="warning" title="Your role can’t register patients">
          Registration is limited to reception, doctors, and administrators.{' '}
          <Link to="/patients">Back to patients</Link>
        </Banner>
      </div>
    );
  }

  return (
    <div className={styles.narrow}>
      <PageHeader
        eyebrow={<Link to="/patients" className={styles.crumb}>← Patients</Link>}
        title="Register patient"
      />

      <form className={styles.card} onSubmit={onSubmit} noValidate>
        {banner && (
          <Banner tone={banner.tone} title={banner.title}>
            {banner.msg}
          </Banner>
        )}

        <Field label="Full name" required error={errors.fullName}>
          {(a) => (
            <input
              {...a}
              className="control"
              value={form.fullName}
              onChange={(e) => set('fullName', e.target.value)}
              autoFocus
              placeholder="e.g. Asha Rao"
            />
          )}
        </Field>

        <div className={styles.row}>
          <Field label="Phone" error={errors.phone} hint="Used to find and message the patient.">
            {(a) => (
              <input
                {...a}
                className="control mono"
                inputMode="tel"
                value={form.phone}
                onChange={(e) => set('phone', e.target.value)}
                placeholder="+91 98123 45678"
              />
            )}
          </Field>

          <Field label="Gender">
            {(a) => (
              <select
                {...a}
                className="control"
                value={form.gender}
                onChange={(e) => set('gender', e.target.value)}
              >
                <option value="">Not specified</option>
                <option value="female">Female</option>
                <option value="male">Male</option>
                <option value="other">Other</option>
              </select>
            )}
          </Field>
        </div>

        <Field label="Date of birth" error={errors.dateOfBirth}>
          {(a) => (
            <input
              {...a}
              className="control mono"
              type="date"
              max={new Date().toISOString().slice(0, 10)}
              value={form.dateOfBirth}
              onChange={(e) => set('dateOfBirth', e.target.value)}
              style={{ maxWidth: '12rem' }}
            />
          )}
        </Field>

        <div className={styles.facilityNote}>
          <span className="eyebrow">Registering in</span>
          <span className={`mono ${styles.facilityId}`}>
            {facilityId ? `facility ${facilityId.slice(0, 8)}` : 'no facility'}
          </span>
          <span className={styles.facilityHelp}>Your assigned facility (enforced by the server).</span>
        </div>

        <div className={styles.actions}>
          <Button type="button" variant="ghost" onClick={() => navigate('/patients')}>
            Cancel
          </Button>
          <Button type="submit" loading={register.isPending}>
            Register patient
          </Button>
        </div>
      </form>
    </div>
  );
}
