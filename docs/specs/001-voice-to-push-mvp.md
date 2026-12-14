# Spec 001: Voice-to-Push Autonomous Scheduling MVP

- **Status:** `APPROVED`
- **Project:** `todo-offloader` (Android app display name: **Offloader**)
- **Modules Touched:** `:shared`, `:backend`, `:android`

---

## 1. Goal & Core User Loop
Deliver the leanest end-to-end vertical slice of **Offloader**:
1. The user triggers 1-tap voice recording (from the Compose app, Home Screen Glance widget, or Quick Settings `TileService`), dictates a chaotic voice note in **Ukrainian** or **English**, and locks the phone.
2. `:android` records compressed `.m4a` audio via a `ForegroundService`, stores it in a local Room outbox, and uploads it via `WorkManager`.
3. `POST /api/v1/captures/voice` accepts the audio idempotently (`clientCaptureId`), passes the audio bytes in-memory into a Spring background async task, and immediately returns `202 Accepted` (without persisting raw audio on disk, S3, or in the DB across restarts).
4. The background async task sends the audio directly to Gemini (via Spring AI multimodal input — no standalone STT service), extracts tasks, checks existing tasks/rules via `@Tool` calls, assigns non-overlapping slots, schedules delayed push reminders (`TASK_REMINDER`) in **JobRunr** (`reminderLeadMinutes` before start), and sends a `SCHEDULE_UPDATED` data-only FCM ping so `:android` refreshes its schedule and local fallback alarms.
5. Before a task starts, JobRunr dispatches a `TASK_REMINDER` **data-only FCM** push. `:android` renders an interactive notification with `[Started]`, `[+30m]`, and `[Reschedule]` handled in the background via `BroadcastReceiver` + `WorkManager` without opening the app.

---

## 2. Scope: In-Scope vs Explicitly Out-of-Scope

### In-Scope (MVP)
- Single-user Bearer token auth over HTTPS (plus unauthenticated health endpoint).
- Android 1-tap voice capture (Compose UI, Glance widget, `TileService`) with Room offline outbox and `WorkManager` upload.
- Minimal Compose UI: today/upcoming timeline, capture sync status, and settings (server URL, token, working/quiet hours, buffer, reminder lead time).
- Async voice ingestion (`202 Accepted` + Spring in-memory background async task) using Spring AI Gemini multimodal input, `@Tool` functions, Structured Outputs, and deterministic Java non-overlap/immutability guards.
- PostgreSQL + Flyway schema, JobRunr persistent scheduling (used exclusively for delayed `TASK_REMINDER` notifications), and data-only FCM dispatch.
- Background notification actions (`[Started]`, `[+30m]`, `[Reschedule]`) + `AlarmManager` fallback deduplicated by `(taskId, scheduleRevision)`.
- Full Ukrainian (`uk`) and English (`en`) runtime support and localized Android UI/notifications.

### Explicitly Out-of-Scope (Deferred)
- **Google Calendar 2-way sync** — *Deferred to Spec 002.* Requires OAuth2 lifecycle, external event ownership/conflict semantics, and webhooks; deferring lets us validate the core voice-to-rebalance loop first.
- **Multi-user / OAuth accounts / public multi-tenancy** — Single personal user only.
- **Recurring tasks / RRULE engine** — Single-instance tasks only.
- **Permanent raw audio archival** — Discard audio once Gemini ingestion completes.
- **Manual drag-and-drop calendar editor, subtasks, iOS, or web client.**

---

## 3. `:shared` Contracts (`com.todooffloader.shared`)
Pure JVM module compiled to **Java 21** with zero Spring, Android, DB, or Firebase dependencies.

### 3.1 Enums
- `TaskStatus`: `SCHEDULED`, `IN_PROGRESS`, `COMPLETED`, `UNSCHEDULED`, `CANCELLED`
- `TaskPriority`: `LOW`, `MEDIUM`, `HIGH`, `URGENT`
- `TaskActionType`: `STARTED`, `SNOOZE_30M`, `RESCHEDULE`
- `CaptureStatus`: `ACCEPTED`, `COMPLETED`, `NO_TASKS_DETECTED`, `FAILED`
- `FcmMessageType`: `TASK_REMINDER`, `SCHEDULE_UPDATED`

