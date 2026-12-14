package com.todooffloader.shared;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VoiceCaptureResponseTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void roundTripsWithCaptureStatusWireName() throws Exception {
        var response = new VoiceCaptureResponse(
                UUID.fromString("44444444-4444-4444-4444-444444444444"),
                UUID.fromString("55555555-5555-5555-5555-555555555555"),
                CaptureStatus.ACCEPTED
        );

        var json = mapper.writeValueAsString(response);
        var tree = mapper.readTree(json);
        assertEquals("ACCEPTED", tree.get("status").asText());
        assertEquals(response, mapper.readValue(json, VoiceCaptureResponse.class));
    }

    @Test
    void rejectsNullRequiredFields() {
        var captureId = UUID.randomUUID();
        var clientCaptureId = UUID.randomUUID();

        assertThrows(NullPointerException.class, () -> new VoiceCaptureResponse(null, clientCaptureId, CaptureStatus.ACCEPTED));
        assertThrows(NullPointerException.class, () -> new VoiceCaptureResponse(captureId, null, CaptureStatus.ACCEPTED));
        assertThrows(NullPointerException.class, () -> new VoiceCaptureResponse(captureId, clientCaptureId, null));
    }
}
