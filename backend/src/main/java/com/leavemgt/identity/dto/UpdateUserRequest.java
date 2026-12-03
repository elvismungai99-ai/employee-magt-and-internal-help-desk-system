package com.leavemgt.identity.dto;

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
public class UpdateUserRequest {

    @Size(max = 100)
    private String firstName;

    @Size(max = 100)
    private String lastName;

    @Size(max = 100)
    private String jobTitle;

    @Size(max = 50)
    private String phone;

    @Size(max = 20)
    private String gender;

    private UUID departmentId;

    private Boolean clearDepartment;

    private String roleName;

    private List<String> roleNames;
}
