package com.bmshud.app.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderRegistryTest {
    @Test
    fun `published provider snapshot is not changed by replace or clear`() {
        val source = linkedSetOf("gps", "network", "passive")
        val registry = ProviderRegistry()
        registry.replace(source)

        val callbackSnapshot = registry.snapshot()
        source.clear()
        registry.clear()

        assertEquals(setOf("gps", "network", "passive"), callbackSnapshot)
        assertTrue(registry.snapshot().isEmpty())
    }
}
