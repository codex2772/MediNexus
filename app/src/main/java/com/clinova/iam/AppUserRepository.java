package com.clinova.iam;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AppUserRepository extends JpaRepository<AppUser, UUID> {

    /** Scoped to the current tenant by RLS + the tenant @Filter, so email need only be unique per tenant. */
    Optional<AppUser> findByEmail(String email);
}
