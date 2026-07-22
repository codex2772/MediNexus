import { useState, type FormEvent } from 'react';
import { Navigate, useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from '../../auth/AuthContext';
import { ApiError } from '../../api/errors';
import { Brand } from '../../components/Brand';
import { Button } from '../../components/Button';
import { Field } from '../../components/Field';
import { Banner } from '../../components/Banner';
import { currentTenantSlug } from '../../tenant/tenant';
import styles from './LoginPage.module.css';

interface LocationState {
  from?: string;
}

export function LoginPage() {
  const { isAuthenticated, login } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const from = (location.state as LocationState | null)?.from ?? '/patients';

  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [formError, setFormError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const slug = currentTenantSlug();

  if (isAuthenticated) return <Navigate to={from} replace />;

  async function onSubmit(e: FormEvent) {
    e.preventDefault();
    setFormError(null);
    if (!email.trim() || !password) {
      setFormError('Enter your email and password.');
      return;
    }
    setSubmitting(true);
    try {
      await login(email.trim(), password);
      navigate(from, { replace: true });
    } catch (err) {
      // A 401 here means bad credentials (not a mid-session expiry). Say so plainly, and stay generic
      // about which of email/password was wrong (the backend is enumeration-safe by design, ADR-0012).
      if (err instanceof ApiError && err.status === 401) {
        setFormError('Incorrect email or password.');
      } else if (err instanceof ApiError && err.status === 400 && !slug) {
        setFormError("This clinic's workspace couldn't be identified. Check the address you're using.");
      } else {
        setFormError(err instanceof Error ? err.message : 'Sign in failed. Please try again.');
      }
    } finally {
      setSubmitting(false);
    }
  }

  function fillDemo() {
    setEmail('reception@sunrise.test');
    setPassword('demo-pass-123');
    setFormError(null);
  }

  return (
    <div className={styles.page}>
      {/* Brand panel — the product's stance, not a stock hero. */}
      <aside className={styles.brandPanel}>
        <div className={styles.brandTop}>
          <Brand size={22} />
        </div>
        <div className={styles.pitch}>
          <p className="eyebrow" style={{ color: 'rgba(243,248,246,0.7)' }}>
            Front-office operating system
          </p>
          <h1 className={styles.pitchTitle}>
            The clinic day, from first call to final receipt.
          </h1>
          <p className={styles.pitchText}>
            Register a patient, book the visit, close the bill, follow up — one calm workspace for the
            people at the front desk.
          </p>
        </div>
        <div className={styles.brandFoot}>
          <span className="mono">{slug ?? 'your-clinic'}.clinova.in</span>
        </div>
      </aside>

      {/* Sign-in */}
      <section className={styles.formPanel}>
        <form className={styles.form} onSubmit={onSubmit} noValidate>
          <div className={styles.formHead}>
            <h2 className={styles.formTitle}>Sign in</h2>
            <p className={styles.formSub}>
              Signing in to{' '}
              <span className="mono" style={{ color: 'var(--ink)' }}>
                {slug ?? 'this clinic'}
              </span>
              .
            </p>
          </div>

          {formError && <Banner tone="error">{formError}</Banner>}

          <Field label="Email">
            {(a) => (
              <input
                {...a}
                className="control"
                type="email"
                autoComplete="username"
                autoFocus
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                placeholder="you@clinic.test"
              />
            )}
          </Field>

          <Field label="Password">
            {(a) => (
              <input
                {...a}
                className="control"
                type="password"
                autoComplete="current-password"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                placeholder="••••••••"
              />
            )}
          </Field>

          <Button type="submit" loading={submitting}>
            Sign in
          </Button>

          <div className={styles.demo}>
            <span>Demo clinic seeded for this build.</span>
            <button type="button" className={styles.demoLink} onClick={fillDemo}>
              Use receptionist login
            </button>
          </div>
        </form>
      </section>
    </div>
  );
}
