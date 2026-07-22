package com.clinova.communication;

import com.clinova.communication.CommunicationExceptions.NoRecipientPhoneException;
import com.clinova.communication.CommunicationExceptions.OutsideSendWindowException;
import com.clinova.communication.CommunicationExceptions.RecipientNotFoundException;
import com.clinova.communication.CommunicationExceptions.RecipientOptedOutException;
import com.clinova.communication.MessageProvider.OutboundMessage;
import com.clinova.communication.MessageProvider.SendOutcome;
import com.clinova.consent.ConsentDirectory;
import com.clinova.consent.ConsentPurpose;
import com.clinova.consent.ConsentSubjectType;
import com.clinova.lead.ContactChannel;
import com.clinova.lead.LeadDirectory;
import com.clinova.lead.LeadDirectory.LeadContactInfo;
import com.clinova.lead.LeadService;
import com.clinova.lead.LeadService.LogContactCommand;
import com.clinova.patient.PatientDirectory;
import com.clinova.patient.PatientDirectory.PatientContactInfo;
import com.clinova.scheduling.SchedulingDirectory.DueAppointment;
import com.clinova.shared.TenantContext;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sends real messages (ADR-0018), two ways: manual Lead follow-up and automated appointment reminders.
 * Both go through {@link #dispatch} — a consent gate and send-window guard sit in front, and the
 * provider is the swappable {@link MessageProvider} seam.
 *
 * <p>Reads recipient contact through the owning modules' public directories ({@code lead},
 * {@code patient}) and <b>real per-purpose consent</b> through {@code consent}'s {@link ConsentDirectory}
 * (ADR-0019 — replacing the retired {@code do_not_contact} flag); it never touches their internals. The
 * manual path reuses the Lead's {@code lead_contact_log} rather than duplicating a contact record (ADR-0015).
 * The consent check runs immediately before each send, never cached ahead of time (ADR-0018/0019).
 */
@Service
public class MessagingService {

    /** Manual follow-up on a Lead. {@code channel} may be null → the configured default. */
    public record SendLeadFollowUpCommand(UUID leadId, MessageChannel channel, UUID facilityId) {
    }

    private final MessageRequestRepository messages;
    private final MessageProvider provider;
    private final SendWindowGuard sendWindow;
    private final LeadDirectory leadDirectory;
    private final LeadService leadService;
    private final PatientDirectory patientDirectory;
    private final ConsentDirectory consent;
    private final MessageDispatchTx dispatchTx;
    private final ApplicationEventPublisher events;
    private final MessageChannel defaultChannel;
    private final DateTimeFormatter reminderTimeFormat;

