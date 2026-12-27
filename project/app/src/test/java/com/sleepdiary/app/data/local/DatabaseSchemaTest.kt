package com.sleepdiary.app.data.local

import com.sleepdiary.app.domain.EXPERIENCE_COLUMNS
import com.sleepdiary.app.export.CsvProjection
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Verifies the Room schema that KSP actually exported, not a hand-copied column list. */
class DatabaseSchemaTest {
    @Test
    fun exportedRoomSchema_hasAllTablesAndFrozenColumnCounts() {
        val schemaFile = File("schemas/com.sleepdiary.app.data.local.SleepDiaryDatabase/1.json")
        assertTrue("missing generated Room schema: ${schemaFile.absolutePath}", schemaFile.isFile)
        val root = Json.parseToJsonElement(schemaFile.readText()).jsonObject
        val database = root.getValue("database").jsonObject
        assertEquals("1", database.getValue("version").jsonPrimitive.content)
        val entities = database.getValue("entities").jsonArray.associateBy {
            it.jsonObject.getValue("tableName").jsonPrimitive.content
        }
        assertEquals(
            setOf("nights", "captures", "night_drafts", "sleep_sessions", "app_meta"),
            entities.keys,
        )

        fun columns(table: String): List<String> =
            entities.getValue(table).jsonObject.getValue("fields").jsonArray.map {
                it.jsonObject.getValue("columnName").jsonPrimitive.content
            }

        val nightColumns = columns("nights")
        assertEquals(38, nightColumns.size) // 32 canonical fields + 6 internal fields
        assertEquals(
            CsvProjection.COLUMNS.toSet() + setOf("id", "session_id", "revision", "deleted_at", "created_at", "updated_at"),
            nightColumns.toSet(),
        )
        assertTrue(nightColumns.containsAll(CsvProjection.COLUMNS))

        val captureColumns = columns("captures")
        assertEquals(
            listOf(
                "id", "session_id", "kind", "occurred_at", "occurred_epoch_ms", "offset_minutes",
                "zone_id", "local_wall", "recorded_at", "ref_capture_id",
            ),
            captureColumns,
        )
        assertEquals(7, columns("night_drafts").size)
        assertEquals(9, columns("sleep_sessions").size)
        assertEquals(
            setOf("id", "schema_version", "meta_revision", "diary_start_date", "timezone", "created_at", "updated_at"),
            columns("app_meta").toSet(),
        )
    }

    @Test
    fun exportedRoomSchemaV2_hasExperienceColumnsAndSameTables() {
        val schemaFile = File("schemas/com.sleepdiary.app.data.local.SleepDiaryDatabase/2.json")
        assertTrue("missing generated Room schema: ${schemaFile.absolutePath}", schemaFile.isFile)
        val root = Json.parseToJsonElement(schemaFile.readText()).jsonObject
        val database = root.getValue("database").jsonObject
        assertEquals("2", database.getValue("version").jsonPrimitive.content)
        val entities = database.getValue("entities").jsonArray.associateBy {
            it.jsonObject.getValue("tableName").jsonPrimitive.content
        }
        assertEquals(setOf("nights", "captures", "night_drafts", "sleep_sessions", "app_meta"), entities.keys)
        val nightColumns = entities.getValue("nights").jsonObject.getValue("fields").jsonArray.map {
            it.jsonObject.getValue("columnName").jsonPrimitive.content
        }
        assertEquals(47, nightColumns.size) // 32 legacy + 9 experience + 6 internal fields
        assertEquals(
            CsvProjection.COLUMNS.toSet() + EXPERIENCE_COLUMNS.toSet() +
                setOf("id", "session_id", "revision", "deleted_at", "created_at", "updated_at"),
            nightColumns.toSet(),
        )
        assertTrue(nightColumns.containsAll(EXPERIENCE_COLUMNS))
        assertEquals(10, entities.getValue("captures").jsonObject.getValue("fields").jsonArray.size)
        assertEquals(7, entities.getValue("night_drafts").jsonObject.getValue("fields").jsonArray.size)
        assertEquals(9, entities.getValue("sleep_sessions").jsonObject.getValue("fields").jsonArray.size)
        assertEquals(7, entities.getValue("app_meta").jsonObject.getValue("fields").jsonArray.size)
    }
}
