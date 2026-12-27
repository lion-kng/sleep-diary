package com.sleepdiary.app.ui

import com.sleepdiary.app.domain.EnumValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RestlessToggleTest {
    @Test
    fun togglesValidMultiSelectAndAlwaysProducesCanonicalLegalValue() {
        val pre = toggleRestless(null, "pre_sleep")
        assertEquals("pre_sleep", pre)
        val both = toggleRestless(pre, "night_wanted_sleep")
        assertEquals("pre_sleep;night_wanted_sleep", both)
        assertTrue(both in EnumValues.RESTLESS)
        assertEquals("night_wanted_sleep", toggleRestless(both, "pre_sleep"))
        assertNull(toggleRestless("night_wanted_sleep", "night_wanted_sleep"))
        assertEquals("pre_sleep;night_wanted_sleep", toggleRestless("pre_sleep", "night_wanted_sleep"))
        assertEquals("pre_sleep;night_wanted_sleep", toggleRestless("night_wanted_sleep", "pre_sleep"))
    }

    @Test
    fun exclusiveNoneOrUnclearReplacesMixedSelections() {
        assertEquals("none", toggleRestless("pre_sleep;night_wanted_sleep", "none"))
        assertEquals("unclear", toggleRestless("none", "unclear"))
        assertEquals("pre_sleep", toggleRestless("unclear", "pre_sleep"))
        assertNull(toggleRestless("none", "none"))
        assertNull(toggleRestless("unclear", "unclear"))
    }
}
