package com.clinova;

import com.clinova.iam.UserProvisioningService;
import com.clinova.scheduling.AvailabilityService;
import com.clinova.scheduling.AvailabilityService.OpenSlotCommand;
import com.clinova.scheduling.ProviderService;
import com.clinova.scheduling.ProviderService.RegisterProviderCommand;
import com.clinova.shared.TenantContext;
import com.clinova.tenant.FacilityService;
import com.clinova.tenant.FacilityService.RegisterFacilityCommand;
import com.clinova.tenant.TenantProvisioningService;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Seeds one demo tenant + admin user with fixed ids so the README curl works out of the box.
 * Idempotent. Lives in the application root package (not a bounded context) — it is composition
 * glue, so it may orchestrate across the tenant and iam modules.
 */
@Component
@ConditionalOnProperty(name = "clinova.seed-demo-data", havingValue = "true", matchIfMissing = true)
public class DemoDataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);

    static final UUID DEMO_TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    static final UUID DEMO_USER = UUID.fromString("22222222-2222-2222-2222-222222222222");
    static final UUID DEMO_FACILITY = UUID.fromString("33333333-3333-3333-3333-333333333333");
    static final UUID DEMO_DOCTOR = UUID.fromString("44444444-4444-4444-4444-444444444444");
    static final UUID DEMO_NURSE = UUID.fromString("66666666-6666-6666-6666-666666666666");
    static final UUID DEMO_ORGADMIN = UUID.fromString("77777777-7777-7777-7777-777777777777");
    static final UUID DEMO_PHARMACIST = UUID.fromString("88888888-8888-8888-8888-888888888888");
    static final UUID DEMO_LAB_TECH = UUID.fromString("99999999-9999-9999-9999-999999999999");
    static final String DEMO_SLUG = "sunrise";
    static final String DEMO_PASSWORD = "demo-pass-123";
    private static final UUID SYSTEM_ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");

    private final TenantProvisioningService tenants;
    private final UserProvisioningService users;
    private final ProviderService providers;
    private final AvailabilityService availability;
    private final FacilityService facilities;

    public DemoDataSeeder(TenantProvisioningService tenants, UserProvisioningService users,
                          ProviderService providers, AvailabilityService availability,
                          FacilityService facilities) {
        this.tenants = tenants;
        this.users = users;
        this.providers = providers;
        this.availability = availability;
        this.facilities = facilities;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (tenants.exists(DEMO_TENANT)) {
            log.info("Demo tenant already present; skipping seed.");
            return;
        }
        tenants.createOrganization(DEMO_TENANT, DEMO_SLUG, "Sunrise Multi-Speciality Clinic");
        UUID slotId;
        TenantContext.set(DEMO_TENANT, SYSTEM_ACTOR);
        try {
            // Register the facility with a (PLACEHOLDER) GSTIN so invoices can be issued as tax invoices.
            facilities.registerFacility(new RegisterFacilityCommand(DEMO_FACILITY, "Sunrise — Main Branch",
                    "27AAAAA0000A1Z5", "Sunrise Multi-Speciality Clinic Pvt Ltd", "12 MG Road, Pune", "27"));
            users.createUser(DEMO_USER, DEMO_TENANT, DEMO_FACILITY, null,
                    "reception@sunrise.test", "Front Desk", "Receptionist", DEMO_PASSWORD, SYSTEM_ACTOR);
            users.createUser(DEMO_DOCTOR, DEMO_TENANT, DEMO_FACILITY, null,
                    "dr.rao@sunrise.test", "Dr. Rao", "Doctor", DEMO_PASSWORD, SYSTEM_ACTOR);
            // Hospital-OS roles (ADR-0023): NURSE runs ward operations; ORGADMIN sets up wards/beds.
            users.createUser(DEMO_NURSE, DEMO_TENANT, DEMO_FACILITY, null,
                    "nurse@sunrise.test", "Ward Nurse", "Nurse", DEMO_PASSWORD, SYSTEM_ACTOR);
            users.createUser(DEMO_ORGADMIN, DEMO_TENANT, DEMO_FACILITY, null,
                    "admin@sunrise.test", "Org Admin", "Orgadmin", DEMO_PASSWORD, SYSTEM_ACTOR);
            // Pharmacy (ADR-0025): PHARMACIST is a distinct licensed function — dispenses + manages stock.
            users.createUser(DEMO_PHARMACIST, DEMO_TENANT, DEMO_FACILITY, null,
                    "pharmacist@sunrise.test", "Pharmacy Desk", "Pharmacist", DEMO_PASSWORD, SYSTEM_ACTOR);
            // Lab (ADR-0026): LAB_TECHNICIAN runs the bench — collect/result/report; the doctor orders.
            users.createUser(DEMO_LAB_TECH, DEMO_TENANT, DEMO_FACILITY, null,
                    "labtech@sunrise.test", "Lab Bench", "Lab_technician", DEMO_PASSWORD, SYSTEM_ACTOR);
            providers.registerProvider(new RegisterProviderCommand(DEMO_DOCTOR, "Dermatology", 15));
            Instant start = Instant.parse("2026-09-01T09:00:00Z");
            slotId = availability.openSlot(new OpenSlotCommand(
                    DEMO_DOCTOR, DEMO_FACILITY, null, start, start.plusSeconds(15 * 60)));
            // Near-term open slots (IST clinic hours) so the scheduling UI (ADR-0027) shows real
            // availability out of the box: the next 5 days, 09:00–11:30, 30-minute slots. All OPEN —
            // the booking demo turns one BOOKED. UNIQUE(tenant,provider,start_at) keeps this idempotent.
            ZoneId ist = ZoneId.of("Asia/Kolkata");
            LocalDate day0 = LocalDate.now(ist);
            int[][] times = {{9, 0}, {9, 30}, {10, 0}, {10, 30}, {11, 0}, {11, 30}};
            for (int d = 0; d < 5; d++) {
                LocalDate day = day0.plusDays(d);
                for (int[] hm : times) {
                    Instant s = day.atTime(hm[0], hm[1]).atZone(ist).toInstant();
                    availability.openSlot(new OpenSlotCommand(
                            DEMO_DOCTOR, DEMO_FACILITY, null, s, s.plusSeconds(30 * 60)));
                }
            }
        } finally {
            TenantContext.clear();
        }
        log.info("""

                ============================================================
                 Clinova demo data seeded. The tenant now comes from the host subdomain (ADR-0013);
                 with curl, set the Host header (no wildcard DNS needed locally):

                 1) Get a token (tenant = the '{}' subdomain; no tenantId in the body):
                   curl -s -X POST http://localhost:8080/api/auth/login \\
                     -H 'Host: {}.clinova.in' -H 'Content-Type: application/json' \\
                     -d '{"email":"reception@sunrise.test","password":"{}"}'

                 2) Register a patient with it (same Host) — note the returned patient "id":
                   TOKEN=<accessToken from step 1>
                   curl -i -X POST http://localhost:8080/api/patients \\
                     -H 'Host: {}.clinova.in' -H "Authorization: Bearer $TOKEN" \\
                     -H 'Content-Type: application/json' \\
                     -d '{"fullName":"Asha Rao","phone":"+919812345678","gender":"female","dateOfBirth":"1990-04-12","facilityId":"{}"}'

                 3) Book Dr. Rao's open slot for that patient (Scheduling slice, ADR-0014):
                   curl -i -X POST http://localhost:8080/api/appointments \\
                     -H 'Host: {}.clinova.in' -H "Authorization: Bearer $TOKEN" \\
                     -H 'Content-Type: application/json' \\
                     -d '{"slotId":"{}","patientId":"<patient id from step 2>","facilityId":"{}"}'
                   # 201 first time; a second attempt on the same slot -> 409 (no double-booking).
                ============================================================
                """, DEMO_SLUG, DEMO_SLUG, DEMO_PASSWORD, DEMO_SLUG, DEMO_FACILITY, DEMO_SLUG, slotId, DEMO_FACILITY);
    }
}
