package com.clinova.communication;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Filter;

/**
 * A single outbound message (ADR-0018). Tenant-scoped: RLS + the shared {@code tenantFilter}.
 *
 * <p>Reminders carry {@code appointmentId} + {@code reminderType}, which form the unique idempotency
 * key ({@code uq_message_reminder}) that makes the DB reject a duplicate reminder (ADR-0018 §6).
 * Manual sends leave those NULL and instead reference the reused {@code lead_contact_log} entry.
 */
@Entity
@Table(name = "message_request")
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class MessageRequest {

    /** The single reminder offset we send in v1; the column anticipates multiple offsets later (ADR-0018 §6). */
    public static final String REMINDER_PRE_APPOINTMENT = "PRE_APPOINTMENT";

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "facility_id")
    private UUID facilityId;

    @Enumerated(EnumType.STRING)
    @Column(name = "recipient_type", nullable = false, updatable = false)
    private RecipientType recipientType;

    @Column(name = "recipient_id", nullable = false, updatable = false)
    private UUID recipientId;

    @Column(name = "recipient_phone")
    private String recipientPhone;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private MessageChannel channel;

    @Column(name = "template_key", nullable = false, updatable = false)
    private String templateKey;

    @Column(name = "rendered_content", nullable = false, updatable = false)
    private String renderedContent;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private MessageStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_type", nullable = false, updatable = false)
    private TriggerType triggerType;

    @Column(name = "appointment_id", updatable = false)
    private UUID appointmentId;

    @Column(name = "reminder_type", updatable = false)
    private String reminderType;

    @Column(name = "lead_contact_log_id", updatable = false)
    private UUID leadContactLogId;

    @Column(name = "provider_ref")
    private String providerRef;

    @Column(name = "failure_reason")
    private String failureReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "sent_at")
    private Instant sentAt;

    protected MessageRequest() {
    }

    private MessageRequest(UUID id, UUID tenantId, UUID facilityId, RecipientType recipientType, UUID recipientId,
                           String recipientPhone, MessageChannel channel, MessageTemplate template,
                           String renderedContent, TriggerType triggerType) {
        this.id = id;
        this.tenantId = tenantId;
        this.facilityId = facilityId;
        this.recipientType = recipientType;
        this.recipientId = recipientId;
        this.recipientPhone = recipientPhone;
        this.channel = channel;
        this.templateKey = template.name();
        this.renderedContent = renderedContent;
        this.triggerType = triggerType;
        this.status = MessageStatus.QUEUED;
    }

    /** Manual Lead follow-up (ADR-0018 §3). References the reused {@code lead_contact_log} entry. */
    public static MessageRequest manualLeadFollowUp(UUID id, UUID tenantId, UUID facilityId, UUID leadId,
                                                    String phone, MessageChannel channel, MessageTemplate template,
                                                    String renderedContent, UUID leadContactLogId) {
        MessageRequest m = new MessageRequest(id, tenantId, facilityId, RecipientType.LEAD, leadId, phone,
                channel, template, renderedContent, TriggerType.MANUAL);
        m.leadContactLogId = leadContactLogId;
        return m;
    }

    /** Automated appointment reminder (ADR-0018 §4/§6). Carries the idempotency key. */
    public static MessageRequest appointmentReminder(UUID id, UUID tenantId, UUID facilityId, UUID patientId,
                                                     String phone, MessageChannel channel, MessageTemplate template,
                                                     String renderedContent, UUID appointmentId, String reminderType) {
        MessageRequest m = new MessageRequest(id, tenantId, facilityId, RecipientType.PATIENT, patientId, phone,
                channel, template, renderedContent, TriggerType.APPOINTMENT_REMINDER);
        m.appointmentId = appointmentId;
        m.reminderType = reminderType;
        return m;
    }

    public void markSent(String providerRef) {
        this.status = MessageStatus.SENT;
        this.providerRef = providerRef;
        this.sentAt = Instant.now();
    }

    public void markFailed(String reason) {
        this.status = MessageStatus.FAILED;
        this.failureReason = reason;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public MessageStatus getStatus() {
        return status;
    }

    public String getRenderedContent() {
        return renderedContent;
    }

    public MessageChannel getChannel() {
        return channel;
    }

    public String getRecipientPhone() {
        return recipientPhone;
    }

    public String getTemplateKey() {
        return templateKey;
    }

    public TriggerType getTriggerType() {
        return triggerType;
    }

    public UUID getFacilityId() {
        return facilityId;
    }
}
