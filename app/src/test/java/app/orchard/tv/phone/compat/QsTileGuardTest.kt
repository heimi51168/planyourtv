package app.orchard.tv.phone.compat

import com.planyourtv.policy.GuardStatus
import com.planyourtv.policy.PolicyMode
import com.planyourtv.policy.PolicyUiState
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
    fun allowlistKeepsOnlyRequestedTiles() {
        val value =
            "wifi,bt,cell,flashlight,location,airplane,rotation,autoscreentemperature," +
                "custom(com.microsoft.appmanager/.quicksettings.WindowsLinkTileService)," +
                "custom(com.oplus.linker/.synergy.service.SynergyTileService)," +
                "custom(com.oplus.eyeprotect/.services.EyeProtectTileService)," +
                "battery,darkmode,screenshot," +
                "custom(com.oplus.screenrecorder/.floatwindow.services.QuickPanelService)," +
                "hotspot,dnd,custom(com.coloros.oshare/.OshareTileService)," +
                "custom(com.oplus.linker/.synergy.service.TVTileService),nfc," +
                "custom(com.coloros.sharescreen/.service.ShareScreenTileService)"
        assertEquals(
            "wifi,bt,cell,flashlight,location,airplane,rotation,screenshot," +
                "custom(com.oplus.screenrecorder/.floatwindow.services.QuickPanelService)",
            QsTileGuard.filterAllowed(value),
        )
    }

    @Test
    fun allowlistAcceptsAliasesAndSliderTiles() {
        for (token in listOf(
            "wifi", "bt", "bluetooth", "cell", "mobile", "mobile_data", "cellular", "flashlight",
            "location", "airplane", "airplane_mode", "rotation", "rotate", "screenshot",
            "brightness", "sound", "volume", "volume_panel", "vibrate", "vibrate_mode",
        )) {
            assertTrue(token, QsTileGuard.isAllowedToken(token))
        }
        assertTrue(
            QsTileGuard.isAllowedToken(
                "custom(com.oplus.screenrecorder/.floatwindow.services.QuickPanelService)",
            ),
        )
        assertTrue(
            QsTileGuard.isAllowedToken(
                "custom(com.coloros.screenrecorder/.RecorderTileService)",
            ),
        )
    }

    @Test
    fun allowlistRejectsEverythingElse() {
        for (token in listOf(
            "hotspot", "battery", "battery_saver", "darkmode", "dnd", "nfc", "cast",
            "autoscreentemperature", "superpowersave", "default", "",
        )) {
            assertFalse(token, QsTileGuard.isAllowedToken(token))
        }
        assertFalse(
            QsTileGuard.isAllowedToken(
                "custom(com.microsoft.appmanager/.quicksettings.WindowsLinkTileService)",
            ),
        )
        assertFalse(
            QsTileGuard.isAllowedToken(
                "custom(com.coloros.sharescreen/.service.ShareScreenTileService)",
            ),
        )
        assertFalse(
            QsTileGuard.isAllowedToken(
                "custom(com.oplus.linker/.synergy.service.TVTileService)",
            ),
        )
    }

    @Test
    fun vivoForcedTilesSettleWithoutRewrite() {
        // vivo OriginOS re-adds `cellular` and `vibrate_mode` after every write. Treating them as
        // allowed leaves nothing to remove, so the settings observer stops rewriting the list.
        assertNull(
            QsTileGuard.filterAllowed(
                "wifi,bluetooth,flashlight,location,cellular,vibrate_mode",
            ),
        )
    }

    @Test
    fun allowlistReturnsNullWhenAlreadyCurated() {
        assertNull(
            QsTileGuard.filterAllowed(
                "wifi,bt,cell,flashlight,location,airplane,rotation,screenshot," +
                    "custom(com.oplus.screenrecorder/.floatwindow.services.QuickPanelService)",
            ),
        )
        assertNull(QsTileGuard.filterAllowed(""))
    }

    @Test
    fun allowlistDropsAutoCastTile() {
        assertEquals("", QsTileGuard.filterAllowed(",cast"))
    }

    @Test
    fun childModeFollowsGuardState() {
        assertNull(
            QsTileGuard.childModeActiveOrNull(
                PolicyUiState(loaded = false, mode = PolicyMode.LOCAL, guardState = GuardStatus.ENFORCING),
            ),
        )
        assertFalse(
            QsTileGuard.childModeActiveOrNull(
                PolicyUiState(loaded = true, mode = PolicyMode.NONE, guardState = GuardStatus.ENFORCING),
            )!!,
        )
        assertTrue(
            QsTileGuard.childModeActiveOrNull(
                PolicyUiState(loaded = true, mode = PolicyMode.LOCAL, guardState = GuardStatus.ENFORCING),
            )!!,
        )
        assertTrue(
            QsTileGuard.childModeActiveOrNull(
                PolicyUiState(loaded = true, mode = PolicyMode.LOCAL, guardState = GuardStatus.STUDY_MODE),
            )!!,
        )
        assertFalse(
            QsTileGuard.childModeActiveOrNull(
                PolicyUiState(loaded = true, mode = PolicyMode.LOCAL, guardState = GuardStatus.PARENT_OVERRIDE),
            )!!,
        )
        assertTrue(
            QsTileGuard.childModeActiveOrNull(
                PolicyUiState(
                    loaded = true,
                    mode = PolicyMode.CLOUD,
                    guardState = GuardStatus.ENFORCING,
                    bound = true,
                ),
            )!!,
        )
        assertFalse(
            QsTileGuard.childModeActiveOrNull(
                PolicyUiState(
                    loaded = true,
                    mode = PolicyMode.CLOUD,
                    guardState = GuardStatus.ENFORCING,
                    bound = false,
                ),
            )!!,
        )
        assertFalse(
            QsTileGuard.childModeActiveOrNull(
                PolicyUiState(
                    loaded = true,
                    mode = PolicyMode.CLOUD,
                    guardState = GuardStatus.PARENT_OVERRIDE,
                    bound = true,
                ),
            )!!,
        )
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