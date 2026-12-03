package com.leavemgt.helpdesk.service;

import com.leavemgt.helpdesk.dto.*;
import com.leavemgt.helpdesk.entity.*;
import com.leavemgt.helpdesk.repository.*;
import com.leavemgt.identity.entity.Role;
import com.leavemgt.identity.entity.User;
import com.leavemgt.identity.repository.UserRepository;
import com.leavemgt.leave.service.HolidayService;
import jakarta.persistence.EntityNotFoundException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@Slf4j
public class TicketService {

    private static final Map<TicketStatus, Set<TicketStatus>> ALLOWED_STATUS_TRANSITIONS = Map.of(
            TicketStatus.NEW, EnumSet.of(TicketStatus.TRIAGED, TicketStatus.ASSIGNED, TicketStatus.IN_PROGRESS),
            TicketStatus.TRIAGED, EnumSet.of(TicketStatus.ASSIGNED, TicketStatus.IN_PROGRESS, TicketStatus.PENDING_USER),
            TicketStatus.ASSIGNED, EnumSet.of(TicketStatus.IN_PROGRESS, TicketStatus.PENDING_USER, TicketStatus.RESOLVED),
            TicketStatus.IN_PROGRESS, EnumSet.of(TicketStatus.ASSIGNED, TicketStatus.PENDING_USER, TicketStatus.RESOLVED),
            TicketStatus.PENDING_USER, EnumSet.of(TicketStatus.IN_PROGRESS, TicketStatus.RESOLVED),
            TicketStatus.RESOLVED, EnumSet.of(TicketStatus.IN_PROGRESS, TicketStatus.CLOSED),
            TicketStatus.CLOSED, EnumSet.noneOf(TicketStatus.class)
    );

    private final TicketRepository ticketRepository;
    private final TicketCommentRepository ticketCommentRepository;
    private final TicketAttachmentRepository ticketAttachmentRepository;
    private final TicketRoutingHistoryRepository ticketRoutingHistoryRepository;
    private final TicketCategoryRepository categoryRepository;
    private final SupportQueueRepository queueRepository;
    private final QueueMemberRepository queueMemberRepository;
    private final SlaPolicyRepository slaPolicyRepository;
    private final UserRepository userRepository;
    private final com.leavemgt.leave.repository.LeaveRequestRepository leaveRequestRepository;

    @org.springframework.beans.factory.annotation.Value("${app.helpdesk.max-attachment-size-bytes:10485760}")
    private long maxAttachmentSizeBytes;

    @org.springframework.beans.factory.annotation.Value("${app.helpdesk.allowed-attachment-extensions:pdf,png,jpg,jpeg,gif,webp,txt,csv,doc,docx,xls,xlsx,zip}")
    private String allowedAttachmentExtensions;

    @org.springframework.beans.factory.annotation.Value("${app.helpdesk.attachment-storage-dir:uploads/tickets}")
    private String attachmentStorageDir;

    @Autowired(required = false)
    private com.leavemgt.platform.service.AuditLogService auditLogService;

    @Autowired(required = false)
    private com.leavemgt.platform.service.EventPublisherService eventPublisherService;

    @Autowired(required = false)
    private HolidayService holidayService;

    @Value("${app.timezone:Africa/Nairobi}")
    private String appTimezone = "Africa/Nairobi";

    public TicketService(TicketRepository ticketRepository,
                         TicketCommentRepository ticketCommentRepository,
                         TicketAttachmentRepository ticketAttachmentRepository,
                         TicketRoutingHistoryRepository ticketRoutingHistoryRepository,
                         TicketCategoryRepository categoryRepository,
                         SupportQueueRepository queueRepository,
                         QueueMemberRepository queueMemberRepository,
                         SlaPolicyRepository slaPolicyRepository,
                         UserRepository userRepository,
                         com.leavemgt.leave.repository.LeaveRequestRepository leaveRequestRepository) {
        this.ticketRepository = ticketRepository;
        this.ticketCommentRepository = ticketCommentRepository;
        this.ticketAttachmentRepository = ticketAttachmentRepository;
        this.ticketRoutingHistoryRepository = ticketRoutingHistoryRepository;
        this.categoryRepository = categoryRepository;
        this.queueRepository = queueRepository;
        this.queueMemberRepository = queueMemberRepository;
        this.slaPolicyRepository = slaPolicyRepository;
        this.userRepository = userRepository;
        this.leaveRequestRepository = leaveRequestRepository;
    }

    /**
     * Calculates the SLA target timestamp according to official business working hours:
     * Monday - Friday (excluding public holidays), 08:00 to 17:00 in the configured timezone.
     * Skips weekends, holidays, and outside-business-hours periods so tickets do not falsely breach off-shift.
     */
    public OffsetDateTime calculateBusinessHoursSlaDue(OffsetDateTime fromTime, int targetMinutes) {
        if (targetMinutes <= 0) return fromTime;
        ZoneId zoneId;
        try {
            zoneId = ZoneId.of(appTimezone != null && !appTimezone.isBlank() ? appTimezone : "Africa/Nairobi");
        } catch (Exception ex) {
            zoneId = ZoneId.of("Africa/Nairobi");
        }

        ZonedDateTime curr = fromTime.atZoneSameInstant(zoneId);
        int remainingMinutes = targetMinutes;

        while (remainingMinutes > 0) {
            LocalDate currentDate = curr.toLocalDate();
            DayOfWeek dow = curr.getDayOfWeek();
            boolean isWeekend = (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY);
            boolean isHoliday = holidayService != null && !holidayService.isWorkingDay(currentDate);
            if (isWeekend || isHoliday) {
                curr = curr.plusDays(1).withHour(8).withMinute(0).withSecond(0).withNano(0);
                continue;
            }

            int hour = curr.getHour();
            if (hour < 8) {
                curr = curr.withHour(8).withMinute(0).withSecond(0).withNano(0);
                continue;
            } else if (hour >= 17) {
                curr = curr.plusDays(1).withHour(8).withMinute(0).withSecond(0).withNano(0);
                continue;
            }

            int minutesLeftToday = (17 - curr.getHour()) * 60 - curr.getMinute();
            if (remainingMinutes <= minutesLeftToday) {
                curr = curr.plusMinutes(remainingMinutes);
                remainingMinutes = 0;
            } else {
                remainingMinutes -= minutesLeftToday;
                curr = curr.plusDays(1).withHour(8).withMinute(0).withSecond(0).withNano(0);
            }
        }
        return curr.toOffsetDateTime();
    }

    // =========================================================================
    // 1. TICKET CREATION
    // =========================================================================

