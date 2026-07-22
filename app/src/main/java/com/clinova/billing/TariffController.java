package com.clinova.billing;

import com.clinova.ipd.WardType;
import com.clinova.billing.TariffService.SetTariffCommand;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Bed-day tariff management (ADR-0024) — finance config, so {@code canManageBilling} (RECEPTIONIST/ORGADMIN),
 * same as other billing operations. Rates are placeholders pending CA review (ADR-0017 posture).
 */
@RestController
@RequestMapping("/api/billing/bed-day-tariffs")
public class TariffController {

    public record SetTariffRequest(@NotNull UUID facilityId, @NotNull WardType wardType,
                                   @Positive long ratePaise, String hsnSacCode,
                                   @NotNull TaxCategory taxCategory, int gstRatePercent) {
    }

    public record IdResponse(UUID id) {
    }

    private final TariffService tariffs;

    public TariffController(TariffService tariffs) {
        this.tariffs = tariffs;
    }

    @PreAuthorize("@access.canManageBilling(#request.facilityId())")
    @PostMapping
    public ResponseEntity<IdResponse> setTariff(@RequestBody SetTariffRequest request) {
        UUID id = tariffs.setTariff(new SetTariffCommand(request.facilityId(), request.wardType(),
                request.ratePaise(), request.hsnSacCode(), request.taxCategory(), request.gstRatePercent()));
        return ResponseEntity.status(HttpStatus.CREATED).body(new IdResponse(id));
    }
}
