package com.leavemgt.platform.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NotificationResponse {
    private UUID id;
    private String title;
    private String message;
    private String eventType;
    private String status;
    private String link;
    private boolean read;
    private OffsetDateTime createdAt;
    private OffsetDateTime readAt;
}
