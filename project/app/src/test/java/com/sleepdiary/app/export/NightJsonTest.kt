package com.sleepdiary.app.export

import com.sleepdiary.app.domain.IssueSeverity
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NightJsonTest {
    private val start = GoldenSample.diaryStartDate
    private val golden = GoldenSample.envelope()

    @Test
    fun outerAndDataAndCaptureKeys_matchFrozenContractExactly() {
        val root = Json.parseToJsonElement(GoldenSample.json()).jsonObject
        assertEquals(
            listOf(
                "schema_version", "record_type", "revision", "deleted_at", "data",
                "captures", "created_at", "updated_at",
            ),
            root.keys.toList(),
        )
        assertEquals(32, root["data"]!!.jsonObject.size)
        assertEquals(CsvProjection.COLUMNS, root["data"]!!.jsonObject.keys.toList())
        assertEquals(5, root["captures"]!!.jsonArray.size)
        assertEquals(
            listOf(
                "id", "session_id", "kind", "occurred_at", "occurred_epoch_ms", "offset_minutes",
                "zone_id", "local_wall", "recorded_at", "ref_capture_id",
            ),
            root["captures"]!!.jsonArray.first().jsonObject.keys.toList(),
        )
        assertEquals(10, root["captures"]!!.jsonArray.first().jsonObject.size)
        // Explicit nulls: contract keys must not disappear.
        assertTrue(GoldenSample.compactJson().contains("\"notes\":null"))
        assertTrue(GoldenSample.compactJson().contains("\"deleted_at\":null"))
    }

    @Test
    fun encodeDecode_roundTripsEveryFieldAndCaptureWithoutDrift() {
        val compact = NightJson.encode(golden)
        val decodedFromCompact = NightJson.decode(compact)
        val decodedFromPretty = NightJson.decode(GoldenSample.json())
        assertEquals(golden, decodedFromCompact)
        assertEquals(golden, decodedFromPretty)
        assertEquals(compact, NightJson.encode(decodedFromCompact))
        assertEquals(golden.data, decodedFromCompact.data)
        assertEquals(5, decodedFromCompact.captures.size)
    }

    @Test
    fun decoder_rejectsMissingExtraKeyAndWrongScalarType() {
        val compact = NightJson.encode(golden)
        assertTrue(compact.contains(",\"notes\":null"))
        assertThrows(SerializationException::class.java) {
            NightJson.decode(compact.replace(",\"notes\":null", ""))
        }
        assertThrows(SerializationException::class.java) {
            NightJson.decode(compact.dropLast(1) + ",\"extra\":1}")
        }
        val numericAsString = compact.replace("\"sleep_latency_min\":25", "\"sleep_latency_min\":\"25\"")
        assertTrue(numericAsString != compact)
        assertThrows(SerializationException::class.java) { NightJson.decode(numericAsString) }
        // Data is fixed to 32 keys even if an extra key is a valid JSON value.
        assertThrows(SerializationException::class.java) {
            NightJson.decode(compact.replace("\"notes\":null", "\"notes\":null,\"extra\":null"))
        }
    }

    @Test
    fun validateEnvelope_acceptsGolden_withNoFindings() {
        assertTrue(validateEnvelope(golden, start).isEmpty())
    }

    @Test
    fun validateEnvelope_rejectsUnknownSchemaVersionOrWrongRecordType() {
        assertTrue(validateEnvelope(golden.copy(schemaVersion = 3), start).any { it.path == "schema_version" })
        assertTrue(validateEnvelope(golden.copy(schemaVersion = 0), start).any { it.path == "schema_version" })
        assertTrue(validateEnvelope(golden.copy(recordType = "morning"), start).any { it.path == "record_type" })
        assertTrue(validateEnvelope(golden.copy(revision = 0), start).any { it.path == "revision" })
    }

    @Test
    fun validateEnvelope_rejectsTimestampsOutOfOrderOrMalformed() {
        val badUpdated = validateEnvelope(golden.copy(updatedAt = "2026-12-23T07:00:00+08:00"), start)
        assertTrue(badUpdated.any { it.path == "updated_at" })
        val badDeleted = validateEnvelope(golden.copy(deletedAt = "not-a-time"), start)
        assertTrue(badDeleted.any { it.path == "deleted_at" })
    }

    @Test
    fun captureValidation_rejectsBadUuidEpochOffsetLocalWallKind() {
        val first = golden.captures.first()
        fun captureFindings(capture: com.sleepdiary.app.domain.CaptureRecord) =
            validateEnvelope(golden.copy(captures = listOf(capture) + golden.captures.drop(1)), start)

        assertTrue(captureFindings(first.copy(id = "a1")).any { it.path == "captures[0].id" })
        assertTrue(captureFindings(first.copy(sessionId = "s1")).any { it.path == "captures[0].session_id" })
        assertTrue(captureFindings(first.copy(occurredEpochMs = first.occurredEpochMs - 1)).any { it.path == "captures[0].occurred_epoch_ms" })
        assertTrue(captureFindings(first.copy(offsetMinutes = 0)).any { it.path == "captures[0].offset_minutes" })
        assertTrue(captureFindings(first.copy(localWall = "2026-12-23T01:00:01.120")).any { it.path == "captures[0].local_wall" })
        assertTrue(captureFindings(first.copy(kind = "made_up")).any { it.path == "captures[0].kind" })
        assertTrue(captureFindings(first.copy(zoneId = "UTC")).any { it.path == "captures[0].zone_id" })
        assertTrue(captureFindings(first.copy(occurredAt = "not-a-time")).any { it.path == "captures[0].occurred_at" })
        assertTrue(captureFindings(first.copy(occurredAt = "2026-12-23T01:00+08:00")).any { it.path == "captures[0].occurred_at" })
        assertTrue(captureFindings(first.copy(localWall = "2026-12-23T01:00")).any { it.path == "captures[0].local_wall" })
        assertTrue(captureFindings(first.copy(recordedAt = "not-a-time")).any { it.path == "captures[0].recorded_at" })
    }

    @Test
    fun captureReferences_mustExistMatchKindAndSessionAndBeInsertAppendSafe() {
        val confirmIndex = golden.captures.lastIndex
        val missingRef = golden.captures.toMutableList().also {
            it[confirmIndex] = it[confirmIndex].copy(refCaptureId = "00000000-0000-4000-8000-000000000000")
        }
        assertTrue(
            validateEnvelope(golden.copy(captures = missingRef), start)
                .any { it.path == "captures[$confirmIndex].ref_capture_id" },
        )

        val wrongKind = golden.captures.toMutableList().also {
            it[confirmIndex] = it[confirmIndex].copy(refCaptureId = it[2].id) // wake_reverted, not wake_marked
        }
        assertTrue(
            validateEnvelope(golden.copy(captures = wrongKind), start)
                .any { it.path == "captures[$confirmIndex].ref_capture_id" },
        )

        val missingRequiredRef = golden.captures.toMutableList().also {
            it[confirmIndex] = it[confirmIndex].copy(refCaptureId = null)
        }
        assertTrue(
            validateEnvelope(golden.copy(captures = missingRequiredRef), start)
                .any { it.path == "captures[$confirmIndex].ref_capture_id" },
        )

        val firstTwoSameId = golden.captures.toMutableList().also { it[1] = it[1].copy(id = it[0].id) }
        assertTrue(validateEnvelope(golden.copy(captures = firstTwoSameId), start).any { it.path.endsWith(".id") && it.message.contains("duplicate") })
        // Append-only means the historical wake_marked event keeps its original kind/time after revert.
        assertEquals("wake_marked", golden.captures[1].kind)
        assertEquals("wake_reverted", golden.captures[2].kind)
        assertEquals(golden.captures[1].id, golden.captures[2].refCaptureId)
    }

    @Test
    fun invalidRestlessOrTamperedDerivedField_surfacesAsValidationError() {
        val invalidB = validateEnvelope(golden.copy(data = golden.data.copy(restless = "none;pre_sleep")), start)
        assertTrue(invalidB.any { it.path == "data.restless" || it.path == "restless" })
        assertTrue(invalidB.any { it.severity == IssueSeverity.ERROR })

        val staleCase = validateEnvelope(golden.copy(data = golden.data.copy(caseA = "no")), start)
        assertTrue(staleCase.any { it.path == "case_a" })
        assertNotNull(golden.captures)
    }
}
