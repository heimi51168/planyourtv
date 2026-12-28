package app.orchard.tv.phone.compat

import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PhoneBrightnessTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val resolver get() = app.contentResolver

    private val honor8 = VendorBrightness(
        manualModeKey = "screen_brightness_mode_value",
        manualModeAction = BrightnessManualModeAction.DELETE,
        verifiedOn = listOf("CLK-AN00"),
    )
    private val honor10 = VendorBrightness(
        manualModeKey = "screen_brightness_mode_value",
        manualModeAction = BrightnessManualModeAction.WRITE_ZERO,
        verifiedOn = listOf("NDL-W09"),
    )
    private val huawei = VendorBrightness(
        manualModeKey = "hw_screen_brightness_mode_value",
        manualModeAction = BrightnessManualModeAction.DELETE,
        verifiedOn = listOf("ELS-AN00"),
    )

    @Test
    fun honorMagicOs8ClearsTheAutoBrightnessPreference() {
        Settings.System.putInt(resolver, "screen_brightness_mode_value", 1)
        PhoneBrightness.applyCompanionKey(resolver, honor8)
        assertNull(Settings.System.getString(resolver, "screen_brightness_mode_value"))
    }

    @Test
    fun honorMagicOs10WritesTheAutoBrightnessPreferenceToZero() {
        Settings.System.putInt(resolver, "screen_brightness_mode_value", 1)
        PhoneBrightness.applyCompanionKey(resolver, honor10)
        assertEquals(0, Settings.System.getInt(resolver, "screen_brightness_mode_value", -1))
    }

    @Test
    fun huaweiClearsThePreferenceWithoutTouchingTheSavedLevel() {
        Settings.System.putInt(resolver, "hw_screen_brightness_mode_value", 1)
        Settings.System.putInt(resolver, "hw_screen_temp_brightness", 4)
        PhoneBrightness.applyCompanionKey(resolver, huawei)
        assertNull(Settings.System.getString(resolver, "hw_screen_brightness_mode_value"))
        assertEquals(4, Settings.System.getInt(resolver, "hw_screen_temp_brightness", -1))
    }

    @Test
    fun clearingAnAbsentPreferenceDoesNothing() {
        PhoneBrightness.applyCompanionKey(resolver, huawei)
        assertNull(Settings.System.getString(resolver, "hw_screen_brightness_mode_value"))
    }
}
