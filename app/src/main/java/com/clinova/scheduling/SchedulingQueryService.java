package com.clinova.scheduling;

import com.clinova.iam.UserDirectory;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read side of the scheduling slice (ADR-0027 conventions applied to a second module): list providers,
 * a provider's slots for a time window (the availability view), and a patient's appointments (the patient
 * detail "Care activity" wiring). All RLS-scoped to the caller's tenant.
 *
 * <p>Provider identity lives in {@code iam} (a provider references an iam user id); we resolve the display
 * name through {@link UserDirectory} — the same cross-module lookup IPD uses for its admitting doctor
 * (ADR-0023) — so scheduling still holds no identity of its own.
 *
 * <p><b>Known limits (flagged, Step 9):</b> slot windows are unpaginated (a day/week is bounded, so fine
 * for v1; a month/agenda view would need paging), and viewing is role-gated but not facility-filtered
 * (RLS scopes to tenant) — per-facility schedule filtering is a follow-up, same call as the patient list.
 */
@Service
public class SchedulingQueryService {

    /** A bookable provider: the iam user id, their display name + specialty, and default slot length. */
    public record ProviderView(UUID providerUserId, String name, String specialty, int defaultSlotMinutes) {
    }

    /** A slot (or booked appointment) — the availability grid's unit. {@code patientId} is set once BOOKED. */
    public record SlotView(UUID id, UUID providerUserId, UUID facilityId, Instant startAt, Instant endAt,
                           SlotState state, UUID patientId, BookedVia bookedVia) {
        static SlotView from(AppointmentSlot s) {
            return new SlotView(s.getId(), s.getProviderUserId(), s.getFacilityId(), s.getStartAt(),
                    s.getEndAt(), s.getState(), s.getPatientId(), s.getBookedVia());
        }
    }

    private final ScheduleProviderRepository providers;
    private final AppointmentSlotRepository slots;
    private final UserDirectory users;

    public SchedulingQueryService(ScheduleProviderRepository providers, AppointmentSlotRepository slots,
                                  UserDirectory users) {
        this.providers = providers;
        this.slots = slots;
        this.users = users;
    }

    @Transactional(readOnly = true)
    public List<ProviderView> listProviders() {
        return providers.findAll().stream()
                .map(p -> new ProviderView(
                        p.getProviderUserId(),
                        users.findDisplayName(p.getProviderUserId()).orElse("Provider"),
                        p.getSpecialty(),
                        p.getDefaultSlotMinutes()))
                .toList();
    }

    /** A provider's slots (any state) within [from, to). */
    @Transactional(readOnly = true)
    public List<SlotView> listSlots(UUID providerUserId, Instant from, Instant to) {
        return slots.findByProviderUserIdAndStartAtBetweenOrderByStartAtAsc(providerUserId, from, to).stream()
                .map(SlotView::from)
                .toList();
    }

    /** A patient's appointments (their booked slots), most recent first. */
    @Transactional(readOnly = true)
    public List<SlotView> listPatientAppointments(UUID patientId) {
        return slots.findByPatientIdOrderByStartAtDesc(patientId).stream()
                .map(SlotView::from)
                .toList();
    }

    /** One slot by id (used to re-check availability after a booking conflict). */
    @Transactional(readOnly = true)
    public Optional<SlotView> findSlot(UUID slotId) {
        return slots.findById(slotId).map(SlotView::from);
    }
}
