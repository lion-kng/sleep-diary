package com.sleepdiary.app.export

import com.sleepdiary.app.domain.CaptureRecord
import com.sleepdiary.app.domain.NightData
import java.time.LocalDate

/**
 * Synthetic M1 golden data, mirroring the valid revalidated v1.0 §6.2 example. No real health
 * record is used. revision=3: confirm/create=1, morning fill=2, 14:00 C fill=3.
 */
object GoldenSample {
    val diaryStartDate: LocalDate = LocalDate.of(2026, 12, 19)

    fun envelope(): NightEnvelope {
        val session = "3f5a7c2e-1b4d-4e6f-9a8b-7c1d2e3f4a5b"
        val data = NightData(
            entryNo = 5,
            wakeDate = "2026-12-23",
            phase = "baseline",
            morningRequirement = "must",
            latestOutOfBed = "08:15",
            plannedAttemptTime = "23:50",
            firstSleepyTime = "00:10",
            postponeReason = "busy_but_sleepy",
            postponeDetail = "刷手机、回消息",
            workStopTime = "23:40",
            phoneStopTime = "00:55",
            bedTime = "00:50",
            attemptStartTime = "01:00",
            sleepLatencyMin = 25,
            nightAwakeMin = 15,
            restless = "none",
            finalWakeTime = "08:12",
            finalWakeReason = "alarm",
            finalWakeReasonOther = null,
            wantSleepMore = "yes",
            leaveBedTime = "08:15",
            morningResleepMin = 0,
            sleepiness0To10 = 7,
            kneePain = "mild",
            medChange = null,
            lastNightStatus = "as_usual",
            lastNightDetail = null,
            caseA = "yes",
            caseB = "no",
            caffeineLastTime = "14:30",
            daylightFirstTime = "08:40",
            notes = null,
        )
        val captures = listOf(
            CaptureRecord(
                id = "a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d",
                sessionId = session,
                kind = "attempt_started",
                occurredAt = "2026-12-23T01:00:00.120+08:00",
                occurredEpochMs = 1797958800120,
                offsetMinutes = 480,
                zoneId = "Asia/Shanghai",
                localWall = "2026-12-23T01:00:00.120",
                recordedAt = "2026-12-23T01:00:04+08:00",
                refCaptureId = null,
            ),
            CaptureRecord(
                id = "b2c3d4e5-f6a7-4b8c-9d0e-1f2a3b4c5d6e",
                sessionId = session,
                kind = "wake_marked",
                occurredAt = "2026-12-23T02:00:00+08:00",
                occurredEpochMs = 1797962400000,
                offsetMinutes = 480,
                zoneId = "Asia/Shanghai",
                localWall = "2026-12-23T02:00:00",
                recordedAt = "2026-12-23T02:00:03+08:00",
                refCaptureId = null,
            ),
            CaptureRecord(
                id = "c3d4e5f6-a7b8-4c9d-8e0f-2a3b4c5d6e7f",
                sessionId = session,
                kind = "wake_reverted",
                occurredAt = "2026-12-23T02:03:00+08:00",
                occurredEpochMs = 1797962580000,
                offsetMinutes = 480,
                zoneId = "Asia/Shanghai",
                localWall = "2026-12-23T02:03:00",
                recordedAt = "2026-12-23T02:03:02+08:00",
                refCaptureId = "b2c3d4e5-f6a7-4b8c-9d0e-1f2a3b4c5d6e",
            ),
            CaptureRecord(
                id = "d4e5f6a7-b8c9-4d0e-9f1a-3b4c5d6e7f80",
                sessionId = session,
                kind = "wake_marked",
                occurredAt = "2026-12-23T08:12:10+08:00",
                occurredEpochMs = 1797984730000,
                offsetMinutes = 480,
                zoneId = "Asia/Shanghai",
                localWall = "2026-12-23T08:12:10",
                recordedAt = "2026-12-23T08:12:12+08:00",
                refCaptureId = null,
            ),
            CaptureRecord(
                id = "e5f6a7b8-c9d0-4e1f-8a2b-4c5d6e7f8091",
                sessionId = session,
                kind = "wake_confirmed",
                occurredAt = "2026-12-23T08:12:30+08:00",
                occurredEpochMs = 1797984750000,
                offsetMinutes = 480,
                zoneId = "Asia/Shanghai",
                localWall = "2026-12-23T08:12:30",
                recordedAt = "2026-12-23T08:12:30+08:00",
                refCaptureId = "d4e5f6a7-b8c9-4d0e-9f1a-3b4c5d6e7f80",
            ),
        )
        return NightEnvelope(
            schemaVersion = 1, // Frozen v1 compatibility fixture
            recordType = "night",
            revision = 3,
            deletedAt = null,
            data = data,
            captures = captures,
            createdAt = "2026-12-23T08:12:30+08:00",
            updatedAt = "2026-12-23T14:05:00+08:00",
        )
    }

    fun json(): String = NightJson.encodePretty(envelope())

    fun compactJson(): String = NightJson.encode(envelope())

    fun csv(): String = CsvProjection.projectActive(listOf(envelope()), diaryStartDate)
}
