package com.leavemgt.identity.dto;

import com.leavemgt.common.validation.StrongPassword;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CreateUserRequest {

    @NotBlank(message = "First name is required")
    @Size(max = 100)
    private String firstName;

    @NotBlank(message = "Last name is required")
    @Size(max = 100)
    private String lastName;

    @NotBlank(message = "Email is required")
    @Email(message = "Invalid email format")
    private String email;

    @NotBlank(message = "Password is required")
    @StrongPassword
    private String password;

    private String employeeCode;
    private UUID departmentId;
    private String jobTitle;
    private String phone;
    private String gender;

    @NotBlank(message = "Role name is required (e.g. LINE_MANAGER, HR_ADMIN, SUPPORT_AGENT, EMPLOYEE)")
    private String roleName;

    private UUID managerId; // Optional manager assignment in reporting_hierarchy

    private List<UUID> queueIds; // Optional support queue assignments when creating a SUPPORT_AGENT
}
