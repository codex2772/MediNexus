/*
 * Patient data hooks — the template every future module copies (ADR-0027 conventions):
 *   1. types come from the GENERATED schema (never hand-declared),
 *   2. reads are useQuery, writes are useMutation, both over the typed `api` client + `unwrap`,
 *   3. one query-key factory per module, and mutations invalidate the keys they affect.
 * A screen never touches fetch/axios or a URL string directly — it calls these.
 */
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api, unwrap } from '../../api/client';
import type { components } from '../../api/schema';

export type PatientSummary = components['schemas']['PatientSummaryResponse'];
export type RegisterPatientRequest = components['schemas']['RegisterPatientRequest'];
export type PatientResponse = components['schemas']['PatientResponse'];

export const patientKeys = {
  all: ['patients'] as const,
  list: (phone: string) => ['patients', 'list', phone] as const,
  detail: (id: string) => ['patients', 'detail', id] as const,
};

/** List/search patients for the current tenant. A non-empty `phone` narrows to an exact match. */
export function usePatientList(phone: string) {
  return useQuery({
    queryKey: patientKeys.list(phone),
    queryFn: () =>
      unwrap(
        api.GET('/api/patients', {
          params: { query: phone ? { phone } : {} },
        }),
      ),
  });
}

export function usePatient(id: string | undefined) {
  return useQuery({
    queryKey: patientKeys.detail(id ?? ''),
    enabled: Boolean(id),
    queryFn: () =>
      unwrap(
        api.GET('/api/patients/{id}', {
          params: { path: { id: id as string } },
        }),
      ),
  });
}

export function useRegisterPatient() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (body: RegisterPatientRequest) => unwrap(api.POST('/api/patients', { body })),
    onSuccess: () => {
      // The new patient must appear in every list view — drop all patient caches.
      qc.invalidateQueries({ queryKey: patientKeys.all });
    },
  });
}
