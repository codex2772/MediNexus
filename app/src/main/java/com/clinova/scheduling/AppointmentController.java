package com.clinova.scheduling;

import com.clinova.scheduling.AppointmentBookingService.BookAppointmentCommand;
import com.clinova.scheduling.SchedulingQueryService.SlotView;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Books an OPEN slot for a patient (Step 4), and lists a patient's appointments (GET, ADR-0027). Booking conflicts map to a clean 409 (ADR-0014). */
@RestController
@RequestMapping("/api/appointments")
public class AppointmentController {

    public record BookAppointmentRequest(@NotNull UUID slotId, @NotNull UUID patientId,
                                         @NotNull UUID facilityId, BookedVia bookedVia) {
    }

    public record AppointmentResponse(UUID slotId, String state, UUID patientId, UUID providerUserId) {
    }

    private final AppointmentBookingService booking;
    private final SchedulingQueryService query;

    public AppointmentController(AppointmentBookingService booking, SchedulingQueryService query) {
        this.booking = booking;
        this.query = query;
    }

    /** A patient's appointments (their booked slots) — wires the patient detail "Care activity" area. */
    @PreAuthorize("@access.canViewSchedule()")
    @GetMapping
    public List<SlotView> listForPatient(@RequestParam UUID patientId) {
        return query.listPatientAppointments(patientId);
    }

    // RBAC (booking role) + ABAC (target facility in the caller's scope); the service additionally
    // verifies the slot actually belongs to that facility.
    @PreAuthorize("@access.canBookAppointment(#request.facilityId())")
    @PostMapping
    public ResponseEntity<AppointmentResponse> book(@RequestBody BookAppointmentRequest request) {
        AppointmentSlot slot = booking.book(new BookAppointmentCommand(
                request.slotId(), request.patientId(), request.facilityId(), request.bookedVia()));
        return ResponseEntity.status(HttpStatus.CREATED).body(new AppointmentResponse(
                slot.getId(), slot.getState().name(), slot.getPatientId(), slot.getProviderUserId()));
    }

    @ExceptionHandler(SlotAlreadyBookedException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    public Map<String, String> onAlreadyBooked(SlotAlreadyBookedException e) {
        return Map.of("error", "slot_already_booked");
    }

    @ExceptionHandler(SlotNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public Map<String, String> onNotFound(SlotNotFoundException e) {
        return Map.of("error", "slot_not_found");
    }

    @ExceptionHandler(SlotFacilityMismatchException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public Map<String, String> onFacilityMismatch(SlotFacilityMismatchException e) {
        return Map.of("error", "facility_mismatch");
    }
}
