package com.planyourtv.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExclusiveSystemModesTest {
    @Test
    fun everyKnownMakerChildEnvironmentIsExclusive() {
        val expected = setOf(
            "com.xiaomi.kidspace",
            "com.oplus.studycenter",
            "com.coloros.childrenspace",
            "com.vivo.childrenmode",
            "com.hihonor.edulauncher",
            "com.huawei.kidsmode",
            "com.huawei.educenter",
        )
        assertEquals(expected, ExclusiveSystemModes.packages)
        expected.forEach { assertTrue(ExclusiveSystemModes.isExclusive(it)) }
    }

    @Test
    fun ordinaryAppsAndBlankNamesAreNotExclusive() {
        assertFalse(ExclusiveSystemModes.isExclusive("com.example.video"))
        assertFalse(ExclusiveSystemModes.isExclusive(""))
        // Exact package names only: a similar-looking vendor package is not the child environment.
        assertFalse(ExclusiveSystemModes.isExclusive("com.vivo.childrenmode.extra"))
    }
}