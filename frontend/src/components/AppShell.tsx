import { NavLink, Outlet } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { currentTenantSlug } from '../tenant/tenant';
import { Brand } from './Brand';
import { titleCase } from '../lib/format';
import styles from './AppShell.module.css';

// The nav encodes the whole product, honestly: live modules link; the rest are the deferred modules
// (ADR-0027) shown as placeholders so the structure future screens slot into is already visible.
const LIVE = [
  { to: '/patients', label: 'Patients', icon: '◐' },
  { to: '/schedule', label: 'Appointments', icon: '◷' },
];
const SOON = ['Billing', 'Pharmacy', 'Lab', 'IPD / Beds', 'Leads', 'Reports'];

export function AppShell() {
  const { user, logout } = useAuth();
  const slug = currentTenantSlug();
  const primaryRole = user?.roles[0] ? titleCase(user.roles[0].toLowerCase()) : 'Signed in';

  return (
    <div className={styles.layout}>
      <aside className={styles.sidebar}>
        <div className={styles.brand}>
          <Brand size={19} />
        </div>

        <nav className={styles.nav} aria-label="Primary">
          <p className={styles.navGroup}>Front office</p>
          {LIVE.map((item) => (
            <NavLink
              key={item.to}
              to={item.to}
              className={({ isActive }) => `${styles.navLink} ${isActive ? styles.active : ''}`}
            >
              <span className={styles.navIcon} aria-hidden="true">{item.icon}</span>
              {item.label}
            </NavLink>
          ))}

          <p className={styles.navGroup}>Coming next</p>
          {SOON.map((label) => (
            <span key={label} className={styles.navSoon} aria-disabled="true">
              <span className={styles.navIcon} aria-hidden="true">◌</span>
              {label}
              <span className={styles.soonTag}>Soon</span>
            </span>
          ))}
        </nav>

        <div className={styles.sidebarFoot}>
          <span className="eyebrow">v0.1 · Foundation</span>
        </div>
      </aside>

      <div className={styles.main}>
        <header className={styles.topbar}>
          <div className={styles.context}>
            <span className={styles.tenant}>
              <span className={styles.tenantDot} aria-hidden="true" />
              {slug ? <span className="mono">{slug}</span> : 'clinic'}
              <span className={styles.tenantSuffix}>.clinova.in</span>
            </span>
          </div>

          <div className={styles.userArea}>
            <div className={styles.user}>
              <span className={styles.userRole}>{primaryRole}</span>
              {user && <span className={`${styles.userId} mono`}>{user.id.slice(0, 8)}</span>}
            </div>
            <button className={styles.logout} onClick={logout} type="button">
              Sign out
            </button>
          </div>
        </header>

        <main className={styles.content}>
          <Outlet />
        </main>
      </div>
    </div>
  );
}
