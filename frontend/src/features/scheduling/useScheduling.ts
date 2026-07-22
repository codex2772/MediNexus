/*
 * Scheduling data hooks — the SECOND module built on the ADR-0027 template (same shape as usePatients):
 * types from the generated schema, reads = useQuery, writes = useMutation over the typed `api` client via
 * unwrap(), one key factory, mutations invalidate what they touch. If this file looks like usePatients,
 * that's the point — "add a module's hooks" is now a known shape.
 */
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api, unwrap } from '../../api/client';
import type { components } from '../../api/schema';
import { patientKeys } from '../patients/usePatients';

export type Provider = components['schemas']['ProviderView'];
export type Slot = components['schemas']['SlotView'];
export type BookAppointmentRequest = components['schemas']['BookAppointmentRequest'];

export const schedulingKeys = {
  all: ['scheduling'] as const,
  providers: () => ['scheduling', 'providers'] as const,
  slots: (providerUserId: string, from: string, to: string) =>
    ['scheduling', 'slots', providerUserId, from, to] as const,
  patientAppointments: (patientId: string) => ['scheduling', 'appointments', patientId] as const,
};

/** Bookable providers for the tenant. */
export function useProviders() {
  return useQuery({
    queryKey: schedulingKeys.providers(),
    queryFn: () => unwrap(api.GET('/api/scheduling/providers', {})),
  });
}

/** A provider's slots within [from, to) — the availability day view. Disabled until a provider is chosen. */
export function useProviderSlots(providerUserId: string | undefined, from: string, to: string) {
  return useQuery({
    queryKey: schedulingKeys.slots(providerUserId ?? '', from, to),
    enabled: Boolean(providerUserId),
    queryFn: () =>
      unwrap(
        api.GET('/api/scheduling/slots', {
          params: { query: { providerUserId: providerUserId as string, from, to } },
        }),
      ),
  });
}

/** A patient's appointments (booked slots) — wires the patient detail "Care activity" area. */
export function usePatientAppointments(patientId: string | undefined) {
  return useQuery({
    queryKey: schedulingKeys.patientAppointments(patientId ?? ''),
    enabled: Boolean(patientId),
    queryFn: () =>
      unwrap(api.GET('/api/appointments', { params: { query: { patientId: patientId as string } } })),
  });
}

export function useBookAppointment() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (body: BookAppointmentRequest) => unwrap(api.POST('/api/appointments', { body })),
    onSuccess: (_data, vars) => {
      // The booked slot must flip to BOOKED everywhere it shows, and the patient's appointment list grows.
      qc.invalidateQueries({ queryKey: schedulingKeys.all });
      qc.invalidateQueries({ queryKey: schedulingKeys.patientAppointments(vars.patientId) });
      qc.invalidateQueries({ queryKey: patientKeys.all });
    },
  });
}
