package com.mardous.booming.core.model.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProgressBarStyleTest {

    @Test
    fun `stored keys parse to their style`() {
        assertEquals(ProgressBarStyle.Default, ProgressBarStyle.fromStored("default"))
        assertEquals(ProgressBarStyle.Flat, ProgressBarStyle.fromStored("flat"))
        assertEquals(ProgressBarStyle.Squiggly, ProgressBarStyle.fromStored("squiggly"))
    }

    @Test
    fun `entry names and mixed case from older builds still parse`() {
        assertEquals(ProgressBarStyle.Flat, ProgressBarStyle.fromStored("Flat"))
        assertEquals(ProgressBarStyle.Squiggly, ProgressBarStyle.fromStored("SQUIGGLY"))
        assertEquals(ProgressBarStyle.Default, ProgressBarStyle.fromStored("DEFAULT"))
    }

    @Test
    fun `invalid stored values parse to null`() {
        assertNull(ProgressBarStyle.fromStored(null))
        assertNull(ProgressBarStyle.fromStored(""))
        assertNull(ProgressBarStyle.fromStored("wavy"))
    }

    @Test
    fun `keys are stable lowercase values`() {
        assertEquals(
            listOf("default", "flat", "squiggly"),
            ProgressBarStyle.entries.map { it.key }
        )
    }
}