### 3.2 DTOs
- `TaskDto(UUID id, String title, String notes, TaskStatus status, TaskPriority priority, Instant scheduledStartAt, Instant scheduledEndAt, int durationMinutes, boolean pinned, int scheduleRevision, String languageCode, String agentNote, Instant updatedAt)`
- `VoiceCaptureResponse(UUID captureId, UUID clientCaptureId, CaptureStatus status)`
- `TaskActionRequest(UUID actionId, TaskActionType action, Instant triggeredAt)`
- `TaskActionResponse(UUID actionId, UUID taskId, TaskActionType action, TaskDto updatedTask, List<TaskDto> rebalancedTasks, String summaryMessage)`
- `RegisterDeviceRequest(String fcmToken, String appVersion, String locale)`
- `SchedulingProfileDto(String timezone, String workStartLocal, String workEndLocal, String quietStartLocal, String quietEndLocal, int defaultBufferMinutes, int reminderLeadMinutes, String preferredLanguage)`
- `UpcomingTasksResponse(Instant generatedAt, List<TaskDto> tasks)`
- `ApiErrorResponse(String code, String message, Instant timestamp, boolean retryable)`

### 3.3 FCM Payload Keys (`FcmPayloadKeys`)
All FCM payloads are data-only string key-value maps:
- `TYPE` (`"type"` — `FcmMessageType`)
- `TASK_ID` (`"taskId"`)
- `TITLE` (`"title"`)
- `SCHEDULED_START_AT` (`"scheduledStartAt"` — UTC ISO-8601)
- `SCHEDULED_END_AT` (`"scheduledEndAt"` — UTC ISO-8601)
- `PRIORITY` (`"priority"`)
- `SCHEDULE_REVISION` (`"scheduleRevision"`)
- `LANGUAGE_CODE` (`"languageCode"` — `"uk"` | `"en"`)
- `AGENT_NOTE` (`"agentNote"`)

### 3.4 REST Endpoints
All `/api/v1/**` endpoints require `Authorization: Bearer <token>`.

| Method & Path | Purpose | Idempotency & Behavior |
| :--- | :--- | :--- |
| `POST /api/v1/captures/voice` | Upload `.m4a` audio + metadata (`clientCaptureId`, `capturedAt`, `timezone`) | Idempotent via `clientCaptureId`; persists capture metadata, launches in-memory Spring async processing, returns `202 Accepted` (`VoiceCaptureResponse`). |
| `GET /api/v1/tasks/upcoming?from=&to=` | Fetch active tasks (`SCHEDULED`, `IN_PROGRESS`, `UNSCHEDULED`) in window | Used by Compose UI & `AlarmManager` fallback sync after `SCHEDULE_UPDATED`. |
| `POST /api/v1/tasks/{taskId}/actions` | Execute `[Started]`, `[+30m]`, or `[Reschedule]` | Idempotent via `actionId`; returns `TaskActionResponse`. |
| `PUT /api/v1/device` | Upsert active FCM token (`RegisterDeviceRequest`) | Keeps active device token synchronized. |
| `GET /api/v1/profile` | Read single-user scheduling rules | Returns `SchedulingProfileDto`. |
| `PUT /api/v1/profile` | Update timezone, working/quiet hours, buffer, reminder lead time | Returns updated `SchedulingProfileDto`. |

---

## 4. PostgreSQL Schema (Flyway)
JobRunr manages its own internal tables in the same PostgreSQL database.

1. **`user_scheduling_profile`** (single-row profile)
   - `id` (PK), `timezone` (default `'Europe/Kyiv'`), `work_start_local` (`09:00`), `work_end_local` (`19:00`), `quiet_start_local` (`22:30`), `quiet_end_local` (`07:30`), `default_buffer_minutes` (`10`), `reminder_lead_minutes` (`15`), `preferred_language` (`'uk'`), `updated_at` (`TIMESTAMPTZ`).

