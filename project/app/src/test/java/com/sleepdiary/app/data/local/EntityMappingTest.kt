package com.sleepdiary.app.data.local

import com.sleepdiary.app.data.local.entity.CaptureEntity
import com.sleepdiary.app.data.local.entity.toDomain
import com.sleepdiary.app.data.local.entity.toEntity
import com.sleepdiary.app.export.GoldenSample
import org.junit.Assert.assertEquals
import org.junit.Test

class EntityMappingTest {
    @Test
    fun captureEntityRoundTrip_preservesAllTenWireFields() {
        val records = GoldenSample.envelope().captures
        assertEquals(5, records.size)
        records.forEach { record ->
            val entity: CaptureEntity = record.toEntity()
            assertEquals(record, entity.toDomain())
        }
        val first = records.first()
        assertEquals("Asia/Shanghai", first.toEntity().zoneId)
        assertEquals(first.occurredEpochMs, first.toEntity().occurredEpochMs)
        assertEquals(first.localWall, first.toEntity().localWall)
        assertEquals(first.refCaptureId, first.toEntity().refCaptureId)
    }

    @Test
    fun captureEntity_coversExactlyTheFrozenSchemaNames() {
        val columns = CaptureEntity::class.java.declaredFields
            .filter { it.declaringClass == CaptureEntity::class.java }
            .filterNot { it.name == "\$stable" || it.isSynthetic }
            .map { it.name }
            .toSet()
        assertEquals(
            setOf(
                "id", "sessionId", "kind", "occurredAt", "occurredEpochMs", "offsetMinutes",
                "zoneId", "localWall", "recordedAt", "refCaptureId",
            ),
            columns,
        )
    }
}
