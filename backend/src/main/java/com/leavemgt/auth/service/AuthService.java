package com.leavemgt.auth.service;

import com.leavemgt.auth.dto.AuthResponse;
import com.leavemgt.auth.dto.ChangePasswordRequest;
import com.leavemgt.auth.dto.LoginRequest;
import com.leavemgt.auth.dto.RefreshTokenRequest;
import com.leavemgt.auth.dto.RegisterRequest;
import com.leavemgt.common.exception.RateLimitExceededException;
import com.leavemgt.common.security.JwtService;
import com.leavemgt.common.security.LoginRateLimiter;
import com.leavemgt.common.security.RefreshTokenService;
import com.leavemgt.identity.entity.Department;
import com.leavemgt.identity.entity.Permission;
import com.leavemgt.identity.entity.Role;
import com.leavemgt.identity.entity.User;
import com.leavemgt.identity.repository.DepartmentRepository;
import com.leavemgt.identity.repository.RoleRepository;
import com.leavemgt.identity.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
public class AuthService {

    private static final Set<String> ALLOWED_REGISTRATION_ROLES = Set.of(
            "EMPLOYEE", "LINE_MANAGER", "SUPPORT_AGENT"
    );

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final DepartmentRepository departmentRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokenService;
    private final LoginRateLimiter loginRateLimiter;
    private final com.leavemgt.leave.service.LeaveBalanceService leaveBalanceService;

    @Value("${jwt.access-token-expiration-ms:900000}")
    private long accessTokenExpirationMs;

    @Value("${app.auth.require-registration-approval:true}")
    private boolean requireRegistrationApproval;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.leavemgt.platform.service.AuditLogService auditLogService;

