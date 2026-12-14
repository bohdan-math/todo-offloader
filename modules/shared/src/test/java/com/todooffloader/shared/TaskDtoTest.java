package com.todooffloader.shared;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TaskDtoTest {

    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    void utcInstantSerializesAsIso8601ZAndParsesOffsetsToSameUtcInstant() throws Exception {
        var expectedUtc = Instant.parse("2026-12-14T10:15:00Z");
        var task = new TaskDto(
                UUID.fromString("11111111-1111-1111-1111-111111111111"),
                "Test UTC serialization",
                null,
                TaskStatus.SCHEDULED,
                TaskPriority.MEDIUM,
                expectedUtc,
                expectedUtc.plusSeconds(1800),
                30,
                false,
                1,
                "en",
                null,
                expectedUtc
        );

        var tree = mapper.readTree(mapper.writeValueAsString(task));
        assertEquals("2026-12-14T10:15:00Z", tree.get("scheduledStartAt").asText());

        var offsetJson = """
                {
                  "id": "11111111-1111-1111-1111-111111111111",
                  "title": "Test UTC serialization",
                  "notes": null,
                  "status": "SCHEDULED",
                  "priority": "MEDIUM",
                  "scheduledStartAt": "2026-12-14T12:15:00+02:00",
                  "scheduledEndAt": "2026-12-14T12:45:00+02:00",
                  "durationMinutes": 30,
                  "pinned": false,
                  "scheduleRevision": 1,
                  "languageCode": "en",
                  "agentNote": null,
                  "updatedAt": "2026-12-14T12:15:00+02:00"
                }
                """;
        var parsed = mapper.readValue(offsetJson, TaskDto.class);
        assertEquals(expectedUtc, parsed.scheduledStartAt());
        assertEquals(expectedUtc, parsed.updatedAt());
    }

    @Test
    void roundTripsScheduledUkrainianAndUnscheduledEnglishTasks() throws Exception {
        var start = Instant.parse("2026-12-14T14:00:00Z");
        var end = Instant.parse("2026-12-14T14:30:00Z");
        var updatedAt = Instant.parse("2026-12-14T10:20:00Z");

        var scheduledUk = new TaskDto(
                UUID.fromString("22222222-2222-2222-2222-222222222222"),
                "Подзвонити в банк щодо картки",
                "Встигнути до обіду",
                TaskStatus.SCHEDULED,
                TaskPriority.HIGH,
                start,
                end,
                30,
                false,
                2,
                "uk",
                "Перенесено після термінового дзвінка",
                updatedAt
        );
        assertEquals(scheduledUk, mapper.readValue(mapper.writeValueAsString(scheduledUk), TaskDto.class));

        var unscheduledEn = new TaskDto(
                UUID.fromString("33333333-3333-3333-3333-333333333333"),
                "Organize desktop folders",
                null,
                TaskStatus.UNSCHEDULED,
                TaskPriority.LOW,
                null,
                null,
                45,
                false,
                1,
                "en",
                null,
                updatedAt
        );
        var roundTripped = mapper.readValue(mapper.writeValueAsString(unscheduledEn), TaskDto.class);
        assertEquals(unscheduledEn, roundTripped);
        assertNull(roundTripped.scheduledStartAt());
        assertNull(roundTripped.scheduledEndAt());
        assertNull(roundTripped.notes());
        assertNull(roundTripped.agentNote());
    }

    @Test
    void rejectsIllegalDomainStates() {
        var now = Instant.parse("2026-12-14T10:00:00Z");
        var id = UUID.randomUUID();

        assertThrows(NullPointerException.class, () -> new TaskDto(
                null, "Valid", null, TaskStatus.SCHEDULED, TaskPriority.MEDIUM,
                now, now.plusSeconds(600), 10, false, 1, "uk", null, now
        ));
        assertThrows(IllegalArgumentException.class, () -> new TaskDto(
                id, "   ", null, TaskStatus.SCHEDULED, TaskPriority.MEDIUM,
                now, now.plusSeconds(600), 10, false, 1, "uk", null, now
        ));
        assertThrows(IllegalArgumentException.class, () -> new TaskDto(
                id, "Valid", null, TaskStatus.SCHEDULED, TaskPriority.MEDIUM,
                now, now.plusSeconds(600), 10, false, 1, "  ", null, now
        ));
        assertThrows(IllegalArgumentException.class, () -> new TaskDto(
                id, "Valid", null, TaskStatus.SCHEDULED, TaskPriority.MEDIUM,
                now, now.plusSeconds(600), 0, false, 1, "uk", null, now
        ));
        assertThrows(IllegalArgumentException.class, () -> new TaskDto(
                id, "Valid", null, TaskStatus.SCHEDULED, TaskPriority.MEDIUM,
                now, now.plusSeconds(600), 10, false, 0, "uk", null, now
        ));
        assertThrows(IllegalArgumentException.class, () -> new TaskDto(
                id, "Valid", null, TaskStatus.SCHEDULED, TaskPriority.MEDIUM,
                now, now.minusSeconds(60), 10, false, 1, "uk", null, now
        ));
        assertThrows(NullPointerException.class, () -> new TaskDto(
                id, "Valid", null, null, TaskPriority.MEDIUM,
                now, now.plusSeconds(600), 10, false, 1, "uk", null, now
        ));
        assertThrows(NullPointerException.class, () -> new TaskDto(
                id, "Valid", null, TaskStatus.SCHEDULED, null,
                now, now.plusSeconds(600), 10, false, 1, "uk", null, now
        ));
        assertThrows(NullPointerException.class, () -> new TaskDto(
                id, "Valid", null, TaskStatus.SCHEDULED, TaskPriority.MEDIUM,
                now, now.plusSeconds(600), 10, false, 1, "uk", null, null
        ));
    }
}
