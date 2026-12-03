package com.leavemgt.platform.handler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.leavemgt.helpdesk.entity.Ticket;
import com.leavemgt.helpdesk.entity.TicketRoutingHistory;
import com.leavemgt.helpdesk.entity.TicketStatus;
import com.leavemgt.helpdesk.repository.QueueMemberRepository;
import com.leavemgt.helpdesk.repository.TicketRepository;
import com.leavemgt.helpdesk.repository.TicketRoutingHistoryRepository;
import com.leavemgt.identity.entity.User;
import com.leavemgt.identity.repository.UserRepository;
import com.leavemgt.leave.entity.LeaveRequest;
import com.leavemgt.leave.entity.OooSyncStatus;
import com.leavemgt.leave.entity.OutOfOfficeRecord;
import com.leavemgt.leave.repository.LeaveRequestRepository;
import com.leavemgt.leave.repository.OutOfOfficeRecordRepository;
import com.leavemgt.platform.entity.EventOutbox;
import com.leavemgt.platform.service.EventPublisherService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
@Slf4j
public class OooSyncHandler implements DomainEventHandler {

    private final OutOfOfficeRecordRepository oooRecordRepository;
    private final LeaveRequestRepository leaveRequestRepository;
    private final UserRepository userRepository;
    private final TicketRepository ticketRepository;
    private final TicketRoutingHistoryRepository routingHistoryRepository;
    private final EventPublisherService eventPublisherService;
    private final ObjectMapper objectMapper;

    @Autowired(required = false)
    private QueueMemberRepository queueMemberRepository;

    @Value("${app.timezone:Africa/Nairobi}")
    private String appTimezone = "Africa/Nairobi";

