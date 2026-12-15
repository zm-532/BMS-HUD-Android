package com.bmshud.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BmsHudThemeTest {
    @Test
    fun `system theme follows current Android night mode`() {
        assertFalse(resolveLightTheme("system", systemDarkTheme = true))
        assertTrue(resolveLightTheme("system", systemDarkTheme = false))
    }

    @Test
    fun `manual themes ignore Android night mode`() {
        assertFalse(resolveLightTheme("classic", systemDarkTheme = false))
        assertFalse(resolveLightTheme("classic", systemDarkTheme = true))
        assertTrue(resolveLightTheme("light", systemDarkTheme = false))
        assertTrue(resolveLightTheme("light", systemDarkTheme = true))
    }
}
