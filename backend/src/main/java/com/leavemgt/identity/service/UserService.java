package com.leavemgt.identity.service;

import com.leavemgt.common.security.LoginRateLimiter;
import com.leavemgt.common.security.RefreshTokenService;
import com.leavemgt.helpdesk.entity.QueueMember;
import com.leavemgt.helpdesk.entity.Ticket;
import com.leavemgt.helpdesk.entity.TicketRoutingHistory;
import com.leavemgt.helpdesk.entity.TicketStatus;
import com.leavemgt.helpdesk.repository.QueueMemberRepository;
import com.leavemgt.helpdesk.repository.TicketRepository;
import com.leavemgt.helpdesk.repository.TicketRoutingHistoryRepository;
import com.leavemgt.helpdesk.service.HelpdeskTaxonomyService;
import com.leavemgt.identity.dto.ColleagueSummaryResponse;
import com.leavemgt.identity.dto.CreateUserRequest;
import com.leavemgt.identity.dto.UpdateUserRequest;
import com.leavemgt.identity.dto.UserProfileResponse;
import com.leavemgt.identity.entity.*;
import com.leavemgt.identity.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class UserService {

    private static final Set<String> ALLOWED_MANAGER_ROLES = Set.of(
            "LINE_MANAGER", "ROLE_LINE_MANAGER",
            "MANAGER", "ROLE_MANAGER",
            "HR_ADMIN", "ROLE_HR_ADMIN"
    );

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final DepartmentRepository departmentRepository;
    private final ReportingHierarchyRepository hierarchyRepository;
    private final PasswordEncoder passwordEncoder;
    private final com.leavemgt.leave.service.LeaveBalanceService leaveBalanceService;
    private final LoginRateLimiter loginRateLimiter;
    private final RefreshTokenService refreshTokenService;
    private final SecureRandom secureRandom = new SecureRandom();

    @Autowired(required = false)
    private com.leavemgt.platform.service.AuditLogService auditLogService;

    @Autowired(required = false)
    private HelpdeskTaxonomyService helpdeskTaxonomyService;

    @Autowired(required = false)
    private TicketRepository ticketRepository;

    @Autowired(required = false)
    private TicketRoutingHistoryRepository ticketRoutingHistoryRepository;

    @Autowired(required = false)
    private QueueMemberRepository queueMemberRepository;

    public UserService(UserRepository userRepository,
                       RoleRepository roleRepository,
                       DepartmentRepository departmentRepository,
                       ReportingHierarchyRepository hierarchyRepository,
                       PasswordEncoder passwordEncoder,
                       com.leavemgt.leave.service.LeaveBalanceService leaveBalanceService,
                       LoginRateLimiter loginRateLimiter,
                       RefreshTokenService refreshTokenService) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.departmentRepository = departmentRepository;
        this.hierarchyRepository = hierarchyRepository;
        this.passwordEncoder = passwordEncoder;
        this.leaveBalanceService = leaveBalanceService;
        this.loginRateLimiter = loginRateLimiter;
        this.refreshTokenService = refreshTokenService;
    }

    @Transactional(readOnly = true)
    public UserProfileResponse getCurrentUserProfile(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found"));

        return mapToUserProfileResponse(user);
    }

    @Transactional
    public UserProfileResponse createUserByAdmin(CreateUserRequest request) {
        String normalizedEmail = request.getEmail().toLowerCase().trim();
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new IllegalArgumentException("Email already in use");
        }

        Role role = roleRepository.findByName(request.getRoleName().toUpperCase().trim())
                .orElseThrow(() -> new IllegalArgumentException("Invalid role: " + request.getRoleName()));

        Department department = null;
        if (request.getDepartmentId() != null) {
            department = departmentRepository.findById(request.getDepartmentId())
                    .orElseThrow(() -> new IllegalArgumentException("Invalid department ID"));
        }

        String employeeCode = request.getEmployeeCode();
        if (employeeCode == null || employeeCode.isBlank()) {
            employeeCode = "EMP-" + (10000 + secureRandom.nextInt(90000));
            while (userRepository.existsByEmployeeCode(employeeCode)) {
                employeeCode = "EMP-" + (10000 + secureRandom.nextInt(90000));
            }
        }

        String normalizedGender = normalizeGender(request.getGender());

        User user = User.builder()
                .firstName(request.getFirstName())
                .lastName(request.getLastName())
                .email(normalizedEmail)
                .passwordHash(passwordEncoder.encode(request.getPassword()))
                .employeeCode(employeeCode)
                .jobTitle(request.getJobTitle() != null ? request.getJobTitle() : request.getRoleName())
                .phone(request.getPhone())
                .gender(normalizedGender)
                .department(department)
                .status("ACTIVE")
                .roles(new HashSet<>(Collections.singletonList(role)))
                .build();

        User savedUser = userRepository.save(user);

        // Initialize current-year leave balances for all active leave types
        leaveBalanceService.initializeBalancesForUser(savedUser, java.time.Year.now().getValue());

        // Assign manager via reporting_hierarchy if provided
        if (request.getManagerId() != null) {
            assignManager(savedUser.getId(), request.getManagerId());
        }

        // Assign support queues if provided (e.g. when creating a SUPPORT_AGENT)
        if (request.getQueueIds() != null && !request.getQueueIds().isEmpty() && helpdeskTaxonomyService != null) {
            for (UUID queueId : request.getQueueIds()) {
                if (queueId != null) {
                    helpdeskTaxonomyService.addAgentToQueue(queueId, savedUser.getId(), null);
                }
            }
        }

        if (auditLogService != null) {
            auditLogService.log(null, "HR_ADMIN", "USER_CREATED", "USER", savedUser.getId().toString(),
                    String.format("Created user %s (%s) with role %s", savedUser.getEmail(), savedUser.getEmployeeCode(), role.getName()), null);
        }

        return mapToUserProfileResponse(savedUser);
    }

    @Transactional
    public UserProfileResponse assignManager(UUID employeeId, UUID managerId) {
        if (employeeId == null || managerId == null) {
            throw new IllegalArgumentException("Both employeeId and managerId are required");
        }
        if (employeeId.equals(managerId)) {
            throw new IllegalArgumentException("Employee cannot be assigned as their own manager");
        }

        User employee = userRepository.findById(employeeId)
                .orElseThrow(() -> new IllegalArgumentException("Employee user not found with ID: " + employeeId));

        User manager = userRepository.findById(managerId)
                .orElseThrow(() -> new IllegalArgumentException("Manager user not found with ID: " + managerId));

        if (!"ACTIVE".equalsIgnoreCase(employee.getStatus())) {
            throw new IllegalArgumentException("Cannot assign manager: employee is not ACTIVE");
        }
        if (!"ACTIVE".equalsIgnoreCase(manager.getStatus())) {
            throw new IllegalArgumentException("Cannot assign manager: proposed manager is not ACTIVE");
        }

        boolean hasManagerRole = manager.getRoles() != null && manager.getRoles().stream()
                .map(Role::getName)
                .anyMatch(ALLOWED_MANAGER_ROLES::contains);
        if (!hasManagerRole) {
            throw new IllegalArgumentException("Proposed manager does not hold LINE_MANAGER or HR_ADMIN privileges");
        }

        // Cycle check
        UUID current = managerId;
        Set<UUID> visited = new HashSet<>();
        visited.add(current);
        while (current != null) {
            if (current.equals(employeeId)) {
                throw new IllegalArgumentException("Cycle detected in reporting hierarchy");
            }
            Optional<ReportingHierarchy> parentOpt = hierarchyRepository.findCurrentManagerForEmployee(current);
            if (parentOpt.isPresent() && parentOpt.get().getManager() != null) {
                UUID next = parentOpt.get().getManager().getId();
                if (!visited.add(next)) break;
                current = next;
            } else {
                break;
            }
        }

        // Deactivate any existing active hierarchy for this employee
        List<ReportingHierarchy> activeList = hierarchyRepository.findActiveDirectRowsForEmployee(employeeId);
        for (ReportingHierarchy rh : activeList) {
            rh.setIsActive(false);
            rh.setEffectiveTo(LocalDate.now());
            hierarchyRepository.save(rh);
        }
        hierarchyRepository.flush();

        ReportingHierarchy hierarchy = ReportingHierarchy.builder()
                .employee(employee)
                .manager(manager)
                .relationshipType(RelationshipType.DIRECT)
                .isActive(true)
                .effectiveFrom(LocalDate.now())
                .build();

        hierarchyRepository.save(hierarchy);
        hierarchyRepository.flush();

        if (auditLogService != null) {
            auditLogService.log(null, "HR_ADMIN", "MANAGER_ASSIGNED", "USER", employee.getId().toString(),
                    String.format("Assigned manager %s (%s) to %s", manager.getFullName(), manager.getEmail(), employee.getEmail()), null);
        }

        return mapToUserProfileResponse(employee);
    }

    @Transactional(readOnly = true)
    public List<UserProfileResponse> getAllUsers() {
        Map<UUID, ReportingHierarchy> managerMap = buildActiveManagerMap();
        return userRepository.findAllWithRolesAndDepartment().stream()
                .map(u -> mapToUserProfileResponse(u, managerMap.get(u.getId()), true))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<UserProfileResponse> getAllActiveUsers() {
        Map<UUID, ReportingHierarchy> managerMap = buildActiveManagerMap();
        return userRepository.findAllByStatusWithRolesAndDepartment("ACTIVE").stream()
                .map(u -> mapToUserProfileResponse(u, managerMap.get(u.getId()), true))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<ColleagueSummaryResponse> getColleagueSummaries() {
        return userRepository.findAllByStatusWithRolesAndDepartment("ACTIVE").stream()
                .map(u -> ColleagueSummaryResponse.builder()
                        .id(u.getId())
                        .fullName(u.getFullName())
                        .jobTitle(u.getJobTitle())
                        .department(u.getDepartment() != null
                                ? UserProfileResponse.DepartmentDto.builder()
                                        .id(u.getDepartment().getId())
                                        .name(u.getDepartment().getName())
                                        .code(u.getDepartment().getCode())
                                        .build()
                                : null)
                        .build())
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<UserProfileResponse> getPendingRegistrations() {
        return userRepository.findAllByStatusWithRolesAndDepartment("PENDING_APPROVAL").stream()
                .map(u -> mapToUserProfileResponse(u, null, true))
                .collect(Collectors.toList());
    }

    private Map<UUID, ReportingHierarchy> buildActiveManagerMap() {
        List<ReportingHierarchy> allActive = hierarchyRepository.findAllActiveHierarchiesWithUsers(LocalDate.now());
        Map<UUID, ReportingHierarchy> map = new HashMap<>();
        for (ReportingHierarchy rh : allActive) {
            UUID empId = rh.getEmployee().getId();
            ReportingHierarchy existing = map.get(empId);
            if (existing == null || (existing.getRelationshipType() != RelationshipType.DIRECT && rh.getRelationshipType() == RelationshipType.DIRECT)) {
                map.put(empId, rh);
            }
        }
        return map;
    }

    @Transactional
    public UserProfileResponse approveUserRegistration(UUID userId, UUID managerId, UUID departmentId) {
        return approveUserRegistration(userId, managerId, departmentId, null);
    }

    @Transactional
    public UserProfileResponse approveUserRegistration(UUID userId, UUID managerId, UUID departmentId, List<UUID> queueIds) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found with ID: " + userId));

        if (!"PENDING_APPROVAL".equalsIgnoreCase(user.getStatus())) {
            throw new IllegalStateException("User " + user.getEmail() + " is not in PENDING_APPROVAL status (current: " + user.getStatus() + ")");
        }

        user.setStatus("ACTIVE");

        if (departmentId != null) {
            Department dept = departmentRepository.findById(departmentId).orElse(null);
            if (dept != null) {
                user.setDepartment(dept);
            }
        }

        User savedUser = userRepository.save(user);

        // Assign line manager if provided
        if (managerId != null) {
            assignManager(savedUser.getId(), managerId);
        }

        // Assign support queues if provided
        if (queueIds != null && !queueIds.isEmpty() && helpdeskTaxonomyService != null) {
            for (UUID queueId : queueIds) {
                if (queueId != null) {
                    helpdeskTaxonomyService.addAgentToQueue(queueId, savedUser.getId(), null);
                }
            }
        }

        // Initialize current-year leave balances for active leave types
        leaveBalanceService.initializeBalancesForUser(savedUser, java.time.Year.now().getValue());

        if (auditLogService != null) {
            auditLogService.log(null, "HR_ADMIN", "USER_APPROVED", "USER", savedUser.getId().toString(),
                    "Approved user registration for " + savedUser.getEmail(), null);
        }

        return mapToUserProfileResponse(savedUser);
    }

    @Transactional
    public UserProfileResponse rejectUserRegistration(UUID userId, String reason) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found with ID: " + userId));

        if (!"PENDING_APPROVAL".equalsIgnoreCase(user.getStatus())) {
            throw new IllegalStateException("User " + user.getEmail() + " is not in PENDING_APPROVAL status (current: " + user.getStatus() + ")");
        }

        user.setStatus("REJECTED");
        User savedUser = userRepository.save(user);
        if (auditLogService != null) {
            auditLogService.log(null, "HR_ADMIN", "USER_REJECTED", "USER", savedUser.getId().toString(),
                    "Rejected user registration for " + savedUser.getEmail() + (reason != null ? ": " + reason : ""), null);
        }
        return mapToUserProfileResponse(savedUser);
    }

    @Transactional
    public UserProfileResponse unlockUserAccount(UUID userId, boolean reactivate, UUID adminUserId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found with ID: " + userId));

        loginRateLimiter.resetForEmail(user.getEmail());

        String previousStatus = user.getStatus();
        user.incrementTokenVersion();
        if (reactivate && !"ACTIVE".equalsIgnoreCase(previousStatus) && !"PENDING_APPROVAL".equalsIgnoreCase(previousStatus)) {
            user.setStatus("ACTIVE");
            leaveBalanceService.initializeBalancesForUser(user, java.time.Year.now().getValue());
        }
        userRepository.save(user);

        if (auditLogService != null) {
            String actorEmail = adminUserId != null
                    ? userRepository.findById(adminUserId).map(User::getEmail).orElse("HR_ADMIN")
                    : "HR_ADMIN";
            auditLogService.log(
                    adminUserId,
                    actorEmail,
                    "USER_ACCOUNT_UNLOCKED",
                    "USER",
                    user.getId().toString(),
                    String.format("Cleared login rate-limit lockouts for %s (status: %s -> %s)", user.getEmail(), previousStatus, user.getStatus()),
                    null
            );
        }

        return mapToUserProfileResponse(user);
    }

    @Transactional
    public UserProfileResponse resetUserPassword(UUID userId, String newPassword, UUID adminUserId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found with ID: " + userId));

        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.incrementTokenVersion();
        userRepository.save(user);

        // Clear any lockouts and revoke all existing refresh tokens immediately
        loginRateLimiter.resetForEmail(user.getEmail());
        refreshTokenService.revokeAllTokensForUser(user.getId());

        if (auditLogService != null) {
            String actorEmail = adminUserId != null
                    ? userRepository.findById(adminUserId).map(User::getEmail).orElse("HR_ADMIN")
                    : "HR_ADMIN";
            auditLogService.log(
                    adminUserId,
                    actorEmail,
                    "ADMIN_PASSWORD_RESET",
                    "USER",
                    user.getId().toString(),
                    "Administrator reset password and revoked active refresh tokens for " + user.getEmail(),
                    null
            );
        }

        return mapToUserProfileResponse(user);
    }

    @Transactional
    public UserProfileResponse updateUser(UUID userId, UpdateUserRequest request, UUID adminUserId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found with ID: " + userId));

        List<String> changes = new ArrayList<>();

        if (request.getFirstName() != null && !request.getFirstName().isBlank()) {
            user.setFirstName(request.getFirstName().trim());
        }
        if (request.getLastName() != null && !request.getLastName().isBlank()) {
            user.setLastName(request.getLastName().trim());
        }
        if (request.getJobTitle() != null) {
            user.setJobTitle(request.getJobTitle().trim());
        }
        if (request.getPhone() != null) {
            user.setPhone(request.getPhone().trim());
        }
        if (request.getGender() != null) {
            String prevGender = user.getGender();
            String nextGender = normalizeGender(request.getGender());
            if (!Objects.equals(prevGender, nextGender)) {
                user.setGender(nextGender);
                changes.add("gender=" + (nextGender != null ? nextGender : "UNSPECIFIED"));
            }
        }

        if (Boolean.TRUE.equals(request.getClearDepartment())) {
            if (user.getDepartment() != null) {
                changes.add("department=NONE");
                user.setDepartment(null);
            }
        } else if (request.getDepartmentId() != null) {
            Department dept = departmentRepository.findById(request.getDepartmentId())
                    .orElseThrow(() -> new IllegalArgumentException("Invalid department ID: " + request.getDepartmentId()));
            if (user.getDepartment() == null || !user.getDepartment().getId().equals(dept.getId())) {
                user.setDepartment(dept);
                changes.add("department=" + dept.getName());
            }
        }

        boolean rolesUpdated = false;
        Set<String> requestedRoleNames = new LinkedHashSet<>();
        if (request.getRoleNames() != null) {
            for (String r : request.getRoleNames()) {
                if (r != null && !r.isBlank()) {
                    requestedRoleNames.add(r.toUpperCase().replace("ROLE_", "").trim());
                }
            }
        }
        if (request.getRoleName() != null && !request.getRoleName().isBlank()) {
            requestedRoleNames.add(request.getRoleName().toUpperCase().replace("ROLE_", "").trim());
        }

        if (!requestedRoleNames.isEmpty()) {
            if (adminUserId != null && adminUserId.equals(userId) && !requestedRoleNames.contains("HR_ADMIN")) {
                throw new IllegalArgumentException("You cannot remove your own HR_ADMIN role");
            }
            Set<Role> newRoles = new HashSet<>();
            for (String rName : requestedRoleNames) {
                Role resolved = roleRepository.findByName(rName)
                        .orElseThrow(() -> new IllegalArgumentException("Invalid role: " + rName));
                newRoles.add(resolved);
            }
            Set<String> oldRoleNames = user.getRoles().stream().map(Role::getName).collect(Collectors.toSet());
            if (!oldRoleNames.equals(requestedRoleNames)) {
                user.setRoles(newRoles);
                user.incrementTokenVersion();
                refreshTokenService.revokeAllTokensForUser(user.getId());
                rolesUpdated = true;
                changes.add("roles=" + String.join(",", requestedRoleNames));
            }
        }

        User saved = userRepository.save(user);

        if (auditLogService != null) {
            String actorEmail = adminUserId != null
                    ? userRepository.findById(adminUserId).map(User::getEmail).orElse("HR_ADMIN")
                    : "HR_ADMIN";
            String action = rolesUpdated ? "USER_ROLE_CHANGED" : "USER_UPDATED";
            auditLogService.log(adminUserId, actorEmail, action, "USER", saved.getId().toString(),
                    "Updated user " + saved.getEmail() + (changes.isEmpty() ? "" : ": " + String.join(", ", changes)), null);
        }

        return mapToUserProfileResponse(saved);
    }

    @Transactional
    public UserProfileResponse deactivateUser(UUID userId, UUID adminUserId) {
        if (adminUserId != null && adminUserId.equals(userId)) {
            throw new IllegalArgumentException("Administrators cannot deactivate their own account");
        }
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found with ID: " + userId));

        user.setStatus("INACTIVE");
        user.incrementTokenVersion();
        User saved = userRepository.save(user);

        loginRateLimiter.resetForEmail(user.getEmail());
        refreshTokenService.revokeAllTokensForUser(user.getId());

        LocalDate today = LocalDate.now();
        // Close active reporting hierarchy rows where user is employee or manager
        for (ReportingHierarchy rh : hierarchyRepository.findActiveHierarchyForEmployee(userId, today)) {
            rh.setIsActive(false);
            rh.setEffectiveTo(today);
            hierarchyRepository.save(rh);
        }
        for (ReportingHierarchy rh : hierarchyRepository.findActiveSubordinatesForManager(userId, today)) {
            rh.setIsActive(false);
            rh.setEffectiveTo(today);
            hierarchyRepository.save(rh);
        }

        // Remove from support queues and return open assigned tickets to queue
        if (queueMemberRepository != null) {
            for (QueueMember qm : queueMemberRepository.findByAgentUserIdAndIsActiveTrue(userId)) {
                qm.setIsActive(false);
                queueMemberRepository.save(qm);
            }
        }
        int releasedTickets = 0;
        if (ticketRepository != null) {
            List<Ticket> openTickets = ticketRepository.findOpenTicketsByAssignedAgentId(
                    userId, List.of(TicketStatus.RESOLVED, TicketStatus.CLOSED));
            User adminUser = adminUserId != null ? userRepository.findById(adminUserId).orElse(null) : null;
            for (Ticket t : openTickets) {
                t.setAssignedAgent(null);
                if (t.getStatus() == TicketStatus.ASSIGNED || t.getStatus() == TicketStatus.IN_PROGRESS) {
                    t.setStatus(TicketStatus.TRIAGED);
                }
                ticketRepository.save(t);
                if (ticketRoutingHistoryRepository != null) {
                    ticketRoutingHistoryRepository.save(TicketRoutingHistory.builder()
                            .ticket(t)
                            .previousAgent(saved)
                            .newAgent(null)
                            .reason("AGENT_DEACTIVATED")
                            .changedBy(adminUser)
                            .build());
                }
                releasedTickets++;
            }
        }

        if (auditLogService != null) {
            String actorEmail = adminUserId != null
                    ? userRepository.findById(adminUserId).map(User::getEmail).orElse("HR_ADMIN")
                    : "HR_ADMIN";
            auditLogService.log(adminUserId, actorEmail, "USER_DEACTIVATED", "USER", saved.getId().toString(),
                    String.format("Deactivated user %s, revoked active tokens, and returned %d open ticket(s) to queue",
                            saved.getEmail(), releasedTickets), null);
        }

        return mapToUserProfileResponse(saved);
    }

    private String normalizeGender(String rawGender) {
        if (rawGender == null || rawGender.isBlank()) {
            return null;
        }
        String g = rawGender.trim().toUpperCase();
        if ("UNSPECIFIED".equals(g) || "NONE".equals(g)) {
            return null;
        }
        if (!Set.of("FEMALE", "MALE", "OTHER").contains(g)) {
            throw new IllegalArgumentException("Gender must be FEMALE, MALE, OTHER, or UNSPECIFIED");
        }
        return g;
    }

    private UserProfileResponse mapToUserProfileResponse(User user) {
        ReportingHierarchy resolved = null;
        try {
            resolved = hierarchyRepository.findCurrentManagerForEmployee(user.getId()).orElse(null);
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(UserService.class)
                    .warn("Could not resolve reporting hierarchy for user {} during profile load: {}", user.getEmail(), e.getMessage());
        }
        return mapToUserProfileResponse(user, resolved, true);
    }

    private UserProfileResponse mapToUserProfileResponse(User user, ReportingHierarchy resolvedHierarchy, boolean hierarchyPreloaded) {
        UserProfileResponse.DepartmentDto deptDto = null;
        if (user.getDepartment() != null) {
            deptDto = UserProfileResponse.DepartmentDto.builder()
                    .id(user.getDepartment().getId())
                    .name(user.getDepartment().getName())
                    .code(user.getDepartment().getCode())
                    .build();
        }

        List<String> roles = user.getRoles() != null
                ? user.getRoles().stream().filter(Objects::nonNull).map(Role::getName).filter(Objects::nonNull).collect(Collectors.toList())
                : Collections.emptyList();

        List<String> permissions = user.getRoles() != null
                ? user.getRoles().stream()
                        .filter(Objects::nonNull)
                        .flatMap(r -> r.getPermissions() != null ? r.getPermissions().stream() : java.util.stream.Stream.empty())
                        .filter(Objects::nonNull)
                        .map(Permission::getPermissionCode)
                        .filter(Objects::nonNull)
                        .distinct()
                        .collect(Collectors.toList())
                : Collections.emptyList();

        UserProfileResponse.ManagerSummaryDto managerDto = null;
        ReportingHierarchy rh = hierarchyPreloaded ? resolvedHierarchy : hierarchyRepository.findCurrentManagerForEmployee(user.getId()).orElse(null);
        if (rh != null && rh.getManager() != null) {
            User manager = rh.getManager();
            managerDto = UserProfileResponse.ManagerSummaryDto.builder()
                    .id(manager.getId())
                    .fullName(manager.getFullName())
                    .email(manager.getEmail())
                    .relationshipType(rh.getRelationshipType() != null ? rh.getRelationshipType().name() : null)
                    .effectiveFrom(rh.getEffectiveFrom())
                    .build();
        }

        return UserProfileResponse.builder()
                .id(user.getId())
                .employeeCode(user.getEmployeeCode())
                .email(user.getEmail())
                .firstName(user.getFirstName())
                .lastName(user.getLastName())
                .fullName(user.getFullName())
                .jobTitle(user.getJobTitle())
                .phone(user.getPhone())
                .gender(user.getGender())
                .status(user.getStatus())
                .department(deptDto)
                .roles(roles)
                .permissions(permissions)
                .manager(managerDto)
                .build();
    }
}