    public OooSyncHandler(OutOfOfficeRecordRepository oooRecordRepository,
                          LeaveRequestRepository leaveRequestRepository,
                          UserRepository userRepository,
                          TicketRepository ticketRepository,
                          TicketRoutingHistoryRepository routingHistoryRepository,
                          EventPublisherService eventPublisherService,
                          ObjectMapper objectMapper) {
        this.oooRecordRepository = oooRecordRepository;
        this.leaveRequestRepository = leaveRequestRepository;
        this.userRepository = userRepository;
        this.ticketRepository = ticketRepository;
        this.routingHistoryRepository = routingHistoryRepository;
        this.eventPublisherService = eventPublisherService;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean canHandle(String eventType) {
        return "LeaveApproved".equalsIgnoreCase(eventType) || "LeaveCancelled".equalsIgnoreCase(eventType);
    }

    @Override
    public void handle(EventOutbox event) throws Exception {
        if ("LeaveApproved".equalsIgnoreCase(event.getEventType())) {
            handleLeaveApproved(event);
        } else if ("LeaveCancelled".equalsIgnoreCase(event.getEventType())) {
            handleLeaveCancelled(event);
        }
    }

    private void handleLeaveApproved(EventOutbox event) throws Exception {
        // 1. Idempotency guard: check if already processed for this event ID
        if (oooRecordRepository.existsBySourceEventId(event.getId())) {
            log.info("Event {} already processed by OooSyncHandler. Skipping duplicate.", event.getId());
            return;
        }

        JsonNode payload = objectMapper.readTree(event.getPayload());
        UUID employeeId = UUID.fromString(payload.get("employeeId").asText());
        UUID leaveRequestId = UUID.fromString(payload.get("leaveRequestId").asText());
        LocalDate startDate = LocalDate.parse(payload.get("startDate").asText());
        LocalDate endDate = LocalDate.parse(payload.get("endDate").asText());

        LeaveRequest leaveRequest = leaveRequestRepository.findById(leaveRequestId).orElse(null);
        if (leaveRequest == null) {
            log.warn("LeaveRequest {} not found for Outbox event {}. Skipping OOO record generation.", leaveRequestId, event.getId());
            return;
        }

        User employee = userRepository.findById(employeeId).orElse(null);
        if (employee == null) {
            log.warn("Employee {} not found for Outbox event {}. Skipping OOO record generation.", employeeId, event.getId());
            return;
        }

        UUID delegateId = null;
        if (payload.has("delegateId") && !payload.get("delegateId").asText().isBlank()) {
            try {
                delegateId = UUID.fromString(payload.get("delegateId").asText());
            } catch (Exception ignored) {}
        }
        User delegate = delegateId != null ? userRepository.findById(delegateId).orElse(null) : null;

        // 2. Insert OutOfOfficeRecord tagged with source_event_id and delegate
        OutOfOfficeRecord oooRecord = OutOfOfficeRecord.builder()
                .leaveRequest(leaveRequest)
                .user(employee)
                .delegate(delegate)
                .startDate(startDate)
                .endDate(endDate)
                .syncStatus(OooSyncStatus.SYNCED)
                .sourceEventId(event.getId())
                .build();
        oooRecordRepository.save(oooRecord);
        log.info("Created OutOfOfficeRecord for employee {} ({} to {}, delegate={}) linked to event {}",
                employee.getEmail(), startDate, endDate, delegate != null ? delegate.getEmail() : "NONE", event.getId());

        // 3. Only reroute open tickets immediately if the leave is active today;
        // future-dated leave will be handed over on its startDate by sweepActiveOooRecords()
        LocalDate today = LocalDate.now(resolveZoneId());
        if (!startDate.isAfter(today) && !endDate.isBefore(today)) {
            int reroutedCount = rerouteOpenTicketsForEmployee(employeeId, employee.getEmail(), "OOO_REROUTE", delegate);
            log.info("OOO sync processed for employee {}: {} ticket(s) re-routed immediately (leave active today)",
                    employee.getEmail(), reroutedCount);
        } else {
            log.info("OOO record scheduled for future leave ({} to {}) for employee {}; tickets remain assigned until start date",
                    startDate, endDate, employee.getEmail());
        }
    }

    /**
     * Scheduled sweep that hands over open tickets for any agent whose approved leave is active today.
     */
    @org.springframework.scheduling.annotation.Scheduled(cron = "${app.scheduling.ooo-sweep-cron:0 5 * * * *}")
    @Transactional
    public int sweepActiveOooRecords() {
        LocalDate today = LocalDate.now(resolveZoneId());
        List<OutOfOfficeRecord> activeRecords = oooRecordRepository
                .findBySyncStatusAndStartDateLessThanEqualAndEndDateGreaterThanEqual(
                        OooSyncStatus.SYNCED, today, today);

        if (activeRecords.isEmpty()) {
            return 0;
        }

        int totalRerouted = 0;
        for (OutOfOfficeRecord record : activeRecords) {
            if (record.getUser() != null) {
                totalRerouted += rerouteOpenTicketsForEmployee(
                        record.getUser().getId(),
                        record.getUser().getEmail(),
                        "OOO_REROUTE",
                        record.getDelegate()
                );
            }
        }

        if (totalRerouted > 0) {
            log.info("Daily OOO sweep completed: rerouted {} ticket(s) across {} active OOO agent(s)",
                    totalRerouted, activeRecords.size());
        }
        return totalRerouted;
    }

    /**
     * Atomically transfers open tickets for an OOO employee to their designated coverage delegate
     * (only if the delegate is active, not OOO, and belongs to the ticket's queue),
     * or unassigns them back to queue triage if no eligible delegate is available.
     */
    public int rerouteOpenTicketsForEmployee(UUID employeeId, String employeeEmail, String reason, User delegate) {
        List<Ticket> openTickets = ticketRepository.findOpenTicketsByAssignedAgentId(
                employeeId,
                List.of(TicketStatus.RESOLVED, TicketStatus.CLOSED)
        );

        LocalDate today = LocalDate.now(resolveZoneId());
        boolean delegateAvailable = delegate != null
                && "ACTIVE".equalsIgnoreCase(delegate.getStatus())
                && !oooRecordRepository.isUserCurrentlyOoo(delegate.getId(), OooSyncStatus.SYNCED, today);

        boolean isDelegateHrAdmin = delegate != null && delegate.getRoles() != null && delegate.getRoles().stream()
                .anyMatch(r -> "HR_ADMIN".equalsIgnoreCase(r.getName()) || "ROLE_HR_ADMIN".equalsIgnoreCase(r.getName()));

        for (Ticket ticket : openTickets) {
            User previousAgent = ticket.getAssignedAgent();

            boolean canAssignToDelegate = delegateAvailable && (
                    isDelegateHrAdmin
                    || ticket.getQueue() == null
                    || queueMemberRepository == null
                    || queueMemberRepository.isAgentActiveInQueue(ticket.getQueue().getId(), delegate.getId())
            );

            if (canAssignToDelegate) {
                // Transfer ownership directly to nominated coverage delegate
                ticket.setAssignedAgent(delegate);
                ticket.setStatus(TicketStatus.ASSIGNED);
                ticketRepository.save(ticket);

                String delegateReason = "Reassigned to designated coverage delegate (" + delegate.getFullName() + ") while " + employeeEmail + " is on approved leave";
                TicketRoutingHistory history = TicketRoutingHistory.builder()
                        .ticket(ticket)
                        .previousAgent(previousAgent)
                        .newAgent(delegate)
                        .reason(delegateReason)
                        .changedBy(previousAgent)
                        .build();
                routingHistoryRepository.save(history);

                log.info("Transferred ticket {} from OOO agent {} to delegate {}",
                        ticket.getTicketNumber(), employeeEmail, delegate.getEmail());

                eventPublisherService.publishEvent(
                        "TicketAssigned",
                        "HELPDESK",
                        Map.of(
                                "ticketId", ticket.getId().toString(),
                                "ticketNumber", ticket.getTicketNumber(),
                                "assignedAgentId", delegate.getId().toString(),
                                "assignedAgentName", delegate.getFullName(),
                                "reason", delegateReason
                        )
                );
            } else {
                // Return to queue triage
                ticket.setAssignedAgent(null);
                ticket.setStatus(TicketStatus.TRIAGED);
                ticketRepository.save(ticket);

                TicketRoutingHistory history = TicketRoutingHistory.builder()
                        .ticket(ticket)
                        .previousAgent(previousAgent)
                        .newAgent(null)
                        .reason(reason)
                        .changedBy(previousAgent)
                        .build();
                routingHistoryRepository.save(history);

                log.info("Unassigned ticket {} from OOO agent {} (reason={}): status set to TRIAGED",
                        ticket.getTicketNumber(), employeeEmail, reason);

                eventPublisherService.publishEvent(
                        "TicketUnassigned",
                        "HELPDESK",
                        Map.of(
                                "ticketId", ticket.getId().toString(),
                                "ticketNumber", ticket.getTicketNumber(),
                                "queueId", ticket.getQueue() != null ? ticket.getQueue().getId().toString() : "",
                                "previousAgentId", employeeId.toString(),
                                "reason", reason
                        )
                );
            }
        }
        return openTickets.size();
    }

    private void handleLeaveCancelled(EventOutbox event) throws Exception {
        JsonNode payload = objectMapper.readTree(event.getPayload());
        UUID leaveRequestId = UUID.fromString(payload.get("leaveRequestId").asText());

        List<OutOfOfficeRecord> records = oooRecordRepository.findByLeaveRequestId(leaveRequestId);
        for (OutOfOfficeRecord record : records) {
            record.setSyncStatus(OooSyncStatus.REVOKED);
            oooRecordRepository.save(record);
            log.info("Revoked OutOfOfficeRecord {} for cancelled leave request {}", record.getId(), leaveRequestId);
        }
    }

    private ZoneId resolveZoneId() {
        try {
            return ZoneId.of(appTimezone != null && !appTimezone.isBlank() ? appTimezone.trim() : "Africa/Nairobi");
        } catch (Exception e) {
            return ZoneId.of("Africa/Nairobi");
        }
    }
}
