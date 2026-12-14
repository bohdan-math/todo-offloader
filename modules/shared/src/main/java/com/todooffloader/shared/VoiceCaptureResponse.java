package com.todooffloader.shared;

import java.util.Objects;
import java.util.UUID;

public record VoiceCaptureResponse(
        UUID captureId,
        UUID clientCaptureId,
        CaptureStatus status
) {

    public VoiceCaptureResponse {
        Objects.requireNonNull(captureId, "captureId must not be null");
        Objects.requireNonNull(clientCaptureId, "clientCaptureId must not be null");
        Objects.requireNonNull(status, "status must not be null");
    }
}