    @Transactional
    public TicketResponse createTicket(CreateTicketRequest request, UUID requesterId) {
        User requester = userRepository.findById(requesterId)
                .orElseThrow(() -> new IllegalArgumentException("Requester user not found: " + requesterId));

        if (!"ACTIVE".equalsIgnoreCase(requester.getStatus())) {
            throw new IllegalArgumentException("Cannot create tickets for inactive requester");
        }

        TicketCategory category = categoryRepository.findById(request.getCategoryId())
                .orElseThrow(() -> new IllegalArgumentException("Ticket category not found: " + request.getCategoryId()));

        if (!Boolean.TRUE.equals(category.getIsActive())) {
            throw new IllegalArgumentException("Ticket category '" + category.getName() + "' is inactive");
        }

        // Resolve priority
        TicketPriority priority = request.getPriority();
        if (priority == null) {
            priority = category.getDefaultPriority() != null ? category.getDefaultPriority() : TicketPriority.MEDIUM;
        }

        // Resolve support queue: explicit queue -> category's defaultQueue -> Tier 1 Support -> first active queue
        SupportQueue queue;
        if (request.getQueueId() != null) {
            queue = queueRepository.findById(request.getQueueId())
                    .orElseThrow(() -> new EntityNotFoundException("Support queue not found: " + request.getQueueId()));
            if (!Boolean.TRUE.equals(queue.getIsActive())) {
                throw new IllegalArgumentException("Support queue '" + queue.getName() + "' is inactive");
            }
        } else if (category.getDefaultQueue() != null && Boolean.TRUE.equals(category.getDefaultQueue().getIsActive())) {
            queue = category.getDefaultQueue();
        } else {
            // Find default queue (e.g. Tier 1 Support or first active queue)
            queue = queueRepository.findByName("Tier 1 Support")
                    .filter(SupportQueue::getIsActive)
                    .orElseGet(() -> queueRepository.findAllByIsActiveTrueOrderByNameAsc().stream()
                            .findFirst()
                            .orElseThrow(() -> new IllegalStateException("No active support queue available for ticket assignment")));
        }

        // Resolve SLA policy matching priority
        SlaPolicy slaPolicy = slaPolicyRepository.findByPriorityAndIsActiveTrue(priority)
                .orElse(null);

        OffsetDateTime slaDueAt = null;
        if (slaPolicy != null) {
            slaDueAt = calculateBusinessHoursSlaDue(OffsetDateTime.now(), slaPolicy.getResolutionTargetMinutes());
        }

        // Optional link to Leave Request (caller may only link their own leave requests)
        com.leavemgt.leave.entity.LeaveRequest linkedLeaveRequest = null;
        if (request.getLeaveRequestId() != null) {
            linkedLeaveRequest = leaveRequestRepository.findById(request.getLeaveRequestId())
                    .orElseThrow(() -> new IllegalArgumentException("Leave request not found: " + request.getLeaveRequestId()));
            if (linkedLeaveRequest.getUser() == null || !linkedLeaveRequest.getUser().getId().equals(requesterId)) {
                throw new AccessDeniedException("You can only link your own leave requests to a support ticket");
            }
        }

        // Atomic ticket number generation via PostgreSQL sequence
        String ticketNumber = ticketRepository.generateNextTicketNumber();

        Ticket ticket = Ticket.builder()
                .ticketNumber(ticketNumber)
                .requester(requester)
                .category(category)
                .queue(queue)
                .slaPolicy(slaPolicy)
                .leaveRequest(linkedLeaveRequest)
                .title(request.getTitle().trim())
                .description(request.getDescription().trim())
                .status(TicketStatus.NEW)
                .priority(priority)
                .slaDueAt(slaDueAt)
                .build();

        Ticket saved = ticketRepository.save(ticket);
        log.info("Created ticket: number={}, id={}, requester={}, priority={}, slaDueAt={}, linkedLeaveRequest={}",
                saved.getTicketNumber(), saved.getId(), requester.getEmail(), saved.getPriority(), saved.getSlaDueAt(),
                linkedLeaveRequest != null ? linkedLeaveRequest.getId() : "NONE");

        if (auditLogService != null) {
            auditLogService.log(requester.getId(), requester.getEmail(), "TICKET_CREATED", "TICKET",
                    saved.getId().toString(),
                    String.format("Created ticket %s (%s): %s", saved.getTicketNumber(), saved.getPriority(), saved.getTitle()), null);
        }

        if (eventPublisherService != null) {
            Map<String, Object> payload = new HashMap<>();
            payload.put("ticketId", saved.getId().toString());
            payload.put("ticketNumber", saved.getTicketNumber());
            payload.put("title", saved.getTitle());
            payload.put("priority", saved.getPriority().name());
            payload.put("requesterId", requester.getId().toString());
            payload.put("queueId", queue.getId().toString());
            eventPublisherService.publishEvent("TicketCreated", "HELPDESK", payload);
        }

        return mapTicket(saved, Collections.emptyList());
    }

    // =========================================================================
    // 2. TICKET RETRIEVAL & QUEUE VIEW
    // =========================================================================

