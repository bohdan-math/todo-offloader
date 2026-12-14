package com.todooffloader.android

import com.todooffloader.shared.TaskDto
import com.todooffloader.shared.TaskPriority
import com.todooffloader.shared.TaskStatus
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

class ReminderDeduplicatorTest {

    private val deduplicator = ReminderDeduplicator()

    @Test
    fun notifiesWhenScheduledTaskHasNeverBeenNotified() {
        val task = sampleTask(status = TaskStatus.SCHEDULED, scheduleRevision = 1)

        assertTrue(deduplicator.shouldNotify(task, lastNotifiedRevision = null))
    }

    @Test
    fun suppressesDuplicateOrStaleNotificationForSameOrOlderRevision() {
        val task = sampleTask(status = TaskStatus.SCHEDULED, scheduleRevision = 2)

        assertFalse(deduplicator.shouldNotify(task, lastNotifiedRevision = 2))
        assertFalse(deduplicator.shouldNotify(task, lastNotifiedRevision = 3))
    }

    @Test
    fun notifiesWhenTaskIsRescheduledToNewerRevision() {
        val task = sampleTask(status = TaskStatus.SCHEDULED, scheduleRevision = 3)

        assertTrue(deduplicator.shouldNotify(task, lastNotifiedRevision = 2))
    }

    @Test
    fun suppressesNotificationWhenTaskIsNotScheduled() {
        for (status in listOf(
            TaskStatus.IN_PROGRESS,
            TaskStatus.COMPLETED,
            TaskStatus.UNSCHEDULED,
            TaskStatus.CANCELLED
        )) {
            val task = sampleTask(status = status, scheduleRevision = 1)
            assertFalse(deduplicator.shouldNotify(task, lastNotifiedRevision = null))
        }
    }

    private fun sampleTask(status: TaskStatus, scheduleRevision: Int): TaskDto {
        val start = Instant.parse("2026-12-14T10:00:00Z")
        return TaskDto(
            UUID.fromString("11111111-1111-1111-1111-111111111111"),
            "Подзвонити в банк",
            null,
            status,
            TaskPriority.MEDIUM,
            start,
            start.plusSeconds(1800),
            30,
            false,
            scheduleRevision,
            "uk",
            null,
            start
        )
    }
}
