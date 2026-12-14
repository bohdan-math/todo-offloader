# AGENTS.md — Project Constitution (`todo-offloader`)

## 1. Project Overview
- **Repository:** `todo-offloader` (Android app display name: **TODO-Offloader**).
- **Goal:** Frictionless, personal, single-user Android-only AI task offloader and autonomous scheduler.
- **Core Loop:** 1-tap voice capture (app / Quick Settings `TileService` / Glance widget) -> direct multimodal LLM audio ingestion -> conflict-aware scheduling & rebalancing -> data-only FCM push 10–15 minutes pre-start -> background interactive notification actions (`[Started]`, `[+30m]`, `[Reschedule]`).

## 2. Language Policy (STRICT)
1. **Chat Communication:** Always reply to the user in **Ukrainian** (summaries, explanations, status updates, and review questions).
2. **Repository Artifacts:** Write `AGENTS.md`, `.agents/skills/*/SKILL.md`, `docs/specs/*.md`, source code, tests, comments, and commit messages in **English**.
3. **Product Runtime Content:** Support both **Ukrainian (`uk`)** and **English (`en`)** voice notes, task titles, agent notes, and push notifications. Preserve the language of the user's utterance per task (or dominant language when code-switching).

## 3. Architecture & Hard Module Boundaries
Gradle multi-module monorepo using **Kotlin DSL**:

| Module | Tech Stack | Responsibility |
| :--- | :--- | :--- |
| `:shared` | Pure JVM library (Java 21) | Shared API DTOs, enums, and FCM payload key constants (`com.todooffloader.shared`). Zero Spring, Android, DB, or Firebase dependencies. |
| `:backend` | Java 21+, Spring Boot 3.x, Spring AI (Gemini multimodal + `@Tool` + Structured Outputs), PostgreSQL 16+ + Flyway, JobRunr (PostgreSQL-backed), Firebase Admin SDK | Audio ingestion, AI planning/rebalancing, deterministic non-overlap enforcement, persistent push scheduling, data-only FCM dispatch. |
| `:android` | Native Android (Kotlin), Jetpack Compose, Jetpack Glance, `TileService`, `ForegroundService` + `WorkManager`, Room, FCM (`FirebaseMessagingService` + `BroadcastReceiver` + `AlarmManager` fallback) | Thin UI & background capture/notification client. Offline-resilient `.m4a` queue and zero-UI-launch notification actions. |

### Hard Boundaries
- **Thin-Client Rule:** `:android` MUST contain **zero** LLM SDKs, **zero** prompt strings, and **zero** scheduling/rebalancing logic. All intelligence lives in `:backend`.
- **Dependency Direction:** `:backend -> :shared` and `:android -> :shared` only. Never depend across `:backend` and `:android`.

## 4. Coding & Design Conventions
- **Time Handling:** Store and transmit all instants in **UTC** (`TIMESTAMPTZ` in PostgreSQL, ISO-8601 `Instant` in `:shared`). Store the user's IANA `ZoneId` in `user_scheduling_profile` and resolve local wall-clock slots exclusively on `:backend`.
- **Database Migrations:** Flyway versioned migrations are strictly immutable once applied. Never edit an existing migration.
- **Push Notifications:** Always send **data-only** FCM messages (never include a top-level FCM `notification` block) so `:android` owns rendering, channel priority, localization, and action buttons consistently in foreground and background.
- **JobRunr Lifecycle:** Always cancel any prior scheduled reminder job before replacing a reminder or moving a task out of `SCHEDULED`.
- **Java Local Variables (`var`):** Prefer `var` for local variables instead of repeating the explicit type name wherever Java type inference allows it.

## 5. Hard Prohibitions
- **No Secrets in Git:** Never commit API keys, Gemini credentials, Firebase service account JSON, real `google-services.json`, Bearer tokens, or DB passwords. Use environment variables / gitignored `local.properties` and document placeholders in `.env.example`.
- **No Contract Drift:** Never duplicate DTOs, enums, or FCM payload keys across `:backend` and `:android`. Every shared contract belongs in `:shared`.
- **No Unverified Completions:** Never report a task or step complete without running the required Gradle verification commands after your final edit and observing them pass.
- **No Coding Without an Approved Spec:** Never write or modify application code for a new feature or contract change without an approved specification in `docs/specs/`.