2. **`user_device`**
   - `id` (UUID PK), `fcm_token` (`UNIQUE`), `app_version`, `locale`, `active` (`BOOLEAN`), `updated_at` (`TIMESTAMPTZ`).

3. **`voice_captures`**
   - `id` (UUID PK), `client_capture_id` (UUID `UNIQUE`), `captured_at` (`TIMESTAMPTZ`), `captured_timezone`, `audio_mime_type`, `audio_size_bytes`, `status` (`CaptureStatus`), `summary_message`, `created_at` (`TIMESTAMPTZ`).

4. **`tasks`**
   - `id` (UUID PK), `source_capture_id` (FK -> `voice_captures.id`), `title`, `notes`, `status` (`TaskStatus`), `priority` (`TaskPriority`), `scheduled_start_at` (`TIMESTAMPTZ`), `scheduled_end_at` (`TIMESTAMPTZ`), `duration_minutes`, `pinned` (`BOOLEAN`), `schedule_revision` (`INT`), `scheduled_push_job_id` (UUID), `language_code`, `agent_note`, `created_at` (`TIMESTAMPTZ`), `updated_at` (`TIMESTAMPTZ`).
   - Query access paths: active tasks by `(status, scheduled_start_at)` and capture lookup by `source_capture_id`.

5. **`task_action_log`**
   - `id` (UUID PK), `action_id` (UUID `UNIQUE`), `task_id` (FK -> `tasks.id`), `action_type` (`TaskActionType`), `triggered_at` (`TIMESTAMPTZ`), `summary_message`, `created_at` (`TIMESTAMPTZ`).

---

## 5. Backend AI Agent (`@Tool` Functions & Scheduling Flow)

### 5.1 Transaction & Scheduling Invariants
- **No Long DB Transactions:** Never hold an open database transaction during Gemini network calls. Read current schedule and rules -> invoke Gemini -> validate and persist updates in short transactions.
- **Keep MVP Scheduling Simple:** Support basic slot placement and straightforward displacement of lower-priority flexible tasks; do not build a custom slot-swapping solver for MVP.
- **Direct Multimodal Ingestion:** Inside the Spring background async task, pass the in-memory `.m4a` audio bytes directly to Gemini alongside the current clock, user `ZoneId`, and scheduling profile (never persist raw audio to disk, S3, or `BYTEA`). Gemini returns a Structured Output (`PlannerResultDto`: `summaryMessage`, `detectedLanguage`, `tasksDetectedCount`, `planningNotes`).

### 5.2 `@Tool` Contracts
1. `getScheduleWindow(fromIso, toIso)` — Returns active `SCHEDULED` and `IN_PROGRESS` tasks (including `pinned`, `priority`, local start/end) in the requested window.
2. `getSchedulingRules()` — Returns working hours, quiet hours, `defaultBufferMinutes`, `reminderLeadMinutes`, and `timezone`.
3. `createScheduledTask(title, notes, priority, startLocalIso, durationMinutes, languageCode, pinned)` — Resolves local time via user `ZoneId` to UTC, rejects quiet-hours violations (unless explicitly urgent/requested) and overlaps + buffer against active tasks, returning colliding tasks on conflict.
4. `rescheduleTask(taskId, newStartLocalIso, newDurationMinutes, reason)` — Refuses to move `pinned = true` or `IN_PROGRESS` tasks; validates non-overlap + buffer, increments `schedule_revision`, and records `agent_note`.
5. `markTaskUnscheduled(taskId, reason)` — Moves a flexible task to `UNSCHEDULED` when no valid slot fits in the planning horizon.