    public AuthService(UserRepository userRepository,
                       RoleRepository roleRepository,
                       DepartmentRepository departmentRepository,
                       PasswordEncoder passwordEncoder,
                       JwtService jwtService,
                       RefreshTokenService refreshTokenService,
                       LoginRateLimiter loginRateLimiter,
                       com.leavemgt.leave.service.LeaveBalanceService leaveBalanceService) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.departmentRepository = departmentRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.refreshTokenService = refreshTokenService;
        this.loginRateLimiter = loginRateLimiter;
        this.leaveBalanceService = leaveBalanceService;
    }

    public boolean isInitialSetupRequired() {
        return userRepository.count() == 0;
    }

    @Transactional
    public User register(RegisterRequest request) {
        return register(request, null);
    }

    @Transactional
    public User register(RegisterRequest request, String clientIp) {
        if (clientIp != null && !clientIp.isBlank()) {
            String regKey = "reg:" + clientIp;
            if (loginRateLimiter.isBlocked(regKey)) {
                throw new RateLimitExceededException("Too many registration requests from this address. Please try again later.");
            }
            loginRateLimiter.recordFailedAttempt(regKey);
        }
        String normalizedEmail = request.getEmail().toLowerCase().trim();
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new IllegalArgumentException("Email already in use");
        }

        boolean isFirstUser = userRepository.count() == 0;
        Set<Role> assignedRoles = new HashSet<>();
        String initialStatus;

        if (isFirstUser) {
            // First user bootstrap: automatically promote the very first user in an empty system to HR_ADMIN with ACTIVE status
            Role adminRole = roleRepository.findByName("HR_ADMIN")
                    .orElseGet(() -> roleRepository.save(Role.builder()
                            .name("HR_ADMIN")
                            .description("HR and system administrator with full access")
                            .isSystemRole(true)
                            .build()));
            assignedRoles.add(adminRole);
            initialStatus = "ACTIVE";
            log.info("FIRST-TIME SYSTEM SETUP: Zero users detected. Registering initial administrator account for email: {}", request.getEmail());
        } else {
            // Collect requested role(s)
            Set<String> requestedRoleNames = new LinkedHashSet<>();
            if (request.getRoles() != null && !request.getRoles().isEmpty()) {
                requestedRoleNames.addAll(request.getRoles());
            }
            if (request.getRole() != null && !request.getRole().isBlank()) {
                for (String r : request.getRole().split(",")) {
                    if (!r.isBlank()) {
                        requestedRoleNames.add(r.trim());
                    }
                }
            }

            // Strict role privilege escalation prevention:
            // Anonymous self-registration must NEVER grant administrative privileges (HR_ADMIN, ADMIN).
            Set<String> sanitizedRoleNames = new LinkedHashSet<>();
            for (String rName : requestedRoleNames) {
                String cleanName = rName.toUpperCase().replace("ROLE_", "").trim();
                if ("HR_ADMIN".equals(cleanName) || "ADMIN".equals(cleanName) || "SUPERADMIN".equals(cleanName)) {
                    log.warn("SECURITY ALERT: Blocked privilege escalation attempt during registration for email {}. Forbidden role: {}",
                            request.getEmail(), cleanName);
                    continue;
                }
                if (ALLOWED_REGISTRATION_ROLES.contains(cleanName)) {
                    sanitizedRoleNames.add(cleanName);
                } else {
                    log.warn("Ignored unauthorized or unknown registration role '{}' for email {}", cleanName, request.getEmail());
                }
            }

            // Default to EMPLOYEE role if no permitted role was provided
            if (sanitizedRoleNames.isEmpty()) {
                sanitizedRoleNames.add("EMPLOYEE");
            }

            for (String rName : sanitizedRoleNames) {
                Role resolvedRole = roleRepository.findByName(rName)
                        .orElseGet(() -> roleRepository.save(Role.builder()
                                .name(rName)
                                .description(rName + " role")
                                .isSystemRole(true)
                                .build()));
                assignedRoles.add(resolvedRole);
            }

            initialStatus = requireRegistrationApproval ? "PENDING_APPROVAL" : "ACTIVE";
        }

        Department department = null;
        if (request.getDepartmentId() != null) {
            department = departmentRepository.findById(request.getDepartmentId()).orElse(null);
        }
        if (department == null && isFirstUser) {
            department = departmentRepository.findByCode("HR").orElse(null);
        }

        java.security.SecureRandom secureRandom = new java.security.SecureRandom();
        String employeeCode = "EMP-" + (10000 + secureRandom.nextInt(90000));
        while (userRepository.existsByEmployeeCode(employeeCode)) {
            employeeCode = "EMP-" + (10000 + secureRandom.nextInt(90000));
        }

        String defaultJobTitle = isFirstUser ? "HR Administrator" : "Employee";
        String resolvedJobTitle = (request.getJobTitle() != null && !request.getJobTitle().isBlank())
                ? request.getJobTitle().trim()
                : defaultJobTitle;

        User user = User.builder()
                .firstName(request.getFirstName())
                .lastName(request.getLastName())
                .email(request.getEmail().toLowerCase().trim())
                .passwordHash(passwordEncoder.encode(request.getPassword()))
                .employeeCode(employeeCode)
                .jobTitle(resolvedJobTitle)
                .phone(request.getPhone())
                .department(department)
                .status(initialStatus)
                .roles(assignedRoles)
                .build();

        User savedUser = userRepository.save(user);

        // If registered directly as ACTIVE, initialize current-year leave balances
        if ("ACTIVE".equalsIgnoreCase(initialStatus)) {
            try {
                leaveBalanceService.initializeBalancesForUser(savedUser, java.time.Year.now().getValue());
            } catch (Exception e) {
                log.warn("Could not auto-initialize leave balances for active user {}: {}", savedUser.getEmail(), e.getMessage());
            }
        }

        return savedUser;
    }

    @Transactional
    public AuthResponse login(LoginRequest request, String clientIp) {
        String normalizedEmail = request.getEmail().toLowerCase().trim();
        String rateLimitKey = clientIp + ":" + normalizedEmail;
        String accountLimitKey = "acct:" + normalizedEmail;

        if (loginRateLimiter.isBlocked(rateLimitKey) || loginRateLimiter.isBlocked(accountLimitKey)) {
            throw new RateLimitExceededException("Too many failed login attempts. Please try again in 15 minutes.");
        }

        List<User> matchingUsers = userRepository.findAllByEmailIgnoreCase(normalizedEmail);
        Optional<User> userOpt = resolveBestMatchingUser(matchingUsers, normalizedEmail);

        if (userOpt.isEmpty() || !matchesPasswordSafely(request.getPassword(), userOpt.get())) {
            loginRateLimiter.recordFailedAttempt(rateLimitKey);
            loginRateLimiter.recordFailedAttempt(accountLimitKey);
            throw new BadCredentialsException("Invalid email or password");
        }

        User user = userOpt.get();

        if (!"ACTIVE".equalsIgnoreCase(user.getStatus())) {
            if ("PENDING_APPROVAL".equalsIgnoreCase(user.getStatus())) {
                throw new BadCredentialsException("Your account registration is pending HR approval. Please wait for an HR administrator to verify and activate your account.");
            }
            if ("REJECTED".equalsIgnoreCase(user.getStatus())) {
                throw new BadCredentialsException("Your registration request was not approved. Please contact HR for assistance.");
            }
            throw new BadCredentialsException("User account is inactive or suspended");
        }

        // Reset rate limiter on successful authentication
        loginRateLimiter.reset(rateLimitKey);
        loginRateLimiter.reset(accountLimitKey);

        return buildAuthResponse(user);
    }

    @Transactional
    public AuthResponse refreshToken(RefreshTokenRequest request) {
        var tokenOpt = refreshTokenService.validateRefreshToken(request.getRefreshToken());

        if (tokenOpt.isEmpty()) {
            throw new BadCredentialsException("Invalid or expired refresh token");
        }

        var existingToken = tokenOpt.get();
        User user = existingToken.getUser();

        if (user == null || !"ACTIVE".equalsIgnoreCase(user.getStatus())) {
            throw new BadCredentialsException("User account is inactive or suspended");
        }

        // Rotate: revoke old refresh token and generate a new one
        var rotatedPair = refreshTokenService.rotateRefreshToken(existingToken);

        List<String> roles = extractRoleNames(user);
        List<String> permissions = extractPermissionCodes(user);

        String newAccessToken = jwtService.generateAccessToken(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                roles,
                permissions
        );

        return AuthResponse.builder()
                .accessToken(newAccessToken)
                .refreshToken(rotatedPair.getRawRefreshToken())
                .tokenType("Bearer")
                .expiresIn(accessTokenExpirationMs / 1000)
                .userId(user.getId())
                .email(user.getEmail())
                .fullName(user.getFullName())
                .roles(roles)
                .build();
    }

    @Transactional
    public void logout(RefreshTokenRequest request) {
        if (request != null && request.getRefreshToken() != null && !request.getRefreshToken().isBlank()) {
            refreshTokenService.revokeToken(request.getRefreshToken());
        }
    }

    @Transactional
    public void changePassword(UUID userId, ChangePasswordRequest request, String clientIp) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found"));

        if (!"ACTIVE".equalsIgnoreCase(user.getStatus())) {
            throw new BadCredentialsException("User account is inactive or suspended");
        }

        if (!passwordEncoder.matches(request.getCurrentPassword(), user.getPasswordHash())) {
            throw new BadCredentialsException("Current password is incorrect");
        }

        if (passwordEncoder.matches(request.getNewPassword(), user.getPasswordHash())) {
            throw new IllegalArgumentException("New password must differ from your current password");
        }

        user.setPasswordHash(passwordEncoder.encode(request.getNewPassword()));
        userRepository.save(user);

        // Revoke all existing refresh tokens so compromised sessions cannot persist
        refreshTokenService.revokeAllTokensForUser(user.getId());
        loginRateLimiter.resetForEmail(user.getEmail());

        if (auditLogService != null) {
            auditLogService.log(
                    user.getId(),
                    user.getEmail(),
                    "PASSWORD_CHANGED",
                    "USER",
                    user.getId().toString(),
                    "User rotated account password and revoked prior refresh tokens",
                    clientIp
            );
        }
    }

    private Optional<User> resolveBestMatchingUser(List<User> matches, String normalizedEmail) {
        if (matches == null || matches.isEmpty()) {
            return Optional.empty();
        }
        if (matches.size() == 1) {
            return Optional.of(matches.get(0));
        }
        log.warn("Detected {} legacy duplicate email records matching '{}'; selecting canonical ACTIVE account.", matches.size(), normalizedEmail);
        return matches.stream()
                .filter(u -> "ACTIVE".equalsIgnoreCase(u.getStatus()) && normalizedEmail.equals(u.getEmail()))
                .findFirst()
                .or(() -> matches.stream().filter(u -> "ACTIVE".equalsIgnoreCase(u.getStatus())).findFirst())
                .or(() -> matches.stream().filter(u -> normalizedEmail.equals(u.getEmail())).findFirst())
                .or(() -> Optional.of(matches.get(0)));
    }

    private boolean matchesPasswordSafely(String rawPassword, User user) {
        if (rawPassword == null || user == null || user.getPasswordHash() == null || user.getPasswordHash().isBlank()) {
            return false;
        }
        try {
            return passwordEncoder.matches(rawPassword, user.getPasswordHash());
        } catch (IllegalArgumentException e) {
            log.warn("Stored password hash for user {} is not a valid BCrypt hash; administrator password reset required.", user.getEmail());
            return false;
        }
    }

    private List<String> extractRoleNames(User user) {
        if (user == null || user.getRoles() == null) {
            return Collections.emptyList();
        }
        return user.getRoles().stream()
                .filter(Objects::nonNull)
                .map(Role::getName)
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
    }

    private List<String> extractPermissionCodes(User user) {
        if (user == null || user.getRoles() == null) {
            return Collections.emptyList();
        }
        return user.getRoles().stream()
                .filter(Objects::nonNull)
                .flatMap(r -> r.getPermissions() != null ? r.getPermissions().stream() : java.util.stream.Stream.empty())
                .filter(Objects::nonNull)
                .map(Permission::getPermissionCode)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
    }

    private AuthResponse buildAuthResponse(User user) {
        List<String> roles = extractRoleNames(user);
        List<String> permissions = extractPermissionCodes(user);

        String accessToken = jwtService.generateAccessToken(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                roles,
                permissions
        );

        var tokenPair = refreshTokenService.createRefreshToken(user);

        return AuthResponse.builder()
                .accessToken(accessToken)
                .refreshToken(tokenPair.getRawRefreshToken())
                .tokenType("Bearer")
                .expiresIn(accessTokenExpirationMs / 1000)
                .userId(user.getId())
                .email(user.getEmail())
                .fullName(user.getFullName())
                .roles(roles)
                .build();
    }
}
