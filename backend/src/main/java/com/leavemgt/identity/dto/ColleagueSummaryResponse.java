package com.leavemgt.identity.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ColleagueSummaryResponse {
    private UUID id;
    private String fullName;
    private String jobTitle;
    private UserProfileResponse.DepartmentDto department;
}
