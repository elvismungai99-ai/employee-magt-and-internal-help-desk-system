package com.leavemgt.identity.service;

import com.leavemgt.common.security.LoginRateLimiter;
import com.leavemgt.common.security.RefreshTokenService;
import com.leavemgt.identity.dto.CreateUserRequest;
import com.leavemgt.identity.dto.UserProfileResponse;
import com.leavemgt.identity.entity.*;
import com.leavemgt.identity.repository.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class UserService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final DepartmentRepository departmentRepository;
    private final ReportingHierarchyRepository hierarchyRepository;
    private final PasswordEncoder passwordEncoder;
    private final com.leavemgt.leave.service.LeaveBalanceService leaveBalanceService;
    private final LoginRateLimiter loginRateLimiter;
    private final RefreshTokenService refreshTokenService;
    private final SecureRandom secureRandom = new SecureRandom();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.leavemgt.platform.service.AuditLogService auditLogService;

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

        User user = User.builder()
                .firstName(request.getFirstName())
                .lastName(request.getLastName())
                .email(normalizedEmail)
                .passwordHash(passwordEncoder.encode(request.getPassword()))
                .employeeCode(employeeCode)
                .jobTitle(request.getJobTitle() != null ? request.getJobTitle() : request.getRoleName())
                .phone(request.getPhone())
                .department(department)
                .status("ACTIVE")
                .roles(new HashSet<>(Collections.singletonList(role)))
                .build();

        User savedUser = userRepository.save(user);

        // Initialize current-year leave balances for all active leave types
        leaveBalanceService.initializeBalancesForUser(savedUser, java.time.Year.now().getValue());

        // Assign manager via reporting_hierarchy if provided
        if (request.getManagerId() != null) {
            User manager = userRepository.findById(request.getManagerId())
                    .orElseThrow(() -> new IllegalArgumentException("Manager user not found"));

            ReportingHierarchy hierarchy = ReportingHierarchy.builder()
                    .employee(savedUser)
                    .manager(manager)
                    .relationshipType(RelationshipType.DIRECT)
                    .isActive(true)
                    .effectiveFrom(LocalDate.now())
                    .build();

            hierarchyRepository.save(hierarchy);
            hierarchyRepository.flush();
        }

        return mapToUserProfileResponse(savedUser);
    }

    @Transactional
    public UserProfileResponse assignManager(UUID employeeId, UUID managerId) {
        User employee = userRepository.findById(employeeId)
                .orElseThrow(() -> new IllegalArgumentException("Employee user not found with ID: " + employeeId));

        User manager = userRepository.findById(managerId)
                .orElseThrow(() -> new IllegalArgumentException("Manager user not found with ID: " + managerId));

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

        // Initialize current-year leave balances for active leave types
        leaveBalanceService.initializeBalancesForUser(savedUser, java.time.Year.now().getValue());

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
        return mapToUserProfileResponse(savedUser);
    }

    @Transactional
    public UserProfileResponse unlockUserAccount(UUID userId, boolean reactivate, UUID adminUserId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found with ID: " + userId));

        loginRateLimiter.resetForEmail(user.getEmail());

        String previousStatus = user.getStatus();
        if (reactivate && !"ACTIVE".equalsIgnoreCase(previousStatus) && !"PENDING_APPROVAL".equalsIgnoreCase(previousStatus)) {
            user.setStatus("ACTIVE");
            userRepository.save(user);
            leaveBalanceService.initializeBalancesForUser(user, java.time.Year.now().getValue());
        }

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
                .status(user.getStatus())
                .department(deptDto)
                .roles(roles)
                .permissions(permissions)
                .manager(managerDto)
                .build();
    }
}
