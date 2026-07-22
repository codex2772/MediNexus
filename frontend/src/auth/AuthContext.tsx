import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react';
import { api, unwrap } from '../api/client';
import { session } from './session';
import { decodeClaims, isExpired, type JwtClaims } from './jwt';

export interface CurrentUser {
  id: string;
  tenantId: string;
  roles: string[]; // normalized upper-case, e.g. RECEPTIONIST
  facilityIds: string[];
  primaryFacilityId: string | null;
}

interface AuthContextValue {
  user: CurrentUser | null;
  isAuthenticated: boolean;
  login: (email: string, password: string) => Promise<void>;
  logout: () => void;
  hasAnyRole: (...roles: string[]) => boolean;
  /** UI mirror of the backend's canRegisterPatient RBAC (RECEPTIONIST/DOCTOR/ORGADMIN). */
  canRegisterPatient: boolean;
}

const AuthContext = createContext<AuthContextValue | null>(null);

function toUser(claims: JwtClaims | null): CurrentUser | null {
  if (!claims || isExpired(claims)) return null;
  return {
    id: claims.sub,
    tenantId: claims.tenant_id,
    roles: claims.roles.map((r) => r.toUpperCase()),
    facilityIds: claims.facility_ids,
    primaryFacilityId: claims.facility_ids[0] ?? null,
  };
}

export function AuthProvider({ children }: { children: ReactNode }) {
  const [token, setToken] = useState<string | null>(() => {
    const existing = session.get();
    // Drop an already-expired token on load so we start clean at /login.
    if (existing && isExpired(decodeClaims(existing))) {
      session.set(null);
      return null;
    }
    return existing;
  });

  // The API client expires the session on any 401; reflect that in React state (→ redirect to login).
  useEffect(() => {
    session.onExpire(() => setToken(null));
  }, []);

  const login = useCallback(async (email: string, password: string) => {
    const data = await unwrap(
      api.POST('/api/auth/login', { body: { email, password } }),
    );
    const accessToken = data?.accessToken;
    if (!accessToken) throw new Error('Login succeeded but no token was returned.');
    session.set(accessToken);
    setToken(accessToken);
  }, []);

  const logout = useCallback(() => {
    session.set(null);
    setToken(null);
  }, []);

  const user = useMemo(() => toUser(token ? decodeClaims(token) : null), [token]);

  const hasAnyRole = useCallback(
    (...roles: string[]) => {
      if (!user) return false;
      const want = roles.map((r) => r.toUpperCase());
      return user.roles.some((r) => want.includes(r));
    },
    [user],
  );

  const value = useMemo<AuthContextValue>(
    () => ({
      user,
      isAuthenticated: user !== null,
      login,
      logout,
      hasAnyRole,
      canRegisterPatient: hasAnyRole('RECEPTIONIST', 'DOCTOR', 'ORGADMIN'),
    }),
    [user, login, logout, hasAnyRole],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error('useAuth must be used within <AuthProvider>');
  return ctx;
}
