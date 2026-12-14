package app.orchard.tv.policy

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Device switch for the parent desktop's own ("My videos") wallpaper soundtrack. Missing
 * storage reads as on, the same default the phone parent page shows.
 */
@RunWith(RobolectricTestRunner::class)
class ParentWallpaperSoundSettingsTest {
    private lateinit var app: android.app.Application

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        ParentWallpaperSoundSettings.resetForTest()
        ParentWallpaperSoundSettings.install(app)
    }

    @After
    fun tearDown() {
        ParentWallpaperSoundSettings.resetForTest()
    }

    @Test
    fun missingSettingDefaultsToSoundOn() {
        assertTrue(ParentWallpaperSoundSettings.isEnabled())
        assertTrue(ParentWallpaperSoundSettings.enabled.value)
    }

    @Test
    fun disablingPersistsAcrossAReinstall() {
        assertTrue(ParentWallpaperSoundSettings.setEnabled(false))
        assertFalse(ParentWallpaperSoundSettings.isEnabled())

        // Drop only the in-process handle; install must read the stored value again.
        ParentWallpaperSoundSettings.resetForTest(clearStorage = false)
        ParentWallpaperSoundSettings.install(app)
        assertFalse(ParentWallpaperSoundSettings.isEnabled())
    }

    @Test
    fun enablingAgainRestoresTheSound() {
        assertTrue(ParentWallpaperSoundSettings.setEnabled(false))
        assertTrue(ParentWallpaperSoundSettings.setEnabled(true))
        assertTrue(ParentWallpaperSoundSettings.isEnabled())
    }
}