## 6. Spec-Driven Workflow & Compound Engineering
1. **Spec (`spec-architect`):** Draft `docs/specs/NNN-kebab-title.md` -> stop and get user approval in Ukrainian.
2. **Implement (`backend-developer` / `frontend-developer`):** Implement `:shared` contracts first, then `:backend` and `:android` against the approved spec.
3. **Audit (`code-auditor`):** Run an independent read-only review of `git diff` against `AGENTS.md` and the active spec.
4. **Verify:** Run all required Gradle verification gates (and `./gradlew :backend:evalTest` if prompts, tools, or scheduling changed).
5. **Compound Engineering Rule:** Whenever an agent repeats a mistake, hits a non-obvious build/runtime pitfall, or receives a user correction, it MUST update `AGENTS.md` or the relevant `.agents/skills/*/SKILL.md` so the lesson persists. Every scheduling bug fixed MUST also add a regression case to `backend/src/test/resources/evals/planner-cases.json`.

## 7. Verification Commands
*(Use `./gradlew` on POSIX/Git Bash or `.\gradlew.bat` on Windows PowerShell.)*
- **Shared contracts:** `./gradlew :shared:check`
- **Backend standard tests (excludes `@Tag("eval")`):** `./gradlew :backend:test` and `./gradlew :backend:check`
- **Backend AI Planner Evals (runs `@Tag("eval")` only, target >= 90% pass):** `./gradlew :backend:evalTest`
- **Android build & unit tests:** `./gradlew :android:assembleDebug :android:testDebugUnitTest`
- **Full non-eval verification:** `./gradlew :shared:check :backend:check :android:assembleDebug :android:testDebugUnitTest`

## 8. Agent Skills Index
| Skill | Path | Primary Ownership |
| :--- | :--- | :--- |
| `spec-architect` | `.agents/skills/spec-architect/SKILL.md` | Feature specs under `docs/specs/`, `:shared` contract design, approval gate |
| `backend-developer` | `.agents/skills/backend-developer/SKILL.md` | `:shared`, `:backend`, Spring AI tools, Flyway, JobRunr, FCM, AI Planner Evals |
| `frontend-developer` | `.agents/skills/frontend-developer/SKILL.md` | `:android` UI, Glance widget, `TileService`, `WorkManager`, FCM/alarms |
| `code-auditor` | `.agents/skills/code-auditor/SKILL.md` | Read-only `git diff` audit for security, contract drift, and spec fidelity |

## Engineering Principles

Follow the sequence for every change: **First Make it Work → Then Make it Right → Follow Practice**.

### Core Discipline
- **Smallest viable edit:** One decision lives in one place. Ship the smallest change that solves the problem, and subtract complexity before adding anything.
- **Data shape & domain first:** Model the domain so illegal states are impossible (Java `record` / `sealed interface`, Kotlin `sealed class`). Validate and parse outside data once at the boundary; keep core business logic in pure functions and trust validated types inside. Do not silence the compiler.
- **Idempotency by default:** Operations (especially audio upload retries via `WorkManager` and notification action clicks) must end in the same state if executed twice or retried after a crash.
- **No blind patching (Attack the Premise):** If two fixes sharing the same assumption fail the same verification gate, stop. State the underlying premise in one sentence, challenge it, and fix the root cause instead of adding defensive guards that only hide crashes.
- **No unnecessary abstractions:** If code is already clear and local, leave it. Do not introduce single-implementation interfaces or extra mapping layers beyond module boundaries.

### Testing & Delivery
- **TDD for domain logic:** Write a failing test first, verify it fails for the expected reason, then write the smallest change to pass. If an honest test is impractical, do not write a fake one.
- **Test behavior, not implementation:** Call code the way its consumer does and assert observable outcomes. If a test would still pass when the underlying functions returned nothing, delete it.
- **One class, one test class:** Default to a 1:1 mapping (`Foo` -> `FooTest`) instead of grouping unrelated classes into a single omnibus test class; only deviate when an explicit exception is warranted.
- **Verifiable units & clean context:** Sequence work into small, checkable increments. Keep the main thread focused and summarize bulk tool outputs.
- **Git & reporting:** Deliver work in small, verifiable portions on dedicated branches off `main` (`feature/...`, `fix/...`, `chore/...`, `doc/...`, `refactor/...`, `test/...`). Never commit or push directly to `main`; always ask for explicit user confirmation before running `git commit` or `git push` (present the summary, diff, and verification results first). Open a Pull Request into `main` stating *why*, *what changed*, and *how it was verified*. End every task with a brief summary: changes made, key decisions, and exact Gradle commands passed.