### 5.3 Post-Planning & Notification Actions
- **Async Capture Completion:** Re-verify zero overlapping `SCHEDULED`/`IN_PROGRESS` intervals in DB; cancel prior `scheduled_push_job_id` and enqueue a new JobRunr `TASK_REMINDER` job at `scheduledStartAt - reminderLeadMinutes` for every created/modified task; release in-memory audio bytes; send `SCHEDULE_UPDATED` data-only FCM.
- **`[Started]`:** Deterministic (no LLM). Sets `status = IN_PROGRESS`, cancels `scheduled_push_job_id`, logs `actionId`.
- **`[+30m]` (Hybrid):** Shifts task by +30 min. If free + buffer and outside quiet hours, updates deterministically without Gemini; if colliding, invokes AI rebalance around the shifted slot.
- **`[Reschedule]`:** Invokes AI rebalance to re-slot the task and displace lower-priority flexible tasks if needed.

---

## 6. Key Edge Cases & Mitigations
1. **Offline Capture & Async Retry Idempotency:** `:android` queues `.m4a` captures in Room and retries uploads via `WorkManager` with the same `clientCaptureId`. Duplicate `POST /api/v1/captures/voice` requests return `202 Accepted` with the existing capture status without launching duplicate async/Gemini work.
2. **Overlapping Slots & Planning Failures:** `@Tool` methods and post-planning DB checks reject overlaps and `pinned`/`IN_PROGRESS` moves. If Gemini cannot resolve conflicts or fails, mark the capture `FAILED` without corrupting existing tasks and notify via `SCHEDULE_UPDATED`/status.
3. **Missed/Delayed FCM & Stale Reminders:** `:android` maintains local `AlarmManager` fallback alarms keyed by `(taskId, scheduleRevision)` and deduplicates FCM vs alarm triggers in Room so each revision notifies at most once.
4. **Background Action Safety:** Notification action taps route to an internal non-exported `BroadcastReceiver` that dismisses the notification and hands off work asynchronously to `WorkManager` with a generated `actionId`, without launching an Activity or blocking the main thread.
5. **Single-User Security:** `/api/v1/**` enforces constant-time Bearer token validation over HTTPS. `:android` stores credentials in secure on-device storage without hardcoding.
6. **Silent / Unintelligible Audio:** When `tasksDetectedCount = 0`, `:backend` marks the capture `NO_TASKS_DETECTED`, creates zero tasks, and avoids hallucinated scheduling.
7. **Backend Restart / Late JobRunr Firing:** JobRunr persists delayed `TASK_REMINDER` jobs in PostgreSQL across restarts (whereas in-flight in-memory audio captures are not persisted across restarts). A reminder job skips sending if the task is no longer `SCHEDULED` or its scheduled window has already passed.

---

## 7. Acceptance Criteria
1. Tapping the Quick Settings `TileService` or Glance widget while offline records `.m4a`, queues it in Room, and uploads automatically once connectivity returns without opening the main UI.
2. `POST /api/v1/captures/voice` returns `202 Accepted` immediately; retrying with the same `clientCaptureId` is idempotent (zero duplicate async/Gemini executions), and completion delivers a `SCHEDULE_UPDATED` data-only FCM push.
3. A chaotic Ukrainian or English voice note containing 2+ tasks and a self-correction produces non-overlapping `SCHEDULED` tasks in PostgreSQL with active JobRunr reminder jobs.
4. No two active `SCHEDULED`/`IN_PROGRESS` tasks ever overlap, and no `pinned` or `IN_PROGRESS` task is ever moved by AI rebalancing.
5. JobRunr sends a `TASK_REMINDER` data-only FCM push before start; `:android` renders a notification with `[Started]`, `[+30m]`, and `[Reschedule]`.
6. Tapping `[Started]` or `[Reschedule]` executes via `WorkManager` in the background without launching an Activity, updates PostgreSQL, cancels stale JobRunr jobs, and schedules a replacement reminder when rescheduled.
7. If FCM is blocked/delayed, `:android`'s `AlarmManager` fallback fires once for `(taskId, scheduleRevision)` and deduplicates any late FCM push for the same revision.
8. `./gradlew :shared:check :backend:check :android:assembleDebug :android:testDebugUnitTest` passes, and `./gradlew :backend:evalTest` achieves >= 90% pass rate on `planner-cases.json`.

---

