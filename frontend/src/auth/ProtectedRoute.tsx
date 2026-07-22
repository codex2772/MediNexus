import { Navigate, Outlet, useLocation } from 'react-router-dom';
import { useAuth } from './AuthContext';

/**
 * The route shell's gate: unauthenticated (or expired) users never reach an app screen — they are sent
 * to /login, with the attempted path remembered so login can return them there. This is UX, not
 * security: the backend independently rejects every unauthenticated request (401). Both matter.
 */
export function ProtectedRoute() {
  const { isAuthenticated } = useAuth();
  const location = useLocation();

  if (!isAuthenticated) {
    return <Navigate to="/login" replace state={{ from: location.pathname + location.search }} />;
  }
  return <Outlet />;
}