    public MessagingService(MessageRequestRepository messages, MessageProvider provider,
                            SendWindowGuard sendWindow, LeadDirectory leadDirectory, LeadService leadService,
                            PatientDirectory patientDirectory, ConsentDirectory consent, MessageDispatchTx dispatchTx,
                            ApplicationEventPublisher events,
                            @Value("${clinova.comm.default-channel:SMS}") MessageChannel defaultChannel,
                            @Value("${clinova.comm.zone:Asia/Kolkata}") String zone) {
        this.messages = messages;
        this.provider = provider;
        this.sendWindow = sendWindow;
        this.leadDirectory = leadDirectory;
        this.leadService = leadService;
        this.patientDirectory = patientDirectory;
        this.consent = consent;
        this.dispatchTx = dispatchTx;
        this.events = events;
        this.defaultChannel = defaultChannel;
        this.reminderTimeFormat = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH)
                .withZone(ZoneId.of(zone));
    }

    /**
     * Manual Lead follow-up. Consent-gated and window-guarded; outside the window a human-initiated
     * send is <b>rejected</b> (not queued) so the operator knows it didn't go (ADR-0018 §5). Records the
     * contact attempt on the Lead's existing log and links the message to it.
     */
    @Transactional
    public UUID sendLeadFollowUp(SendLeadFollowUpCommand command) {
        UUID tenant = requireTenant();
        UUID actor = TenantContext.getActor();

        LeadContactInfo lead = leadDirectory.findContactInfo(command.leadId())
                .orElseThrow(() -> new RecipientNotFoundException(command.leadId()));
        if (lead.facilityId() == null || !lead.facilityId().equals(command.facilityId())) {
            throw new IllegalArgumentException("Lead facility mismatch");
        }
        if (lead.phone() == null || lead.phone().isBlank()) {
            throw new NoRecipientPhoneException(command.leadId());
        }
        // Consent gate (ADR-0019): a manual follow-up is MARKETING — checked immediately before send.
        if (!consent.mayContact(ConsentSubjectType.LEAD, command.leadId(), ConsentPurpose.MARKETING_COMMUNICATION)) {
            throw new RecipientOptedOutException(command.leadId());
        }
        if (!sendWindow.isWithinWindow()) {
            throw new OutsideSendWindowException();                       // manual → REJECT (ADR-0018 §5)
        }

        MessageChannel channel = command.channel() != null ? command.channel() : defaultChannel;
        String content = MessageTemplate.LEAD_FOLLOW_UP.render(lead.contactName());

        // Reuse the Lead's contact log (ADR-0015 Step 4) rather than duplicating a contact record.
        UUID contactLogId = leadService.logContact(new LogContactCommand(
                command.leadId(), toContactChannel(channel), "Follow-up message: " + content, command.facilityId()));

        UUID messageId = UUID.randomUUID();
        MessageRequest message = MessageRequest.manualLeadFollowUp(messageId, tenant, lead.facilityId(),
                command.leadId(), lead.phone(), channel, MessageTemplate.LEAD_FOLLOW_UP, content, contactLogId);
        messages.save(message);

        dispatch(message, actor);
        return messageId;
    }

    /**
     * Automated appointment reminder — idempotent (ADR-0018 §6) and window-holding (§5). Deliberately
     * <b>not</b> {@code @Transactional}: it orchestrates two short transactions ({@link MessageDispatchTx})
     * with the external provider call between them, so no transaction is held open across the network
     * call and — critically — the duplicate-insert failure is caught <em>after</em> its transaction has
     * rolled back (catching a flush failure inside its own transaction would raise
     * {@code UnexpectedRollbackException} at commit). Called by the poller with {@link TenantContext} bound.
     *
     * <p>Under concurrent polls only one writer's {@link MessageDispatchTx#insertQueued} succeeds; the
     * loser takes the unique-constraint violation and returns <em>before</em> the provider is called — one
     * row, one provider call.
     */
    public void sendAppointmentReminder(DueAppointment due) {
        UUID tenant = requireTenant();
        UUID actor = TenantContext.getActor();
        String reminderType = MessageRequest.REMINDER_PRE_APPOINTMENT;

        // Fast path only; the unique constraint in insertQueued() is the authoritative idempotency guard.
        if (messages.existsByAppointmentIdAndReminderType(due.appointmentId(), reminderType)) {
            return;
        }

        PatientContactInfo patient = patientDirectory.findContactInfo(due.patientId()).orElse(null);
        if (patient == null || patient.phone() == null || patient.phone().isBlank()) {
            return;                                                       // nothing to send to
        }
        // Consent gate (ADR-0019): a reminder is TREATMENT_COMMUNICATION — checked immediately before send.
        if (!consent.mayContact(ConsentSubjectType.PATIENT, due.patientId(), ConsentPurpose.TREATMENT_COMMUNICATION)) {
            return;                                                       // suppress, no row
        }
        if (!sendWindow.isWithinWindow()) {
            return;                                                       // reminder → HOLD; next in-window poll sends it
        }

        String content = MessageTemplate.APPOINTMENT_REMINDER.render(
                patient.fullName(), reminderTimeFormat.format(due.startAt()));
        MessageRequest message = MessageRequest.appointmentReminder(UUID.randomUUID(), tenant, due.facilityId(),
                due.patientId(), patient.phone(), defaultChannel, MessageTemplate.APPOINTMENT_REMINDER, content,
                due.appointmentId(), reminderType);

        UUID messageId;
        try {
            messageId = dispatchTx.insertQueued(message);                // DB rejects the second writer here
        } catch (DataIntegrityViolationException duplicate) {
            return;                                                       // concurrent poll won the race — do NOT send
        }

        SendOutcome outcome = provider.send(new OutboundMessage(
                message.getChannel(), message.getRecipientPhone(), message.getTemplateKey(), message.getRenderedContent()));
        dispatchTx.finalizeSend(messageId, outcome, actor);
    }

    /** Manual path: call the provider inside the same transaction and audit the terminal state (ADR-0018 §7). */
    private void dispatch(MessageRequest message, UUID actor) {
        SendOutcome outcome = provider.send(new OutboundMessage(
                message.getChannel(), message.getRecipientPhone(), message.getTemplateKey(), message.getRenderedContent()));
        if (outcome.accepted()) {
            message.markSent(outcome.providerRef());
        } else {
            message.markFailed(outcome.failureReason());
        }
        messages.save(message);

        Map<String, Object> snapshot = new HashMap<>();
        snapshot.put("channel", message.getChannel().name());
        snapshot.put("templateKey", message.getTemplateKey());
        snapshot.put("triggerType", message.getTriggerType().name());
        snapshot.put("status", message.getStatus().name());
        events.publishEvent(new MessageDispatched(message.getTenantId(), actor, message.getId(),
                message.getStatus(), message.getChannel(), message.getTriggerType(), Instant.now(), snapshot));
    }

    private static ContactChannel toContactChannel(MessageChannel channel) {
        return channel == MessageChannel.WHATSAPP ? ContactChannel.WHATSAPP : ContactChannel.SMS;
    }

    private static UUID requireTenant() {
        UUID tenant = TenantContext.getTenant();
        if (tenant == null) {
            throw new IllegalStateException("No tenant bound to the current transaction");
        }
        return tenant;
    }
}
