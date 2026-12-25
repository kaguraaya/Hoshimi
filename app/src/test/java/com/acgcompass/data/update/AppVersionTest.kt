package com.acgcompass.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppVersionTest {

    @Test
    fun tagMustBeVPlusThreeNumbers() {
        assertEquals(AppVersion(0, 60, 0), AppVersion.parseTag("v0.60.0"))
        assertNull(AppVersion.parseTag("0.60.0"))
        assertNull(AppVersion.parseTag("v0.60"))
        assertNull(AppVersion.parseTag("v0.60.0-rc1"))
        assertNull(AppVersion.parseTag("v0.60.0 "))
    }

    @Test
    fun appVersionNameMayCarrySuffix() {
        assertEquals(AppVersion(0, 59, 0), AppVersion.parseName("0.59.0"))
        assertEquals(AppVersion(0, 59, 0), AppVersion.parseName("0.59.0-preview"))
        assertNull(AppVersion.parseName("v0.59.0"))
        assertNull(AppVersion.parseName("0.59"))
    }

    @Test
    fun comparesNumericallyNotAsText() {
        assertTrue(AppVersion(0, 100, 0) > AppVersion(0, 99, 9))
        assertTrue(AppVersion(1, 0, 0) > AppVersion(0, 99, 99))
        assertTrue(AppVersion(0, 60, 1) > AppVersion(0, 60, 0))
        assertEquals(0, AppVersion(0, 60, 0).compareTo(AppVersion(0, 60, 0)))
    }
}
