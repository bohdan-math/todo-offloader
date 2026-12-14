package com.todooffloader.shared;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

public record TaskDto(
        UUID id,
        String title,
        String notes,
        TaskStatus status,
        TaskPriority priority,
        Instant scheduledStartAt,
        Instant scheduledEndAt,
        int durationMinutes,
        boolean pinned,
        int scheduleRevision,
        String languageCode,
        String agentNote,
        Instant updatedAt
) {

    public TaskDto {
        Objects.requireNonNull(id, "id must not be null");
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("title must not be blank");
        }
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(priority, "priority must not be null");
        if (durationMinutes <= 0) {
            throw new IllegalArgumentException("durationMinutes must be positive");
        }
        if (scheduleRevision < 1) {
            throw new IllegalArgumentException("scheduleRevision must be >= 1");
        }
        if (languageCode == null || languageCode.isBlank()) {
            throw new IllegalArgumentException("languageCode must not be blank");
        }
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        if (scheduledStartAt != null && scheduledEndAt != null && scheduledEndAt.isBefore(scheduledStartAt)) {
            throw new IllegalArgumentException("scheduledEndAt must not be before scheduledStartAt");
        }
    }
}
