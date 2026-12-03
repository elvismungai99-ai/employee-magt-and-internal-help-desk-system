package com.leavemgt.notification.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.leavemgt.helpdesk.repository.QueueMemberRepository;
import com.leavemgt.identity.entity.User;
import com.leavemgt.identity.repository.UserRepository;
import com.leavemgt.platform.entity.EventOutbox;
import com.leavemgt.platform.entity.Notification;
import com.leavemgt.platform.entity.NotificationChannel;
import com.leavemgt.platform.entity.NotificationStatus;
import com.leavemgt.platform.handler.DomainEventHandler;
import com.leavemgt.platform.repository.NotificationRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.*;

@Service
@Slf4j
public class NotificationDispatcher implements DomainEventHandler {

    private final NotificationRepository notificationRepository;
    private final UserRepository userRepository;
    private final QueueMemberRepository queueMemberRepository;
    private final NotificationSender notificationSender;
    private final ObjectMapper objectMapper;

    public NotificationDispatcher(NotificationRepository notificationRepository,
                                  UserRepository userRepository,
                                  QueueMemberRepository queueMemberRepository,
                                  NotificationSender notificationSender,
                                  ObjectMapper objectMapper) {
        this.notificationRepository = notificationRepository;
        this.userRepository = userRepository;
        this.queueMemberRepository = queueMemberRepository;
        this.notificationSender = notificationSender;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean canHandle(String eventType) {
        return "LeaveApproved".equalsIgnoreCase(eventType)
                || "LeaveRejected".equalsIgnoreCase(eventType)
                || "LeaveRequested".equalsIgnoreCase(eventType)
                || "SLABreached".equalsIgnoreCase(eventType)
                || "TicketCreated".equalsIgnoreCase(eventType)
                || "TicketAssigned".equalsIgnoreCase(eventType)
                || "TicketCommented".equalsIgnoreCase(eventType)
                || "TicketResolved".equalsIgnoreCase(eventType)
                || "TicketUnassigned".equalsIgnoreCase(eventType);
    }

    @Override
    @Transactional
    public void handle(EventOutbox event) throws Exception {
        JsonNode payload = objectMapper.readTree(event.getPayload());
        String eventType = event.getEventType();

        if ("LeaveApproved".equalsIgnoreCase(eventType)) {
            dispatchLeaveApproved(event, payload);
        } else if ("LeaveRejected".equalsIgnoreCase(eventType)) {
            dispatchLeaveRejected(event, payload);
        } else if ("LeaveRequested".equalsIgnoreCase(eventType)) {
            dispatchLeaveRequested(event, payload);
        } else if ("SLABreached".equalsIgnoreCase(eventType)) {
            dispatchSlaBreached(event, payload);
        } else if ("TicketCreated".equalsIgnoreCase(eventType)) {
            dispatchTicketCreated(event, payload);
        } else if ("TicketCommented".equalsIgnoreCase(eventType)) {
            dispatchTicketCommented(event, payload);
        } else if ("TicketResolved".equalsIgnoreCase(eventType)) {
            dispatchTicketResolved(event, payload);
        } else if ("TicketUnassigned".equalsIgnoreCase(eventType)) {
            dispatchTicketUnassigned(event, payload);
        } else if ("TicketAssigned".equalsIgnoreCase(eventType)) {
            dispatchTicketAssigned(event, payload);
        }
    }

    private void dispatchLeaveApproved(EventOutbox event, JsonNode payload) {
        UUID employeeId = UUID.fromString(payload.get("employeeId").asText());
        String startDate = payload.get("startDate").asText();
        String endDate = payload.get("endDate").asText();

        userRepository.findById(employeeId).ifPresent(employee -> {
            String message = "Your leave request for " + startDate + " to " + endDate + " has been approved.";
            createAndSend(employee, event, NotificationChannel.EMAIL, message);
            createAndSend(employee, event, NotificationChannel.WEBHOOK, message);
        });
    }

    private void dispatchLeaveRejected(EventOutbox event, JsonNode payload) {
        if (!payload.has("employeeId") || payload.get("employeeId").isNull()) return;
        UUID employeeId = UUID.fromString(payload.get("employeeId").asText());
        String startDate = payload.has("startDate") ? payload.get("startDate").asText() : "";
        String endDate = payload.has("endDate") ? payload.get("endDate").asText() : "";
        String reason = payload.has("reason") && !payload.get("reason").isNull() ? payload.get("reason").asText() : "";

        userRepository.findById(employeeId).ifPresent(employee -> {
            String message = "Your leave request for " + startDate + " to " + endDate + " was rejected."
                    + (!reason.isBlank() ? " Reason: " + reason : "");
            createAndSend(employee, event, NotificationChannel.EMAIL, message);
        });
    }

    private void dispatchLeaveRequested(EventOutbox event, JsonNode payload) {
        String employeeName = payload.has("employeeName") ? payload.get("employeeName").asText() : "An employee";
        String startDate = payload.has("startDate") ? payload.get("startDate").asText() : "";
        String endDate = payload.has("endDate") ? payload.get("endDate").asText() : "";
        String leaveTypeName = payload.has("leaveTypeName") ? payload.get("leaveTypeName").asText() : "Leave";
        String totalDays = payload.has("totalDays") ? payload.get("totalDays").asText() : "1";

        if (payload.has("managerId") && !payload.get("managerId").isNull() && !payload.get("managerId").asText().isBlank()) {
            try {
                UUID managerId = UUID.fromString(payload.get("managerId").asText());
                userRepository.findById(managerId).ifPresent(manager -> {
                    String message = String.format("New Leave Request: %s has submitted a request for %s days of %s (%s to %s) awaiting your review.",
                            employeeName, totalDays, leaveTypeName, startDate, endDate);
                    createAndSend(manager, event, NotificationChannel.EMAIL, message);
                    createAndSend(manager, event, NotificationChannel.WEBHOOK, message);
                });
            } catch (Exception ignored) {}
        }
    }

    private void dispatchSlaBreached(EventOutbox event, JsonNode payload) {
        String ticketNumber = payload.get("ticketNumber").asText();
        String priority = payload.has("priority") ? payload.get("priority").asText() : "UNKNOWN";
        String message = "SLA BREACH ALERT: Ticket " + ticketNumber + " (" + priority + ") has exceeded its SLA resolution deadline.";

        Set<User> recipients = new HashSet<>();

        // If assigned to an agent, alert the agent
        if (payload.has("assignedAgentId") && !payload.get("assignedAgentId").isNull() && !payload.get("assignedAgentId").asText().isBlank()) {
            try {
                UUID agentId = UUID.fromString(payload.get("assignedAgentId").asText());
                userRepository.findById(agentId).ifPresent(recipients::add);
            } catch (Exception ignored) {}
        }

        // Alert HR admins / supervisors
        List<User> hrAdmins = userRepository.findByRoleName("HR_ADMIN");
        recipients.addAll(hrAdmins);

        // Also alert queue members if queueId is present
        if (payload.has("queueId") && !payload.get("queueId").isNull() && !payload.get("queueId").asText().isBlank()) {
            try {
                UUID queueId = UUID.fromString(payload.get("queueId").asText());
                queueMemberRepository.findByQueueIdAndIsActiveTrue(queueId)
                        .forEach(qm -> recipients.add(qm.getAgentUser()));
            } catch (Exception ignored) {}
        }

        for (User recipient : recipients) {
            createAndSend(recipient, event, NotificationChannel.EMAIL, message);
            createAndSend(recipient, event, NotificationChannel.SLACK, message);
        }
    }

    private void dispatchTicketUnassigned(EventOutbox event, JsonNode payload) {
        String ticketNumber = payload.get("ticketNumber").asText();
        String message = "Ticket " + ticketNumber + " has been returned to the queue due to agent out-of-office.";

        if (payload.has("queueId") && !payload.get("queueId").isNull() && !payload.get("queueId").asText().isBlank()) {
            try {
                UUID queueId = UUID.fromString(payload.get("queueId").asText());
                queueMemberRepository.findByQueueIdAndIsActiveTrue(queueId).forEach(qm -> {
                    createAndSend(qm.getAgentUser(), event, NotificationChannel.EMAIL, message);
                });
            } catch (Exception ignored) {}
        }
    }

    private void dispatchTicketCreated(EventOutbox event, JsonNode payload) {
        String ticketNumber = payload.has("ticketNumber") ? payload.get("ticketNumber").asText() : "";
        String title = payload.has("title") ? payload.get("title").asText() : "New ticket";
        String requesterIdText = payload.has("requesterId") && !payload.get("requesterId").isNull()
                ? payload.get("requesterId").asText() : null;
        String message = "New Ticket " + ticketNumber + ": " + title;

        Set<User> recipients = new LinkedHashSet<>();
        if (payload.has("queueId") && !payload.get("queueId").isNull() && !payload.get("queueId").asText().isBlank()) {
            try {
                UUID queueId = UUID.fromString(payload.get("queueId").asText());
                queueMemberRepository.findByQueueIdAndIsActiveTrue(queueId)
                        .forEach(qm -> recipients.add(qm.getAgentUser()));
            } catch (Exception ignored) {}
        }
        if (recipients.isEmpty()) {
            recipients.addAll(userRepository.findByRoleName("HR_ADMIN"));
        }
        for (User recipient : recipients) {
            if (requesterIdText != null && requesterIdText.equals(recipient.getId().toString())) {
                continue;
            }
            createAndSend(recipient, event, NotificationChannel.EMAIL, message);
        }
    }

    private void dispatchTicketCommented(EventOutbox event, JsonNode payload) {
        String ticketNumber = payload.has("ticketNumber") ? payload.get("ticketNumber").asText() : "";
        String authorName = payload.has("authorName") ? payload.get("authorName").asText() : "Someone";
        String authorId = payload.has("authorId") && !payload.get("authorId").isNull() ? payload.get("authorId").asText() : "";
        String requesterId = payload.has("requesterId") && !payload.get("requesterId").isNull() ? payload.get("requesterId").asText() : "";
        String assignedAgentId = payload.has("assignedAgentId") && !payload.get("assignedAgentId").isNull() ? payload.get("assignedAgentId").asText() : "";
        String message = authorName + " replied on Ticket " + ticketNumber + ".";

        Set<User> recipients = new LinkedHashSet<>();
        if (!requesterId.isBlank() && !requesterId.equals(authorId)) {
            try {
                userRepository.findById(UUID.fromString(requesterId)).ifPresent(recipients::add);
            } catch (Exception ignored) {}
        } else if (!assignedAgentId.isBlank() && !assignedAgentId.equals(authorId)) {
            try {
                userRepository.findById(UUID.fromString(assignedAgentId)).ifPresent(recipients::add);
            } catch (Exception ignored) {}
        } else if (payload.has("queueId") && !payload.get("queueId").isNull() && !payload.get("queueId").asText().isBlank()) {
            try {
                UUID queueId = UUID.fromString(payload.get("queueId").asText());
                queueMemberRepository.findByQueueIdAndIsActiveTrue(queueId)
                        .forEach(qm -> recipients.add(qm.getAgentUser()));
            } catch (Exception ignored) {}
        }

        for (User recipient : recipients) {
            if (!recipient.getId().toString().equals(authorId)) {
                createAndSend(recipient, event, NotificationChannel.EMAIL, message);
            }
        }
    }

    private void dispatchTicketResolved(EventOutbox event, JsonNode payload) {
        if (!payload.has("requesterId") || payload.get("requesterId").isNull() || payload.get("requesterId").asText().isBlank()) {
            return;
        }
        String ticketNumber = payload.has("ticketNumber") ? payload.get("ticketNumber").asText() : "";
        String title = payload.has("title") ? payload.get("title").asText() : "";
        UUID requesterId = UUID.fromString(payload.get("requesterId").asText());
        String message = "Ticket " + ticketNumber + (!title.isBlank() ? " (" + title + ")" : "") + " has been resolved.";
        userRepository.findById(requesterId).ifPresent(requester ->
                createAndSend(requester, event, NotificationChannel.EMAIL, message));
    }

    private void dispatchTicketAssigned(EventOutbox event, JsonNode payload) {
        String ticketNumber = payload.get("ticketNumber").asText();
        String agentIdText = null;
        if (payload.has("agentId") && !payload.get("agentId").isNull() && !payload.get("agentId").asText().isBlank()) {
            agentIdText = payload.get("agentId").asText();
        } else if (payload.has("assignedAgentId") && !payload.get("assignedAgentId").isNull() && !payload.get("assignedAgentId").asText().isBlank()) {
            agentIdText = payload.get("assignedAgentId").asText();
        }
        if (agentIdText != null) {
            UUID agentId = UUID.fromString(agentIdText);
            userRepository.findById(agentId).ifPresent(agent -> {
                String message = "Ticket " + ticketNumber + " has been assigned to you.";
                createAndSend(agent, event, NotificationChannel.EMAIL, message);
            });
        }
    }

    private void createAndSend(User recipient, EventOutbox event, NotificationChannel channel, String message) {
        Notification notification = Notification.builder()
                .recipient(recipient)
                .event(event)
                .channel(channel)
                .message(message)
                .status(NotificationStatus.PENDING)
                .build();

        Notification saved = notificationRepository.save(notification);

        try {
            boolean delivered = notificationSender.send(saved);
            if (delivered) {
                saved.setStatus(NotificationStatus.SENT);
                saved.setSentAt(OffsetDateTime.now());
            } else {
                saved.setStatus(NotificationStatus.SKIPPED);
                saved.setSentAt(null);
            }
        } catch (Exception e) {
            log.warn("Failed to dispatch notification {} to {}: {}", saved.getId(), recipient.getEmail(), e.getMessage());
            saved.setStatus(NotificationStatus.FAILED);
        }

        notificationRepository.save(saved);
    }

    /**
     * Retries all notifications currently in FAILED status.
     * Called during polling cycles.
     */
    @Transactional
    public int retryFailedNotifications() {
        List<Notification> failedList = notificationRepository.findByStatus(NotificationStatus.FAILED);
        int recovered = 0;

        for (Notification n : failedList) {
            try {
                boolean delivered = notificationSender.send(n);
                if (delivered) {
                    n.setStatus(NotificationStatus.SENT);
                    n.setSentAt(OffsetDateTime.now());
                } else {
                    n.setStatus(NotificationStatus.SKIPPED);
                    n.setSentAt(null);
                }
                notificationRepository.save(n);
                recovered++;
                log.info("Successfully retried notification {} (status={})", n.getId(), n.getStatus());
            } catch (Exception e) {
                log.warn("Retry failed for notification {}: {}", n.getId(), e.getMessage());
            }
        }

        return recovered;
    }
}
