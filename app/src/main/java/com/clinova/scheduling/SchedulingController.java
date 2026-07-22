package com.clinova.scheduling;

import com.clinova.scheduling.AvailabilityService.OpenSlotCommand;
import com.clinova.scheduling.ProviderService.RegisterProviderCommand;
import com.clinova.scheduling.SchedulingQueryService.ProviderView;
import com.clinova.scheduling.SchedulingQueryService.SlotView;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Availability: register a provider profile, open bookable slots (writes, Steps 2–3), and read a
 * provider's availability for a window (GET, added for the frontend slice — ADR-0027).
 */
@RestController
@RequestMapping("/api/scheduling")
public class SchedulingController {

    public record RegisterProviderRequest(@NotNull UUID providerUserId, String specialty, Integer defaultSlotMinutes) {
    }

    public record OpenSlotRequest(@NotNull UUID providerUserId, @NotNull UUID facilityId, UUID departmentId,
                                  @NotNull Instant startAt, @NotNull Instant endAt) {
    }

    public record IdResponse(UUID id) {
    }

    private final ProviderService providerService;
    private final AvailabilityService availabilityService;
    private final SchedulingQueryService query;

    public SchedulingController(ProviderService providerService, AvailabilityService availabilityService,
                                SchedulingQueryService query) {
        this.providerService = providerService;
        this.availabilityService = availabilityService;
        this.query = query;
    }

    /** Bookable providers for the tenant — the availability view's provider picker. */
    @PreAuthorize("@access.canViewSchedule()")
    @GetMapping("/providers")
    public List<ProviderView> listProviders() {
        return query.listProviders();
    }

    /** A provider's slots within [from, to) — the availability day/week view. Times are ISO-8601 instants. */
    @PreAuthorize("@access.canViewSchedule()")
    @GetMapping("/slots")
    public List<SlotView> listSlots(
            @RequestParam UUID providerUserId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return query.listSlots(providerUserId, from, to);
    }

    @PreAuthorize("hasAnyRole('DOCTOR','ORGADMIN')")
    @PostMapping("/providers")
    public ResponseEntity<IdResponse> registerProvider(@RequestBody RegisterProviderRequest request) {
        int minutes = request.defaultSlotMinutes() != null ? request.defaultSlotMinutes() : 15;
        UUID id = providerService.registerProvider(
                new RegisterProviderCommand(request.providerUserId(), request.specialty(), minutes));
        return ResponseEntity.status(HttpStatus.CREATED).body(new IdResponse(id));
    }

    @PreAuthorize("@access.canManageSchedule(#request.facilityId())")
    @PostMapping("/slots")
    public ResponseEntity<IdResponse> openSlot(@RequestBody OpenSlotRequest request) {
        UUID id = availabilityService.openSlot(new OpenSlotCommand(
                request.providerUserId(), request.facilityId(), request.departmentId(),
                request.startAt(), request.endAt()));
        return ResponseEntity.status(HttpStatus.CREATED).body(new IdResponse(id));
    }
}
