package com.clinova.lead;

import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lead's public lookup API. Lets the {@code communication} module read the contact details and
 * opt-out state it needs to send a manual follow-up (ADR-0018) without reaching into Lead internals —
 * the same boundary discipline {@link com.clinova.patient.PatientDirectory} provides for Patient.
 */
@Service
public class LeadDirectory {

    /** Minimal contact snapshot for messaging: who and where (consent is checked separately). RLS-scoped. */
    public record LeadContactInfo(UUID leadId, String contactName, String phone, UUID facilityId) {
    }

    private final LeadRepository leads;

    public LeadDirectory(LeadRepository leads) {
        this.leads = leads;
    }

    @Transactional(readOnly = true)
    public Optional<LeadContactInfo> findContactInfo(UUID leadId) {
        return leads.findById(leadId).map(l -> new LeadContactInfo(
                l.getId(), l.getContactName(), l.getContactPhone(), l.getFacilityId()));
    }
}
