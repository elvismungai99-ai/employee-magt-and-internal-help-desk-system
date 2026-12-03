package com.leavemgt.platform.controller;

import com.leavemgt.common.dto.ApiResponse;
import com.leavemgt.platform.dto.NotificationResponse;
import com.leavemgt.platform.entity.Notification;
import com.leavemgt.platform.repository.NotificationRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.OffsetDateTime;
import java.util.*;

@RestController
@RequestMapping("/api/notifications")
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationRepository notificationRepository;

    @GetMapping("/my")
    @Transactional(readOnly = true)
    public ResponseEntity<ApiResponse<List<NotificationResponse>>> getMyNotifications(Authentication authentication) {
        UUID userId = extractUserId(authentication);
        if (userId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(ApiResponse.error("Unauthorized"));
        }

        List<Notification> rows = notificationRepository.findRecentWithEventByRecipientId(
                userId, PageRequest.of(0, 50));

        // Deduplicate per-event channel deliveries so the UI shows one notification per domain event
        Map<String, NotificationResponse> deduplicated = new LinkedHashMap<>();
        for (Notification n : rows) {
            String key = n.getEvent() != null
                    ? "ev:" + n.getEvent().getId()
                    : "msg:" + Objects.toString(n.getMessage(), n.getId().toString());
            NotificationResponse existing = deduplicated.get(key);
            if (existing == null) {
                deduplicated.put(key, mapNotification(n));
            } else if (!existing.isRead() && n.getReadAt() != null) {
                existing.setRead(true);
                existing.setReadAt(n.getReadAt());
            }
            if (deduplicated.size() >= 25) {
                break;
            }
        }

        return ResponseEntity.ok(ApiResponse.success(new ArrayList<>(deduplicated.values())));
    }

    @PostMapping("/{id}/read")
    @Transactional
    public ResponseEntity<ApiResponse<Void>> markAsRead(
            @PathVariable("id") UUID id,
            Authentication authentication) {
        UUID userId = extractUserId(authentication);
        if (userId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(ApiResponse.error("Unauthorized"));
        }

        Notification notification = notificationRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Notification not found: " + id));
        if (notification.getRecipient() == null || !notification.getRecipient().getId().equals(userId)) {
            throw new AccessDeniedException("You are not authorized to modify this notification");
        }

        OffsetDateTime now = OffsetDateTime.now();
        if (notification.getEvent() != null) {
            List<Notification> siblings = notificationRepository.findByEventId(notification.getEvent().getId());
            for (Notification s : siblings) {
                if (s.getRecipient() != null && s.getRecipient().getId().equals(userId) && s.getReadAt() == null) {
                    s.setReadAt(now);
                    notificationRepository.save(s);
                }
            }
        } else if (notification.getReadAt() == null) {
            notification.setReadAt(now);
            notificationRepository.save(notification);
        }

        return ResponseEntity.ok(ApiResponse.success(null, "Notification marked as read"));
    }

    @PostMapping("/read-all")
    @Transactional
    public ResponseEntity<ApiResponse<Integer>> markAllAsRead(Authentication authentication) {
        UUID userId = extractUserId(authentication);
        if (userId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(ApiResponse.error("Unauthorized"));
        }

        int updated = notificationRepository.markAllReadByRecipientId(userId, OffsetDateTime.now());
        return ResponseEntity.ok(ApiResponse.success(updated, "All notifications marked as read"));
    }

    private NotificationResponse mapNotification(Notification n) {
        String eventType = n.getEvent() != null ? n.getEvent().getEventType() : "SYSTEM";
        String title = switch (eventType) {
            case "LeaveRequested" -> "Leave Request Submitted";
            case "LeaveApproved" -> "Leave Request Approved";
            case "LeaveRejected" -> "Leave Request Rejected";
            case "SLABreached" -> "SLA Breach Alert";
            case "TicketCreated" -> "New Support Ticket";
            case "TicketAssigned" -> "Ticket Assigned";
            case "TicketCommented" -> "New Ticket Reply";
            case "TicketResolved" -> "Ticket Resolved";
            case "TicketUnassigned" -> "Ticket Returned to Queue";
            default -> "Activity Update";
        };
        String link = switch (eventType) {
            case "LeaveRequested" -> "/approvals";
            case "LeaveApproved", "LeaveRejected" -> "/leave";
            case "SLABreached", "TicketCreated", "TicketAssigned", "TicketUnassigned" -> "/agent-queue";
            default -> "/helpdesk";
        };
        return NotificationResponse.builder()
                .id(n.getId())
                .title(title)
                .message(n.getMessage())
                .eventType(eventType)
                .status(n.getStatus() != null ? n.getStatus().name() : null)
                .link(link)
                .read(n.getReadAt() != null)
                .createdAt(n.getCreatedAt())
                .readAt(n.getReadAt())
                .build();
    }

    private UUID extractUserId(Authentication authentication) {
        if (authentication != null && authentication.getPrincipal() instanceof UUID id) {
            return id;
        }
        return null;
    }
}
