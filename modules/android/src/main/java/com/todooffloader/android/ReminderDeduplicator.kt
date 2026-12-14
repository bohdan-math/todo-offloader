package com.todooffloader.android

import com.todooffloader.shared.TaskDto
import com.todooffloader.shared.TaskStatus

class ReminderDeduplicator {

    fun shouldNotify(task: TaskDto, lastNotifiedRevision: Int?): Boolean {
        if (task.status() != TaskStatus.SCHEDULED) {
            return false
        }
        return lastNotifiedRevision == null || task.scheduleRevision() > lastNotifiedRevision
    }
}
