package com.leavemgt.auth.controller;

import com.leavemgt.auth.dto.AuthResponse;
import com.leavemgt.auth.dto.ChangePasswordRequest;
import com.leavemgt.auth.dto.LoginRequest;
import com.leavemgt.auth.dto.RefreshTokenRequest;
import com.leavemgt.auth.dto.RegisterRequest;
import com.leavemgt.auth.service.AuthService;
import com.leavemgt.common.dto.ApiResponse;
import com.leavemgt.identity.entity.User;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    private static final java.util.regex.Pattern IP_PATTERN = java.util.regex.Pattern.compile(
            "^([0-9]{1,3}\\.){3}[0-9]{1,3}$|^([0-9a-fA-F]{0,4}:){1,7}[0-9a-fA-F]{0,4}$"
    );

    @GetMapping("/ping")
    public ResponseEntity<ApiResponse<Map<String, String>>> ping() {
        return ResponseEntity.ok(ApiResponse.success(Map.of("status", "UP"), "Service operational"));
    }

    @GetMapping("/bootstrap-status")
    public ResponseEntity<ApiResponse<Map<String, Boolean>>> bootstrapStatus() {
        boolean requiresInitialAdmin = authService.isInitialSetupRequired();
        return ResponseEntity.ok(ApiResponse.success(
                Map.of("requiresInitialAdmin", requiresInitialAdmin)
        ));
    }

    @PostMapping("/register")
    public ResponseEntity<ApiResponse<Map<String, Object>>> register(
            @Valid @RequestBody RegisterRequest request,
            HttpServletRequest httpRequest) {
        User registeredUser = authService.register(request, getClientIp(httpRequest));
        java.util.List<String> roleNames = registeredUser.getRoles().stream()
                .map(com.leavemgt.identity.entity.Role::getName)
                .toList();

        String message = "ACTIVE".equalsIgnoreCase(registeredUser.getStatus())
                ? "Registration completed successfully."
                : "Registration submitted successfully. Your account is pending HR verification and will be activated once approved by HR.";

        return ResponseEntity.status(org.springframework.http.HttpStatus.CREATED).body(ApiResponse.success(
                Map.of(
                        "id", registeredUser.getId().toString(),
                        "employeeCode", registeredUser.getEmployeeCode(),
                        "email", registeredUser.getEmail(),
                        "status", registeredUser.getStatus(),
                        "roles", roleNames,
                        "assignedRole", roleNames.isEmpty() ? "EMPLOYEE" : roleNames.get(0)
                ),
                message
        ));
    }

    @PostMapping("/login")
    public ResponseEntity<ApiResponse<AuthResponse>> login(@Valid @RequestBody LoginRequest request,
                                                           HttpServletRequest httpRequest) {
        String clientIp = getClientIp(httpRequest);
        AuthResponse response = authService.login(request, clientIp);
        return ResponseEntity.ok(ApiResponse.success(response, "Login successful"));
    }

    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<AuthResponse>> refresh(@Valid @RequestBody RefreshTokenRequest request) {
        AuthResponse response = authService.refreshToken(request);
        return ResponseEntity.ok(ApiResponse.success(response, "Token refreshed successfully"));
    }

    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Void>> logout(@RequestBody(required = false) RefreshTokenRequest request) {
        if (request != null) {
            authService.logout(request);
        }
        return ResponseEntity.ok(ApiResponse.success(null, "Logged out successfully"));
    }

    @PostMapping("/change-password")
    public ResponseEntity<ApiResponse<Void>> changePassword(
            @Valid @RequestBody ChangePasswordRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        if (authentication == null || !(authentication.getPrincipal() instanceof UUID userId)) {
            return ResponseEntity.status(org.springframework.http.HttpStatus.UNAUTHORIZED)
                    .body(ApiResponse.error("Unauthorized"));
        }
        authService.changePassword(userId, request, getClientIp(httpRequest));
        return ResponseEntity.ok(ApiResponse.success(null, "Password changed successfully. Please sign in again on other devices."));
    }

    private String getClientIp(HttpServletRequest request) {
        // Rely on request.getRemoteAddr() which Spring's ForwardedHeaderFilter resolves safely
        // from trusted proxy headers (server.forward-headers-strategy=framework), preventing X-Forwarded-For spoofing.
        String remoteAddr = request != null ? request.getRemoteAddr() : null;
        if (remoteAddr != null && !remoteAddr.isBlank() && remoteAddr.length() <= 45 && IP_PATTERN.matcher(remoteAddr).matches()) {
            return remoteAddr;
        }
        return (remoteAddr != null && !remoteAddr.isBlank() && remoteAddr.length() <= 45) ? remoteAddr : "unknown";
    }
}
