import { createBrowserRouter, Navigate } from 'react-router-dom';
import { ProtectedRoute } from './auth/ProtectedRoute';
import { AppShell } from './components/AppShell';
import { LoginPage } from './features/auth/LoginPage';
import { PatientsListPage } from './features/patients/PatientsListPage';
import { PatientRegisterPage } from './features/patients/PatientRegisterPage';
import { PatientDetailPage } from './features/patients/PatientDetailPage';
import { AvailabilityPage } from './features/scheduling/AvailabilityPage';

/**
 * Route map. Everything under the protected shell requires auth (ProtectedRoute) and renders inside the
 * AppShell (sidebar + topbar). New modules add their pages as children here — the established shape.
 */
export const router = createBrowserRouter([
  { path: '/login', element: <LoginPage /> },
  {
    element: <ProtectedRoute />,
    children: [
      {
        element: <AppShell />,
        children: [
          { index: true, element: <Navigate to="/patients" replace /> },
          { path: 'patients', element: <PatientsListPage /> },
          { path: 'patients/new', element: <PatientRegisterPage /> },
          { path: 'patients/:id', element: <PatientDetailPage /> },
          { path: 'schedule', element: <AvailabilityPage /> },
        ],
      },
    ],
  },
  { path: '*', element: <Navigate to="/patients" replace /> },
]);