    @Transactional(readOnly = true)
    public List<TicketResponse> getMyTickets(UUID requesterId) {
        List<Ticket> myTickets = ticketRepository.findByRequesterIdOrderByCreatedAtDesc(requesterId);
        if (myTickets.isEmpty()) {
            return Collections.emptyList();
        }
        List<UUID> ticketIds = myTickets.stream().map(Ticket::getId).collect(Collectors.toList());
        Map<UUID, List<TicketCommentResponse>> commentsByTicket = ticketCommentRepository
                .findByTicketIdInAndIsInternalNoteFalseOrderByCreatedAtAsc(ticketIds).stream()
                .collect(Collectors.groupingBy(
                        c -> c.getTicket().getId(),
                        Collectors.mapping(this::mapComment, Collectors.toList())
                ));

        return myTickets.stream()
                .map(ticket -> mapTicket(ticket, commentsByTicket.getOrDefault(ticket.getId(), Collections.emptyList())))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<TicketResponse> getQueueTickets(UUID callerId, UUID optionalQueueId, boolean isHrAdmin) {
        if (isHrAdmin) {
            if (optionalQueueId != null) {
                return ticketRepository.findByQueueIdOrderByCreatedAtDesc(optionalQueueId).stream()
                        .map(t -> mapTicket(t, Collections.emptyList()))
                        .collect(Collectors.toList());
            }
            return ticketRepository.findAll(Sort.by(Sort.Direction.DESC, "createdAt")).stream()
                    .map(t -> mapTicket(t, Collections.emptyList()))
                    .collect(Collectors.toList());
        }

        // For Support Agents: find queues caller is an active member of
        List<QueueMember> memberships = queueMemberRepository.findByAgentUserIdAndIsActiveTrue(callerId);
        List<UUID> allowedQueueIds = memberships.stream()
                .map(m -> m.getQueue().getId())
                .collect(Collectors.toList());

        if (allowedQueueIds.isEmpty()) {
            return Collections.emptyList();
        }

        if (optionalQueueId != null) {
            if (!allowedQueueIds.contains(optionalQueueId)) {
                throw new AccessDeniedException("You are not an active member of the requested support queue");
            }
            return ticketRepository.findByQueueIdOrderByCreatedAtDesc(optionalQueueId).stream()
                    .map(t -> mapTicket(t, Collections.emptyList()))
                    .collect(Collectors.toList());
        }

        return ticketRepository.findByQueueIdInOrderByCreatedAtDesc(allowedQueueIds).stream()
                .map(t -> mapTicket(t, Collections.emptyList()))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public TicketResponse getTicketById(UUID ticketId, UUID callerId, boolean isHrAdmin, boolean isSupportAgent) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new EntityNotFoundException("Ticket not found with ID: " + ticketId));

        boolean isRequester = ticket.getRequester().getId().equals(callerId);
        boolean isAssigned = ticket.getAssignedAgent() != null && ticket.getAssignedAgent().getId().equals(callerId);
        boolean isQueueMember = ticket.getQueue() != null && queueMemberRepository.isAgentActiveInQueue(ticket.getQueue().getId(), callerId);

        if (!isRequester && !isAssigned && !isQueueMember && !isHrAdmin) {
            throw new AccessDeniedException("You do not have access to view ticket " + ticket.getTicketNumber());
        }

        List<TicketCommentResponse> comments;
        if (isRequester && !isSupportAgent && !isHrAdmin) {
            // Requester only sees public comments (internal notes filtered at query level)
            comments = ticketCommentRepository.findByTicketIdAndIsInternalNoteFalseOrderByCreatedAtAsc(ticketId).stream()
                    .map(this::mapComment)
                    .collect(Collectors.toList());
        } else {
            // Agents and HR admins see all comments including internal notes
            comments = ticketCommentRepository.findByTicketIdOrderByCreatedAtAsc(ticketId).stream()
                    .map(this::mapComment)
                    .collect(Collectors.toList());
        }

        return mapTicket(ticket, comments);
    }

    // =========================================================================
    // 3. TICKET ASSIGNMENT & ROUTING
    // =========================================================================

