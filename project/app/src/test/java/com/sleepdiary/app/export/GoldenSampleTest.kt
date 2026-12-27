package com.sleepdiary.app.export

import com.sleepdiary.app.domain.IssueSeverity
import com.sleepdiary.app.domain.filled
import com.sleepdiary.app.domain.groupKnown
import com.sleepdiary.app.domain.isComplete
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

class GoldenSampleTest {
    @Test
    fun goldenSample_isValidAndComplete() {
        val envelope = GoldenSample.envelope()
        val findings = validateEnvelope(envelope, GoldenSample.diaryStartDate)
        assertFalse("golden sample must not have errors: $findings", findings.any { it.severity == IssueSeverity.ERROR })
        assertTrue(findings.isEmpty())
        assertEquals(3, envelope.revision)
        assertEquals(5, envelope.data.entryNo)
        assertTrue(filled(envelope.data))
        assertTrue(groupKnown(envelope.data))
        assertTrue(isComplete(envelope.data))
        assertEquals("yes", envelope.data.caseA)
        assertEquals("no", envelope.data.caseB)
    }

    @Test
    fun generatedGoldenFiles_matchCommittedTestResources_andCanRegenerate() {
        // One-off regeneration is explicit via env; normal test runs are read-only.
        val outputDir: Path? = System.getenv("SLEEP_DIARY_GOLDEN_OUT")?.takeIf { it.isNotBlank() }?.let(Paths::get)
        val jsonName = "night_2026-12-23.json"
        val csvName = "sleep_diary.csv"
        if (outputDir != null) {
            Files.createDirectories(outputDir)
            outputDir.resolve(jsonName).toFile().writeText(GoldenSample.json(), Charsets.UTF_8)
            outputDir.resolve(csvName).toFile().writeText(GoldenSample.csv(), Charsets.UTF_8)
        }
        val expectedJson = if (outputDir != null) {
            outputDir.resolve(jsonName).toFile().readText(Charsets.UTF_8)
        } else {
            resource("/golden/$jsonName")
        }
        val expectedCsv = if (outputDir != null) {
            outputDir.resolve(csvName).toFile().readText(Charsets.UTF_8)
        } else {
            resource("/golden/$csvName")
        }
        assertEquals(expectedJson, GoldenSample.json())
        assertEquals(expectedCsv, GoldenSample.csv())
    }

    private fun resource(path: String): String =
        checkNotNull(javaClass.getResourceAsStream(path)) { "missing test resource $path" }.use {
            it.readAllBytes().toString(Charsets.UTF_8)
        }
}
