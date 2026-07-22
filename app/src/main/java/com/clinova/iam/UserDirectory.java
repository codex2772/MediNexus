package com.clinova.iam;

import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * iam's public user-lookup API. Lets other modules resolve/validate a user reference (e.g. IPD's admitting
 * doctor, ADR-0023) without reaching into iam internals or reinventing a provider concept — the same
 * boundary discipline as {@code PatientDirectory}/{@code FacilityDirectory}.
 */
@Service
public class UserDirectory {

    private final AppUserRepository users;

    public UserDirectory(AppUserRepository users) {
        this.users = users;
    }

    /** Does this user exist in the current tenant? RLS-scoped. */
    @Transactional(readOnly = true)
    public boolean exists(UUID userId) {
        return users.findById(userId).isPresent();
    }

    /**
     * The user's display name (e.g. "Dr. Rao"), for other modules that reference a user by id and need to
     * show who they are — e.g. Scheduling rendering a provider (ADR-0014 UI / ADR-0027). RLS-scoped.
     */
    @Transactional(readOnly = true)
    public Optional<String> findDisplayName(UUID userId) {
        return users.findById(userId).map(AppUser::getDisplayName);
    }
}