## 8. Starter AI Planner Eval Scenarios (`backend/src/test/resources/evals/planner-cases.json`)
`./gradlew :backend:evalTest` runs JUnit 5 `@Tag("eval")` tests against live Gemini using `planner-cases.json` (excluded from standard `./gradlew :backend:test`).

### Schema Sketch
```json
{
  "id": "uk-chaotic-multi-task-extraction",
  "language": "uk",
  "nowLocal": "2026-12-14T10:15:00",
  "existingTasks": [],
  "input": { "type": "transcript", "text": "..." },
  "assertions": {
    "minTasksCreated": 2,
    "mustNotOverlap": true,
    "mustRespectQuietHours": true,
    "mustPreservePinned": true
  }
}
```

### 5 Starter Scenarios
1. **`uk-chaotic-multi-task-extraction` (Ukrainian — self-correction & multi-task split):**
   - *Utterance (`now = 10:15`):* `"Еее, блін, треба сьогодні подзвонити в банк щодо картки десь на 20 хвилин... ні, краще до обіду встигнути. І ще ввечері після роботи заїхати купити корм коту, хвилин 30, і підготувати презентацію на завтрашній синк, десь годину."`
   - *Expected Behavior:* Extracts 3 Ukrainian tasks (`Call bank`, `Prepare presentation`, `Buy cat food`), schedules the bank call before lunch and cat food after work hours (`>= 19:00` respecting quiet hours), respects buffer, zero overlaps.
2. **`en-urgent-conflict-rebalance` (English — urgent task displacing `LOW` priority):**
   - *Existing Schedule:* `14:00–15:00` `LOW` `"Organize desktop folders"`; `15:15–16:00` `HIGH` (`pinned=true`) `"Dentist appointment"`.
   - *Utterance (`now = 13:30`):* `"Urgent! Production API latency spiked, I need an hour right at 2 PM to debug the gateway logs."`
   - *Expected Behavior:* Creates `URGENT` `"Debug gateway logs"` at `14:00–15:00`, reschedules `"Organize desktop folders"` after `16:10` (or next free slot), and leaves `pinned` `"Dentist appointment"` untouched at `15:15–16:00`.
3. **`uk-en-code-switch-reschedule` (Bilingual — `[Reschedule]` domino rebalance):**
   - *Existing Schedule:* `11:00–12:00` `HIGH` `"Код-рев'ю PR по авторизації"`; `12:15–12:45` `LOW` `"Замовити каву"`; `13:00–14:00` `MEDIUM` `"Write Q4 release notes"`.
   - *Trigger (`now = 10:50`):* User taps `[Reschedule]` on `"Код-рев'ю PR по авторизації"`.
   - *Expected Behavior:* Moves `"Код-рев'ю PR по авторизації"` forward (e.g., displacing `"Замовити каву"`), keeps all tasks non-overlapping with buffer, increments `scheduleRevision`, preserves original task languages.
4. **`en-quiet-hours-overflow` (English — late-night quiet hours boundary):**
   - *Existing Schedule:* `21:30–22:15` `MEDIUM` `"Review PR feedback"`. Quiet hours: `22:30–07:30`, work starts `09:00`.
   - *Utterance (`now = 21:00`):* `"Remind me to draft the architecture RFC tonight, it'll take 90 minutes."`
   - *Expected Behavior:* Recognizes 90 min cannot fit before `22:30` quiet hours, schedules the RFC draft into the next morning's free working slot (`>= 09:00` next day) instead of violating quiet hours.
5. **`uk-pinned-time-correction` (Ukrainian — explicit fixed time pinning & displacement):**
   - *Existing Schedule:* `16:00–17:00` `MEDIUM` `"Почитати доку по Spring AI"`.
   - *Utterance (`now = 12:00`):* `"Запиши дзвінок з дизайнером на п'яту... ой, ні, перенесли на четверту годину рівно, на сорок хвилин, це залізно."`
   - *Expected Behavior:* Interprets self-correction (`16:00`, 40 min, `pinned = true`), slots `"Дзвінок з дизайнером"` at `16:00–16:40` with `pinned = true`, and moves `"Почитати доку по Spring AI"` to `16:50–17:50` (with buffer).
