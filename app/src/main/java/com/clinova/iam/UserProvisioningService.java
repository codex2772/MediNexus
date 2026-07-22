package com.clinova.iam;

import com.clinova.shared.TenantContext;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates users within an organization. The caller must have {@link TenantContext} set to the
 * target org before calling, so the RLS-scoped insert lands under the right tenant. The raw password
 * is hashed here (ADR-0012) and never persisted or logged in the clear.
 */
@Service
public class UserProvisioningService {

    private final AppUserRepository users;
    private final ApplicationEventPublisher events;
    private final PasswordEncoder passwordEncoder;

    public UserProvisioningService(AppUserRepository users, ApplicationEventPublisher events,
                                   PasswordEncoder passwordEncoder) {
        this.users = users;
        this.events = events;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public UUID createUser(UUID id, UUID tenantId, UUID facilityId, UUID departmentId,
                           String email, String displayName, String role, String rawPassword, UUID actorId) {
        String passwordHash = passwordEncoder.encode(rawPassword);
        users.save(new AppUser(id, tenantId, facilityId, departmentId, email, displayName, role, passwordHash));
        events.publishEvent(new UserCreated(
                tenantId, actorId, id, email, Instant.now(),
                Map.of("email", email, "displayName", displayName, "role", role)));
        return id;
    }
}