    @Transactional
    public TicketResponse assignTicket(UUID ticketId, AssignTicketRequest request, UUID callerId, boolean isHrAdmin) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new EntityNotFoundException("Ticket not found with ID: " + ticketId));

        if (ticket.getStatus() == TicketStatus.CLOSED) {
            throw new IllegalStateException("Cannot reassign a CLOSED ticket (" + ticket.getTicketNumber() + ")");
        }

        // Authorize caller: must be HR Admin or active member of ticket's queue
        if (!isHrAdmin) {
            if (ticket.getQueue() == null || !queueMemberRepository.isAgentActiveInQueue(ticket.getQueue().getId(), callerId)) {
                throw new AccessDeniedException("Only HR Admin or active members of queue '"
                        + (ticket.getQueue() != null ? ticket.getQueue().getName() : "Unassigned")
                        + "' can assign this ticket");
            }
        }

        // Validate target agent
        User targetAgent = userRepository.findById(request.getAgentUserId())
                .orElseThrow(() -> new IllegalArgumentException("Agent user not found: " + request.getAgentUserId()));

        if (!"ACTIVE".equalsIgnoreCase(targetAgent.getStatus())) {
            throw new IllegalArgumentException("Cannot assign ticket to an inactive user");
        }

        // Validate target agent is active member of ticket's queue (or HR Admin with global queue authority)
        boolean isTargetHrAdmin = targetAgent.getRoles().stream()
                .anyMatch(r -> "HR_ADMIN".equalsIgnoreCase(r.getName()) || "ROLE_HR_ADMIN".equalsIgnoreCase(r.getName()));

        if (ticket.getQueue() != null && !isTargetHrAdmin && !queueMemberRepository.isAgentActiveInQueue(ticket.getQueue().getId(), targetAgent.getId())) {
            throw new IllegalArgumentException("Target user " + targetAgent.getEmail()
                    + " is not an active member of queue '" + ticket.getQueue().getName() + "'");
        }

        // Idempotency check: attempt to double-assign to the same agent without change
        if (ticket.getAssignedAgent() != null && ticket.getAssignedAgent().getId().equals(targetAgent.getId())) {
            throw new IllegalStateException("Ticket " + ticket.getTicketNumber() + " is already assigned to " + targetAgent.getEmail());
        }

        User caller = userRepository.findById(callerId).orElse(null);
        User previousAgent = ticket.getAssignedAgent();

        ticket.setAssignedAgent(targetAgent);
        if (ticket.getStatus() == TicketStatus.NEW) {
            ticket.setStatus(TicketStatus.ASSIGNED);
        }

        String rawReason = request.getReason();
        RoutingReason routingReason = null;
        if (rawReason != null && !rawReason.isBlank()) {
            try {
                routingReason = RoutingReason.valueOf(rawReason.trim().toUpperCase());
            } catch (IllegalArgumentException ignored) {
                // Free-text reason from client (e.g., 'Self-assigned from queue') safely mapped to canonical enum
            }
        }

        if (routingReason == null) {
            routingReason = (previousAgent == null) ? RoutingReason.INITIAL_TRIAGE : RoutingReason.MANUAL_REASSIGN;
        }

        TicketRoutingHistory history = TicketRoutingHistory.builder()
                .ticket(ticket)
                .previousAgent(previousAgent)
                .newAgent(targetAgent)
                .reason(routingReason.name())
                .changedBy(caller)
                .build();

        ticketRoutingHistoryRepository.save(history);
        Ticket saved = ticketRepository.save(ticket);

        log.info("Assigned ticket {}: previous={}, new={}, reason={}, rawNote={}, by={}",
                saved.getTicketNumber(),
                previousAgent != null ? previousAgent.getEmail() : "NONE",
                targetAgent.getEmail(),
                routingReason.name(),
                rawReason,
                caller != null ? caller.getEmail() : "SYSTEM");

        if (auditLogService != null) {
            auditLogService.log(callerId, caller != null ? caller.getEmail() : "SYSTEM", "TICKET_ASSIGNED", "TICKET",
                    saved.getId().toString(),
                    String.format("Assigned ticket %s to %s (%s)", saved.getTicketNumber(), targetAgent.getEmail(), routingReason.name()), null);
        }

        if (eventPublisherService != null) {
            Map<String, Object> payload = new HashMap<>();
            payload.put("ticketId", saved.getId().toString());
            payload.put("ticketNumber", saved.getTicketNumber());
            payload.put("agentId", targetAgent.getId().toString());
            payload.put("assignedAgentId", targetAgent.getId().toString());
            if (saved.getQueue() != null) {
                payload.put("queueId", saved.getQueue().getId().toString());
            }
            eventPublisherService.publishEvent("TicketAssigned", "HELPDESK", payload);
        }

        return mapTicket(saved, Collections.emptyList());
    }

    // =========================================================================
    // 4. COMMENTS & COLLABORATION
    // =========================================================================

    @Transactional
    public TicketCommentResponse addComment(UUID ticketId, AddCommentRequest request, UUID callerId, boolean isHrAdmin, boolean isSupportAgent) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new EntityNotFoundException("Ticket not found with ID: " + ticketId));

        if (ticket.getStatus() == TicketStatus.CLOSED) {
            throw new IllegalStateException("Cannot add comments to a CLOSED ticket (" + ticket.getTicketNumber() + ")");
        }

        User caller = userRepository.findById(callerId)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + callerId));

        boolean isRequester = ticket.getRequester().getId().equals(callerId);
        boolean isAssigned = ticket.getAssignedAgent() != null && ticket.getAssignedAgent().getId().equals(callerId);
        boolean isQueueMember = ticket.getQueue() != null && queueMemberRepository.isAgentActiveInQueue(ticket.getQueue().getId(), callerId);

        if (!isRequester && !isAssigned && !isQueueMember && !isHrAdmin) {
            throw new AccessDeniedException("You are not authorized to comment on ticket " + ticket.getTicketNumber());
        }

        // Determine internal note privilege:
        // Plain requesters CANNOT make internal notes — force false!
        boolean isInternal = false;
        if (isSupportAgent || isHrAdmin) {
            isInternal = Boolean.TRUE.equals(request.getIsInternal());
        }

        TicketComment comment = TicketComment.builder()
                .ticket(ticket)
                .author(caller)
                .content(request.getContent().trim())
                .isInternalNote(isInternal)
                .build();

        TicketComment saved = ticketCommentRepository.save(comment);

        // State machine side effects:
        // 1. If ticket was PENDING_USER and requester commented, advance to IN_PROGRESS & resume SLA timer
        if (ticket.getStatus() == TicketStatus.PENDING_USER && isRequester) {
            ticket.setStatus(TicketStatus.IN_PROGRESS);
            if (ticket.getPausedAt() != null) {
                long pausedMinutes = java.time.Duration.between(ticket.getPausedAt(), OffsetDateTime.now()).toMinutes();
                long total = (ticket.getTotalPausedMinutes() != null ? ticket.getTotalPausedMinutes() : 0L) + pausedMinutes;
                ticket.setTotalPausedMinutes(total);
                if (ticket.getSlaDueAt() != null) {
                    ticket.setSlaDueAt(ticket.getSlaDueAt().plusMinutes(pausedMinutes));
                }
                ticket.setPausedAt(null);
            }
            ticketRepository.save(ticket);
        }
        // 2. If ticket was ASSIGNED and assigned agent commented publicly or started work, advance to IN_PROGRESS
        else if (ticket.getStatus() == TicketStatus.ASSIGNED && (isAssigned || isQueueMember) && !isInternal) {
            ticket.setStatus(TicketStatus.IN_PROGRESS);
            ticketRepository.save(ticket);
        }

        log.info("Added comment on ticket {}: author={}, isInternal={}",
                ticket.getTicketNumber(), caller.getEmail(), isInternal);

        if (auditLogService != null) {
            auditLogService.log(caller.getId(), caller.getEmail(), isInternal ? "TICKET_INTERNAL_NOTE" : "TICKET_COMMENTED",
                    "TICKET", ticket.getId().toString(),
                    String.format("%s added on %s", isInternal ? "Internal note" : "Comment", ticket.getTicketNumber()), null);
        }

        if (!isInternal && eventPublisherService != null) {
            Map<String, Object> payload = new HashMap<>();
            payload.put("ticketId", ticket.getId().toString());
            payload.put("ticketNumber", ticket.getTicketNumber());
            payload.put("title", ticket.getTitle());
            payload.put("authorId", caller.getId().toString());
            payload.put("authorName", caller.getFullName());
            payload.put("requesterId", ticket.getRequester().getId().toString());
            if (ticket.getAssignedAgent() != null) {
                payload.put("assignedAgentId", ticket.getAssignedAgent().getId().toString());
            }
            if (ticket.getQueue() != null) {
                payload.put("queueId", ticket.getQueue().getId().toString());
            }
            eventPublisherService.publishEvent("TicketCommented", "HELPDESK", payload);
        }

        return mapComment(saved);
    }

    // =========================================================================
    // 5. STATUS TRANSITIONS (RESOLVE, CLOSE, REOPEN)
    // =========================================================================

    @Transactional
    public TicketResponse resolveTicket(UUID ticketId, ResolveTicketRequest request, UUID callerId, boolean isHrAdmin) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new EntityNotFoundException("Ticket not found with ID: " + ticketId));

        // Skip state guard: NEW tickets cannot jump directly to RESOLVED without triage/assignment
        if (ticket.getStatus() == TicketStatus.NEW) {
            throw new IllegalArgumentException("Ticket " + ticket.getTicketNumber() + " is in NEW status. Must be assigned/in-progress before resolution");
        }

        if (ticket.getStatus() == TicketStatus.RESOLVED) {
            throw new IllegalStateException("Ticket " + ticket.getTicketNumber() + " is already RESOLVED");
        }

        if (ticket.getStatus() == TicketStatus.CLOSED) {
            throw new IllegalStateException("Ticket " + ticket.getTicketNumber() + " is CLOSED and cannot be modified");
        }

        // Authorization: Assigned agent, queue member, or HR Admin
        boolean isAssigned = ticket.getAssignedAgent() != null && ticket.getAssignedAgent().getId().equals(callerId);
        boolean isQueueMember = ticket.getQueue() != null && queueMemberRepository.isAgentActiveInQueue(ticket.getQueue().getId(), callerId);

        if (!isAssigned && !isQueueMember && !isHrAdmin) {
            throw new AccessDeniedException("Only the assigned agent or HR Admin can resolve ticket " + ticket.getTicketNumber());
        }

        ticket.setStatus(TicketStatus.RESOLVED);
        ticket.setResolvedAt(OffsetDateTime.now());

        if (request != null && request.getResolutionNotes() != null && !request.getResolutionNotes().isBlank()) {
            User caller = userRepository.findById(callerId).orElse(null);
            TicketComment resolutionComment = TicketComment.builder()
                    .ticket(ticket)
                    .author(caller)
                    .content("Resolution note: " + request.getResolutionNotes().trim())
                    .isInternalNote(false)
                    .build();
            ticketCommentRepository.save(resolutionComment);
        }

        Ticket saved = ticketRepository.save(ticket);
        log.info("Ticket {} marked RESOLVED by user {}", saved.getTicketNumber(), callerId);
        if (auditLogService != null) {
            User actor = userRepository.findById(callerId).orElse(null);
            auditLogService.log(callerId, actor != null ? actor.getEmail() : "SUPPORT", "TICKET_RESOLVED", "TICKET",
                    saved.getId().toString(), "Resolved ticket " + saved.getTicketNumber(), null);
        }
        if (eventPublisherService != null) {
            Map<String, Object> payload = new HashMap<>();
            payload.put("ticketId", saved.getId().toString());
            payload.put("ticketNumber", saved.getTicketNumber());
            payload.put("title", saved.getTitle());
            payload.put("requesterId", saved.getRequester().getId().toString());
            eventPublisherService.publishEvent("TicketResolved", "HELPDESK", payload);
        }
        return mapTicket(saved, Collections.emptyList());
    }

    @Transactional
    public TicketResponse closeTicket(UUID ticketId, CloseTicketRequest request, UUID callerId, boolean isHrAdmin) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new EntityNotFoundException("Ticket not found with ID: " + ticketId));

        if (ticket.getStatus() == TicketStatus.CLOSED) {
            throw new IllegalStateException("Ticket " + ticket.getTicketNumber() + " is already CLOSED");
        }

        // Must be in RESOLVED state before closing
        if (ticket.getStatus() != TicketStatus.RESOLVED) {
            throw new IllegalArgumentException("Ticket " + ticket.getTicketNumber() + " must be RESOLVED before it can be CLOSED. Current status: " + ticket.getStatus());
        }

        boolean isRequester = ticket.getRequester().getId().equals(callerId);
        if (!isRequester && !isHrAdmin) {
            throw new AccessDeniedException("Only the ticket requester or HR Admin can close a resolved ticket");
        }

        ticket.setStatus(TicketStatus.CLOSED);
        ticket.setClosedAt(OffsetDateTime.now());

        if (request != null && request.getFeedback() != null && !request.getFeedback().isBlank()) {
            User caller = userRepository.findById(callerId).orElse(null);
            TicketComment feedbackComment = TicketComment.builder()
                    .ticket(ticket)
                    .author(caller)
                    .content("Requester closure feedback: " + request.getFeedback().trim())
                    .isInternalNote(false)
                    .build();
            ticketCommentRepository.save(feedbackComment);
        }

        Ticket saved = ticketRepository.save(ticket);
        log.info("Ticket {} CLOSED by user {}", saved.getTicketNumber(), callerId);
        if (auditLogService != null) {
            User actor = userRepository.findById(callerId).orElse(null);
            auditLogService.log(callerId, actor != null ? actor.getEmail() : "USER", "TICKET_CLOSED", "TICKET",
                    saved.getId().toString(), "Closed ticket " + saved.getTicketNumber(), null);
        }
        return mapTicket(saved, Collections.emptyList());
    }

    @Transactional
    public TicketResponse submitCsat(UUID ticketId, SubmitCsatRequest request, UUID callerId, boolean isHrAdmin) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new EntityNotFoundException("Ticket not found with ID: " + ticketId));

        if (ticket.getStatus() != TicketStatus.RESOLVED && ticket.getStatus() != TicketStatus.CLOSED) {
            throw new IllegalStateException("CSAT ratings can only be submitted for RESOLVED or CLOSED tickets");
        }

        boolean isRequester = ticket.getRequester().getId().equals(callerId);
        if (!isRequester) {
            throw new AccessDeniedException("Only the ticket requester can submit CSAT feedback");
        }

        if (ticket.getCsatSubmittedAt() != null || ticket.getCsatRating() != null) {
            throw new IllegalStateException("CSAT rating has already been submitted for ticket " + ticket.getTicketNumber());
        }

        ticket.setCsatRating(request.getRating());
        ticket.setCsatFeedback(request.getFeedback());
        ticket.setCsatSubmittedAt(OffsetDateTime.now());

        Ticket saved = ticketRepository.save(ticket);
        if (auditLogService != null) {
            auditLogService.log(callerId, null, "TICKET_CSAT_RATED", "TICKET", saved.getId().toString(), "Submitted " + request.getRating() + "-star CSAT rating", null);
        }
        log.info("CSAT rating {} submitted for ticket {} by user {}", request.getRating(), saved.getTicketNumber(), callerId);
        return mapTicket(saved, Collections.emptyList());
    }

    @Transactional
    public TicketResponse reopenTicket(UUID ticketId, String reason, UUID callerId, boolean isHrAdmin) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new EntityNotFoundException("Ticket not found with ID: " + ticketId));

        if (ticket.getStatus() != TicketStatus.RESOLVED) {
            throw new IllegalStateException("Only RESOLVED tickets can be reopened. Current status: " + ticket.getStatus());
        }

        boolean isRequester = ticket.getRequester().getId().equals(callerId);
        if (!isRequester && !isHrAdmin) {
            throw new AccessDeniedException("Only the ticket requester or HR Admin can reopen a resolved ticket");
        }

        ticket.setStatus(TicketStatus.IN_PROGRESS);
        ticket.setResolvedAt(null);

        User caller = userRepository.findById(callerId).orElse(null);
        TicketComment reopenComment = TicketComment.builder()
                .ticket(ticket)
                .author(caller)
                .content("Ticket reopened: " + (reason != null && !reason.isBlank() ? reason.trim() : "Issue persists"))
                .isInternalNote(false)
                .build();
        ticketCommentRepository.save(reopenComment);

        Ticket saved = ticketRepository.save(ticket);
        log.info("Ticket {} REOPENED by user {}", saved.getTicketNumber(), callerId);
        if (auditLogService != null) {
            auditLogService.log(callerId, caller != null ? caller.getEmail() : "USER", "TICKET_REOPENED", "TICKET",
                    saved.getId().toString(), "Reopened ticket " + saved.getTicketNumber(), null);
        }
        return mapTicket(saved, Collections.emptyList());
    }

    @Transactional
    public TicketResponse updateTicketStatus(UUID ticketId, TicketStatus newStatus, UUID callerId, boolean isHrAdmin) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new EntityNotFoundException("Ticket not found with ID: " + ticketId));

        if (ticket.getStatus() == TicketStatus.CLOSED) {
            throw new IllegalStateException("Ticket " + ticket.getTicketNumber() + " is CLOSED and cannot be modified");
        }

        boolean isRequester = ticket.getRequester().getId().equals(callerId);
        boolean isAssigned = ticket.getAssignedAgent() != null && ticket.getAssignedAgent().getId().equals(callerId);
        boolean isQueueMember = ticket.getQueue() != null && queueMemberRepository.isAgentActiveInQueue(ticket.getQueue().getId(), callerId);

        if (!isAssigned && !isQueueMember && !isHrAdmin && !(newStatus == TicketStatus.CLOSED && isRequester)) {
            throw new AccessDeniedException("Not authorized to change status for ticket " + ticket.getTicketNumber());
        }

        TicketStatus oldStatus = ticket.getStatus();
        if (oldStatus == newStatus) {
            return mapTicket(ticket, Collections.emptyList());
        }

        Set<TicketStatus> allowedNext = ALLOWED_STATUS_TRANSITIONS.getOrDefault(oldStatus, Collections.emptySet());
        if (!allowedNext.contains(newStatus)) {
            throw new IllegalArgumentException(
                    "Invalid ticket status transition from " + oldStatus + " to " + newStatus
                            + " for ticket " + ticket.getTicketNumber());
        }

        if (newStatus == TicketStatus.CLOSED && !isRequester && !isHrAdmin) {
            throw new AccessDeniedException("Only the ticket requester or HR Admin can close ticket " + ticket.getTicketNumber());
        }

        if (newStatus == TicketStatus.PENDING_USER) {
            ticket.setStatus(TicketStatus.PENDING_USER);
            if (ticket.getPausedAt() == null) {
                ticket.setPausedAt(OffsetDateTime.now());
            }
        } else {
            if (oldStatus == TicketStatus.PENDING_USER && ticket.getPausedAt() != null) {
                long pausedMinutes = java.time.Duration.between(ticket.getPausedAt(), OffsetDateTime.now()).toMinutes();
                long total = (ticket.getTotalPausedMinutes() != null ? ticket.getTotalPausedMinutes() : 0L) + pausedMinutes;
                ticket.setTotalPausedMinutes(total);
                if (ticket.getSlaDueAt() != null) {
                    ticket.setSlaDueAt(ticket.getSlaDueAt().plusMinutes(pausedMinutes));
                }
                ticket.setPausedAt(null);
            }
            ticket.setStatus(newStatus);
            if (newStatus == TicketStatus.RESOLVED) {
                ticket.setResolvedAt(OffsetDateTime.now());
            } else if (newStatus == TicketStatus.CLOSED) {
                ticket.setClosedAt(OffsetDateTime.now());
            } else if (oldStatus == TicketStatus.RESOLVED && newStatus == TicketStatus.IN_PROGRESS) {
                ticket.setResolvedAt(null);
            }
        }

        Ticket saved = ticketRepository.save(ticket);
        log.info("Ticket {} status changed from {} to {} by caller {}", saved.getTicketNumber(), oldStatus, newStatus, callerId);
        if (auditLogService != null) {
            User actor = userRepository.findById(callerId).orElse(null);
            auditLogService.log(callerId, actor != null ? actor.getEmail() : "USER", "TICKET_STATUS_UPDATED", "TICKET",
                    saved.getId().toString(),
                    String.format("Changed status of %s from %s to %s", saved.getTicketNumber(), oldStatus, newStatus), null);
        }
        if (newStatus == TicketStatus.RESOLVED && eventPublisherService != null) {
            Map<String, Object> payload = new HashMap<>();
            payload.put("ticketId", saved.getId().toString());
            payload.put("ticketNumber", saved.getTicketNumber());
            payload.put("title", saved.getTitle());
            payload.put("requesterId", saved.getRequester().getId().toString());
            eventPublisherService.publishEvent("TicketResolved", "HELPDESK", payload);
        }
        return mapTicket(saved, Collections.emptyList());
    }

    // =========================================================================
    // 6. ATTACHMENTS
    // =========================================================================

    @Transactional
    public TicketAttachmentResponse addAttachment(UUID ticketId, AddAttachmentRequest request, UUID callerId) {
        return addAttachment(ticketId, request, callerId, false, false);
    }

    @Transactional
    public TicketAttachmentResponse addAttachment(UUID ticketId, AddAttachmentRequest request, UUID callerId, boolean isHrAdmin, boolean isSupportAgent) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new EntityNotFoundException("Ticket not found with ID: " + ticketId));

        // Authorization check: Requester, assigned agent, queue member, or HR Admin
        boolean isRequester = ticket.getRequester().getId().equals(callerId);
        boolean isAssigned = ticket.getAssignedAgent() != null && ticket.getAssignedAgent().getId().equals(callerId);
        boolean isQueueMember = ticket.getQueue() != null && queueMemberRepository.isAgentActiveInQueue(ticket.getQueue().getId(), callerId);

        if (!isRequester && !isAssigned && !isQueueMember && !isHrAdmin) {
            throw new AccessDeniedException("Not authorized to upload attachments to ticket " + ticket.getTicketNumber());
        }

        // Configurable file size limit
        if (request.getFileSizeBytes() > maxAttachmentSizeBytes) {
            long maxMb = maxAttachmentSizeBytes / (1024 * 1024);
            throw new IllegalArgumentException("Attachment file size exceeds maximum limit of " + maxMb + "MB");
        }

        // Validate and sanitize file name
        if (request.getFileName() == null || request.getFileName().isBlank()) {
            throw new IllegalArgumentException("Attachment file name cannot be blank");
        }

        // Sanitize against directory traversal (e.g., ../ or ..\)
        String rawFileName = request.getFileName().trim();
        String baseName = java.nio.file.Paths.get(rawFileName).getFileName().toString();
        String sanitizedFileName = baseName.replaceAll("[^a-zA-Z0-9._-]", "_");

        String lowerName = sanitizedFileName.toLowerCase();
        if (lowerName.endsWith(".exe") || lowerName.endsWith(".bat") || lowerName.endsWith(".sh") || lowerName.endsWith(".dll") || lowerName.endsWith(".cmd")) {
            throw new IllegalArgumentException("Executable file types are strictly prohibited");
        }

        int dotIndex = sanitizedFileName.lastIndexOf('.');
        if (dotIndex <= 0 || dotIndex == sanitizedFileName.length() - 1) {
            throw new IllegalArgumentException("File must have a valid extension");
        }

        Set<String> permittedExtensions = Arrays.stream(allowedAttachmentExtensions.split(","))
                .map(String::trim)
                .map(String::toLowerCase)
                .filter(s -> !s.isBlank())
                .collect(Collectors.toSet());

        String extension = sanitizedFileName.substring(dotIndex + 1).toLowerCase();
        if (!permittedExtensions.contains(extension)) {
            throw new IllegalArgumentException("File extension ." + extension + " is not permitted. Permitted types: " + String.join(", ", permittedExtensions));
        }

        User uploader = userRepository.findById(callerId)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + callerId));

        TicketComment comment = null;
        if (request.getCommentId() != null) {
            comment = ticketCommentRepository.findById(request.getCommentId()).orElse(null);
        }

        String securePath = "tickets/" + ticketId + "/" + UUID.randomUUID() + "_" + sanitizedFileName;

        TicketAttachment attachment = TicketAttachment.builder()
                .ticket(ticket)
                .comment(comment)
                .uploadedBy(uploader)
                .fileName(sanitizedFileName)
                .filePath(securePath)
                .fileSizeBytes(request.getFileSizeBytes())
                .mimeType(request.getMimeType())
                .build();

        TicketAttachment saved = ticketAttachmentRepository.save(attachment);
        log.info("Attachment uploaded for ticket {}: fileName={}, size={} bytes, uploadedBy={}",
                ticket.getTicketNumber(), sanitizedFileName, request.getFileSizeBytes(), uploader.getEmail());
        return mapAttachment(saved);
    }

    @Transactional
    public TicketAttachmentResponse uploadMultipartAttachment(UUID ticketId, MultipartFile file, UUID commentId, UUID callerId, boolean isHrAdmin, boolean isSupportAgent) throws IOException {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new EntityNotFoundException("Ticket not found with ID: " + ticketId));

        boolean isRequester = ticket.getRequester().getId().equals(callerId);
        boolean isAssigned = ticket.getAssignedAgent() != null && ticket.getAssignedAgent().getId().equals(callerId);
        boolean isQueueMember = ticket.getQueue() != null && queueMemberRepository.isAgentActiveInQueue(ticket.getQueue().getId(), callerId);

        if (!isRequester && !isAssigned && !isQueueMember && !isHrAdmin) {
            throw new AccessDeniedException("Not authorized to upload attachments to ticket " + ticket.getTicketNumber());
        }

        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Attachment file cannot be empty");
        }

        if (file.getSize() > maxAttachmentSizeBytes) {
            long maxMb = maxAttachmentSizeBytes / (1024 * 1024);
            throw new IllegalArgumentException("Attachment file size exceeds maximum limit of " + maxMb + "MB");
        }

        String rawFileName = file.getOriginalFilename() != null ? file.getOriginalFilename().trim() : "attachment";
        String baseName = Paths.get(rawFileName).getFileName().toString();
        String sanitizedFileName = baseName.replaceAll("[^a-zA-Z0-9._-]", "_");

        String lowerName = sanitizedFileName.toLowerCase();
        if (lowerName.endsWith(".exe") || lowerName.endsWith(".bat") || lowerName.endsWith(".sh") || lowerName.endsWith(".dll") || lowerName.endsWith(".cmd")) {
            throw new IllegalArgumentException("Executable file types are strictly prohibited");
        }

        int dotIndex = sanitizedFileName.lastIndexOf('.');
        if (dotIndex <= 0 || dotIndex == sanitizedFileName.length() - 1) {
            throw new IllegalArgumentException("File must have a valid extension");
        }

        Set<String> permittedExtensions = Arrays.stream(allowedAttachmentExtensions.split(","))
                .map(String::trim)
                .map(String::toLowerCase)
                .filter(s -> !s.isBlank())
                .collect(Collectors.toSet());

        String extension = sanitizedFileName.substring(dotIndex + 1).toLowerCase();
        if (!permittedExtensions.contains(extension)) {
            throw new IllegalArgumentException("File extension ." + extension + " is not permitted. Permitted types: " + String.join(", ", permittedExtensions));
        }

        com.leavemgt.common.security.FileUploadSecurityValidator.validateMagicBytes(file, extension);

        User uploader = userRepository.findById(callerId)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + callerId));

        TicketComment comment = null;
        if (commentId != null) {
            comment = ticketCommentRepository.findById(commentId).orElse(null);
        }

        Path targetDir = Paths.get(attachmentStorageDir, ticketId.toString());
        Files.createDirectories(targetDir);
        String uniqueFileName = UUID.randomUUID() + "_" + sanitizedFileName;
        Path targetPath = targetDir.resolve(uniqueFileName);
        Files.copy(file.getInputStream(), targetPath, StandardCopyOption.REPLACE_EXISTING);

        // Derive MIME type strictly server-side from the allowlisted extension (never trust client header)
        String mimeType = com.leavemgt.common.security.FileUploadSecurityValidator.resolveSafeMimeType(sanitizedFileName);

        TicketAttachment attachment = TicketAttachment.builder()
                .ticket(ticket)
                .comment(comment)
                .uploadedBy(uploader)
                .fileName(sanitizedFileName)
                .filePath(targetPath.toString())
                .fileSizeBytes(file.getSize())
                .mimeType(mimeType)
                .build();

        TicketAttachment saved = ticketAttachmentRepository.save(attachment);
        log.info("Binary attachment uploaded for ticket {}: fileName={}, size={} bytes, uploadedBy={}",
                ticket.getTicketNumber(), sanitizedFileName, file.getSize(), uploader.getEmail());
        return mapAttachment(saved);
    }

    @Transactional(readOnly = true)
    public Map.Entry<TicketAttachment, Resource> downloadAttachmentResource(
            UUID ticketId, UUID attachmentId, UUID callerId, boolean isHrAdmin, boolean isSupportAgent) throws IOException {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new EntityNotFoundException("Ticket not found with ID: " + ticketId));

        boolean isRequester = ticket.getRequester().getId().equals(callerId);
        boolean isAssigned = ticket.getAssignedAgent() != null && ticket.getAssignedAgent().getId().equals(callerId);
        boolean isQueueMember = ticket.getQueue() != null && queueMemberRepository.isAgentActiveInQueue(ticket.getQueue().getId(), callerId);

        if (!isRequester && !isAssigned && !isQueueMember && !isHrAdmin) {
            throw new AccessDeniedException("Not authorized to download attachments from ticket " + ticket.getTicketNumber());
        }

        TicketAttachment attachment = ticketAttachmentRepository.findById(attachmentId)
                .orElseThrow(() -> new EntityNotFoundException("Attachment not found with ID: " + attachmentId));

        if (!attachment.getTicket().getId().equals(ticketId)) {
            throw new IllegalArgumentException("Attachment does not belong to specified ticket");
        }

        Path filePath = Paths.get(attachment.getFilePath());
        if (!Files.exists(filePath) || !Files.isRegularFile(filePath)) {
            throw new EntityNotFoundException("Attachment file not found for ID: " + attachmentId);
        }
        Resource resource = new UrlResource(filePath.toUri());

        return Map.entry(attachment, resource);
    }

    // =========================================================================
    // 7. ROUTING HISTORY
    // =========================================================================

    @Transactional(readOnly = true)
    public List<TicketRoutingHistoryResponse> getTicketRoutingHistory(UUID ticketId, UUID callerId, boolean isHrAdmin, boolean isSupportAgent) {
        Ticket ticket = ticketRepository.findById(ticketId)
                .orElseThrow(() -> new EntityNotFoundException("Ticket not found with ID: " + ticketId));

        boolean isRequester = ticket.getRequester().getId().equals(callerId);
        boolean isAssigned = ticket.getAssignedAgent() != null && ticket.getAssignedAgent().getId().equals(callerId);
        boolean isQueueMember = ticket.getQueue() != null && queueMemberRepository.isAgentActiveInQueue(ticket.getQueue().getId(), callerId);

        if (!isRequester && !isAssigned && !isQueueMember && !isHrAdmin) {
            throw new AccessDeniedException("Not authorized to view ticket history");
        }

        return ticketRoutingHistoryRepository.findByTicketIdOrderByCreatedAtAsc(ticketId).stream()
                .map(this::mapHistory)
                .collect(Collectors.toList());
    }

    // =========================================================================
    // MAPPERS
    // =========================================================================

    private TicketResponse mapTicket(Ticket t, List<TicketCommentResponse> comments) {
        User req = t.getRequester();
        User agent = t.getAssignedAgent();
        TicketCategory cat = t.getCategory();
        SupportQueue queue = t.getQueue();
        SlaPolicy sla = t.getSlaPolicy();

        List<TicketAttachmentResponse> attachments = ticketAttachmentRepository.findByTicketId(t.getId()).stream()
                .map(this::mapAttachment)
                .collect(Collectors.toList());

        return TicketResponse.builder()
                .id(t.getId())
                .ticketNumber(t.getTicketNumber())
                .title(t.getTitle())
                .description(t.getDescription())
                .status(t.getStatus())
                .priority(t.getPriority())
                .requesterId(req != null ? req.getId() : null)
                .requesterName(req != null ? req.getFirstName() + " " + req.getLastName() : null)
                .requesterEmail(req != null ? req.getEmail() : null)
                .assigneeId(agent != null ? agent.getId() : null)
                .assignedAgentId(agent != null ? agent.getId() : null)
                .assignedAgentName(agent != null ? agent.getFirstName() + " " + agent.getLastName() : null)
                .assignedAgentEmail(agent != null ? agent.getEmail() : null)
                .categoryId(cat != null ? cat.getId() : null)
                .categoryName(cat != null ? cat.getName() : null)
                .categoryCode(cat != null ? cat.getCode() : null)
                .queueId(queue != null ? queue.getId() : null)
                .queueName(queue != null ? queue.getName() : null)
                .slaPolicyId(sla != null ? sla.getId() : null)
                .slaDueAt(t.getSlaDueAt())
                .leaveRequestId(t.getLeaveRequest() != null ? t.getLeaveRequest().getId() : null)
                .leaveRequestSummary(t.getLeaveRequest() != null ?
                        (t.getLeaveRequest().getLeaveType() != null ? t.getLeaveRequest().getLeaveType().getName() : "Leave")
                                + " (" + t.getLeaveRequest().getStartDate() + " to " + t.getLeaveRequest().getEndDate() + ") - "
                                + t.getLeaveRequest().getStatus() : null)
                .pausedAt(t.getPausedAt())
                .totalPausedMinutes(t.getTotalPausedMinutes())
                .createdAt(t.getCreatedAt())
                .updatedAt(t.getUpdatedAt())
                .resolvedAt(t.getResolvedAt())
                .closedAt(t.getClosedAt())
                .csatRating(t.getCsatRating())
                .csatFeedback(t.getCsatFeedback())
                .csatSubmittedAt(t.getCsatSubmittedAt())
                .comments(comments)
                .attachments(attachments)
                .build();
    }

    private TicketCommentResponse mapComment(TicketComment c) {
        User author = c.getAuthor();
        return TicketCommentResponse.builder()
                .id(c.getId())
                .ticketId(c.getTicket().getId())
                .authorId(author != null ? author.getId() : null)
                .authorName(author != null ? author.getFirstName() + " " + author.getLastName() : null)
                .authorEmail(author != null ? author.getEmail() : null)
                .content(c.getContent())
                .isInternal(c.getIsInternalNote())
                .isInternalNote(c.getIsInternalNote())
                .createdAt(c.getCreatedAt())
                .build();
    }

    private TicketAttachmentResponse mapAttachment(TicketAttachment a) {
        User uploader = a.getUploadedBy();
        return TicketAttachmentResponse.builder()
                .id(a.getId())
                .ticketId(a.getTicket().getId())
                .commentId(a.getComment() != null ? a.getComment().getId() : null)
                .uploadedById(uploader != null ? uploader.getId() : null)
                .uploadedByName(uploader != null ? uploader.getFirstName() + " " + uploader.getLastName() : null)
                .fileName(a.getFileName())
                .filePath(a.getFilePath())
                .fileSizeBytes(a.getFileSizeBytes())
                .mimeType(a.getMimeType())
                .createdAt(a.getCreatedAt())
                .build();
    }

    private TicketRoutingHistoryResponse mapHistory(TicketRoutingHistory h) {
        User prev = h.getPreviousAgent();
        User next = h.getNewAgent();
        User changed = h.getChangedBy();

        return TicketRoutingHistoryResponse.builder()
                .id(h.getId())
                .ticketId(h.getTicket().getId())
                .previousAgentId(prev != null ? prev.getId() : null)
                .previousAgentName(prev != null ? prev.getFirstName() + " " + prev.getLastName() : null)
                .newAgentId(next != null ? next.getId() : null)
                .newAgentName(next != null ? next.getFirstName() + " " + next.getLastName() : null)
                .reason(h.getReason())
                .changedById(changed != null ? changed.getId() : null)
                .changedByName(changed != null ? changed.getFirstName() + " " + changed.getLastName() : null)
                .createdAt(h.getCreatedAt())
                .build();
    }
}
