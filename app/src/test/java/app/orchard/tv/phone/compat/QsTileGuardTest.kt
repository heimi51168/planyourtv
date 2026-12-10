package app.orchard.tv.phone.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QsTileGuardTest {
    @Test
    fun knownVendorTokensMatch() {
        // OPPO / Realme / OnePlus ColorOS, measured on the OPPO Pad.
        assertTrue(QsTileGuard.isSuperPowerSaveToken("superpowersave"))
        // Huawei EMUI QSTileHost maps this spec to SuperPowerModeTile; MagicOS inherits it.
        assertTrue(QsTileGuard.isSuperPowerSaveToken("superpower"))
        assertTrue(QsTileGuard.isSuperPowerSaveToken("super_power_mode"))
        // Unmeasured AOSP-fork names are matched by meaning.
        assertTrue(QsTileGuard.isSuperPowerSaveToken("super_power_save"))
        assertTrue(QsTileGuard.isSuperPowerSaveToken("ultra_battery_saver"))
        assertTrue(QsTileGuard.isSuperPowerSaveToken("extreme_power_saving"))
        assertTrue(QsTileGuard.isSuperPowerSaveToken(" SuperPowerSave "))
    }

    @Test
    fun normalPowerTilesArePreserved() {
        assertFalse(QsTileGuard.isSuperPowerSaveToken("powersave"))
        assertFalse(QsTileGuard.isSuperPowerSaveToken("powersaver"))
        assertFalse(QsTileGuard.isSuperPowerSaveToken("saver"))
        assertFalse(QsTileGuard.isSuperPowerSaveToken("battery"))
        assertFalse(QsTileGuard.isSuperPowerSaveToken("battery_saver"))
        assertFalse(QsTileGuard.isSuperPowerSaveToken("datasaver"))
        assertFalse(QsTileGuard.isSuperPowerSaveToken("ultra_power"))
        assertFalse(QsTileGuard.isSuperPowerSaveToken("default"))
        assertFalse(QsTileGuard.isSuperPowerSaveToken(""))
        assertFalse(
            QsTileGuard.isSuperPowerSaveToken(
                "custom(com.oplus.padconnect/.service.PadTileService)",
            ),
        )
    }

    @Test
    fun stripKeepsOrderAndCustomTiles() {
        val value = "wifi,superpowersave,bt,custom(com.x/.Tile),superpower,dnd"
        assertEquals("wifi,bt,custom(com.x/.Tile),dnd", QsTileGuard.strip(value))
    }

    @Test
    fun stripReturnsNullWhenNothingMatches() {
        assertNull(QsTileGuard.strip("wifi,bt,powersave,battery"))
        assertNull(QsTileGuard.strip("default"))
    }

    @Test
    fun defaultExpansionUsesHuaweiDefaults() {
        assertEquals(
            "wifi,bt,superpower,location",
            QsTileGuard.expandDefaultTokens("wifi,default", "bt,superpower,location"),
        )
    }

    @Test
    fun defaultExpansionIsNullWhenDefaultsAreUnknown() {
        assertNull(QsTileGuard.expandDefaultTokens("wifi,default", null))
        assertNull(QsTileGuard.expandDefaultTokens("wifi,default", "  "))
        assertNull(QsTileGuard.expandDefaultTokens("wifi,bt", "bt,superpower"))
    }

    @Test
    fun defaultExpansionDoesNotRecurse() {
        assertEquals(
            "wifi,bt,location",
            QsTileGuard.expandDefaultTokens("wifi,default", "default,bt,location"),
        )
    }
}